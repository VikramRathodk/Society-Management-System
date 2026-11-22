package org.devvikram.societymanagement.authorization.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.PermissionCleanup
import org.devvikram.societymanagement.authorization.PermissionLocks
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RoleGrant
import org.devvikram.societymanagement.authorization.model.Permission
import org.devvikram.societymanagement.authorization.model.PermissionChange
import org.devvikram.societymanagement.authorization.model.PermissionChangeLog
import org.devvikram.societymanagement.authorization.model.PermissionEffect
import org.devvikram.societymanagement.authorization.model.PermissionTargetType
import org.devvikram.societymanagement.authorization.model.Role
import org.devvikram.societymanagement.authorization.model.RoleScope
import org.devvikram.societymanagement.authorization.model.SocietyRolePermission
import org.devvikram.societymanagement.authorization.model.UserPermissionOverride
import org.devvikram.societymanagement.authorization.repository.PermissionChangeLogJpaRepository
import org.devvikram.societymanagement.authorization.repository.PermissionJpaRepository
import org.devvikram.societymanagement.authorization.repository.PermissionPresetJpaRepository
import org.devvikram.societymanagement.authorization.repository.RoleRepository
import org.devvikram.societymanagement.authorization.repository.SocietyRolePermissionJpaRepository
import org.devvikram.societymanagement.authorization.repository.UserPermissionOverrideJpaRepository
import org.devvikram.societymanagement.common.exception.ConflictException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

// The full set of adjustments wanted for a role or a person in a society (replaces what is stored):
// codes to add beyond the default, codes to take from it.
data class PermissionChangeCommand(
    val grant: Set<String> = emptySet(),
    val revoke: Set<String> = emptySet(),
    val reason: String? = null,
)

data class CatalogEntry(
    val code: String,
    val module: String,
    val feature: String,
    val action: String,
    val description: String?,
    // The caller may add it to a role or a person here (holds it and may edit permissions).
    val canGrant: Boolean,
)

data class RolePermissionsView(
    val societyId: Long,
    val role: String,
    val roleName: String,
    val defaults: Set<String>,
    val granted: Set<String>,
    val revoked: Set<String>,
    val effective: Set<String>,
    // The caller may change this role here.
    val editable: Boolean,
)

data class MemberPermissionsView(
    val societyId: Long,
    val userId: Long,
    val roles: List<String>,
    // What their roles give here, after the society's role adjustments.
    val fromRole: Set<String>,
    val added: Set<String>,
    val removed: Set<String>,
    val effective: Set<String>,
    val editable: Boolean,
)

data class HistoryFilter(
    val userId: Long? = null,
    val role: String? = null,
    val from: Instant? = null,
    // Exclusive.
    val to: Instant? = null,
)

// After commit, the user module pushes it to the person.
data class MemberPermissionsChanged(
    val societyId: Long,
    val userId: Long,
    val granted: Set<String>,
    val revoked: Set<String>,
    val changedBy: Long,
)

// Society role and person adjustments, with the ceiling around every change:
// - SOCIETY.PERMISSION.VIEW to look, SOCIETY.PERMISSION.UPDATE to change, in that society;
// - only roles and people ranked below the editor (a person: below every role they hold there), never oneself;
// - a code the target gains must be one the editor holds there (also on reset, copy and presets: such a
//   change is refused whole, never trimmed); locked codes are never accepted.
// Locked codes are left out of every view (they can't be changed here).
@Service
class SocietyPermissionService(
    private val roleRepository: RoleRepository,
    private val permissionRepository: PermissionJpaRepository,
    private val permissionService: PermissionService,
    private val rolePermissions: SocietyRolePermissionJpaRepository,
    private val userOverrides: UserPermissionOverrideJpaRepository,
    private val presets: PermissionPresetJpaRepository,
    private val changeLog: PermissionChangeLogJpaRepository,
    private val adjustments: PermissionAdjustments,
    private val accessService: AccessService,
    private val events: ApplicationEventPublisher,
) : PermissionCleanup {

    @Transactional(readOnly = true)
    fun catalog(access: Access, societyId: Long): List<CatalogEntry> {
        access.requireIn(Permissions.SOCIETY_PERMISSION_VIEW, societyId)
        val mayEdit = access.can(Permissions.SOCIETY_PERMISSION_UPDATE, societyId)
        return permissionRepository.findAll()
            .filterNot { PermissionLocks.isLocked(it.code) }
            .sortedWith(compareBy<Permission>({ it.module }, { it.feature }, { it.code }))
            .map {
                CatalogEntry(
                    code = it.code,
                    module = it.module,
                    feature = it.feature,
                    action = it.action,
                    description = it.description,
                    canGrant = mayEdit && access.holds(it.code, societyId),
                )
            }
    }

    // ---- Roles ----

    @Transactional(readOnly = true)
    fun roles(access: Access, societyId: Long): List<RolePermissionsView> {
        access.requireIn(Permissions.SOCIETY_PERMISSION_VIEW, societyId)
        return roleRepository.findAll()
            .filter { it.scopeLevel == RoleScope.SOCIETY && !it.allPermissions }
            .sortedBy { it.code }
            .map { roleView(access, societyId, it) }
    }

    @Transactional(readOnly = true)
    fun role(access: Access, societyId: Long, roleCode: String): RolePermissionsView {
        access.requireIn(Permissions.SOCIETY_PERMISSION_VIEW, societyId)
        return roleView(access, societyId, societyRole(roleCode))
    }

    @Transactional
    fun changeRole(access: Access, societyId: Long, roleCode: String, command: PermissionChangeCommand): RolePermissionsView =
        updateRole(access, societyId, roleCode, command, reset = false)

    @Transactional
    fun resetRole(access: Access, societyId: Long, roleCode: String, reason: String?): RolePermissionsView =
        updateRole(access, societyId, roleCode, PermissionChangeCommand(reason = reason), reset = true)

    private fun updateRole(
        access: Access,
        societyId: Long,
        roleCode: String,
        command: PermissionChangeCommand,
        reset: Boolean,
    ): RolePermissionsView {
        access.requireIn(Permissions.SOCIETY_PERMISSION_UPDATE, societyId)
        val role = societyRole(roleCode)
        if (!access.outranks(role.code, societyId)) {
            throw AccessDeniedException("You can only change the permissions of roles below your own")
        }
        validateCodes(command.grant, command.revoke)
        validateReason(command.reason)
        val defaults = permissionService.getPermissionsForRole(role.code)
        val before = adjustments.forSociety(societyId)[role.code] ?: Adjustment.NONE
        val after = Adjustment(granted = command.grant - defaults, revoked = command.revoke intersect defaults)
        val (gained, lost) = diff(before.applyTo(defaults), after.applyTo(defaults))
        requireHeld(access, societyId, gained)

        val stored = rolePermissions.findBySocietyIdAndRoleCode(societyId, role.code).associateBy { it.permissionCode }
        sync(stored, after, effectOf = { it.effect },
            update = { row, effect -> row.effect = effect; row.changedBy = access.userId; row.changedAt = Instant.now() },
            create = { code, effect -> rolePermissions.save(SocietyRolePermission(societyId, role.code, code, effect, access.userId)) },
            delete = { rolePermissions.deleteAll(it) },
        )
        if (reset && stored.isNotEmpty()) logReset(societyId, PermissionTargetType.ROLE, role.code, null, command.reason, access.userId)
        log(societyId, PermissionTargetType.ROLE, role.code, null, gained, lost, command.reason, access.userId)
        rolePermissions.flush()
        adjustments.evictSociety(societyId)
        return roleView(access, societyId, role)
    }

    // ---- People (targetGrants: every role the person holds; the user module reads them) ----

    @Transactional(readOnly = true)
    fun member(access: Access, societyId: Long, userId: Long, targetGrants: List<RoleGrant>): MemberPermissionsView {
        access.requireIn(Permissions.SOCIETY_PERMISSION_VIEW, societyId)
        return memberView(access, societyId, userId, targetGrants, membership(societyId, targetGrants))
    }

    @Transactional
    fun changeMember(
        access: Access,
        societyId: Long,
        userId: Long,
        targetGrants: List<RoleGrant>,
        command: PermissionChangeCommand,
    ): MemberPermissionsView = updateMember(access, societyId, userId, targetGrants, command)

    @Transactional
    fun resetMember(access: Access, societyId: Long, userId: Long, targetGrants: List<RoleGrant>, reason: String?) =
        updateMember(access, societyId, userId, targetGrants, PermissionChangeCommand(reason = reason), reset = true)

    // Gives the person exactly the other person's adjustments here (replacing their own).
    @Transactional
    fun copyMember(
        access: Access,
        societyId: Long,
        userId: Long,
        targetGrants: List<RoleGrant>,
        sourceUserId: Long,
        sourceGrants: List<RoleGrant>,
        reason: String?,
    ): MemberPermissionsView {
        access.requireIn(Permissions.SOCIETY_PERMISSION_VIEW, societyId)
        require(sourceUserId != userId) { "Choose someone else to copy from" }
        membership(societyId, sourceGrants)
        val source = adjustments.forUser(sourceUserId)[societyId] ?: Adjustment.NONE
        return updateMember(access, societyId, userId, targetGrants, PermissionChangeCommand(source.granted, source.revoked, reason))
    }

    // Adds the preset's items to the person's current adjustments (an item wins over what was there).
    @Transactional
    fun applyPreset(
        access: Access,
        societyId: Long,
        userId: Long,
        targetGrants: List<RoleGrant>,
        presetId: Long,
        reason: String?,
    ): MemberPermissionsView {
        val preset = presets.findById(presetId).orElse(null)?.takeIf { it.societyId == societyId }
            ?: throw NoSuchElementException("Preset $presetId not found in this society")
        val current = adjustments.forUser(userId)[societyId] ?: Adjustment.NONE
        val command = PermissionChangeCommand(
            grant = current.granted - preset.revoked + preset.granted,
            revoke = current.revoked - preset.granted + preset.revoked,
            reason = reason ?: "Preset ${preset.name}",
        )
        return updateMember(access, societyId, userId, targetGrants, command, fromPreset = preset.id to preset.items.map { it.permissionCode }.toSet())
    }

    private fun updateMember(
        access: Access,
        societyId: Long,
        userId: Long,
        targetGrants: List<RoleGrant>,
        command: PermissionChangeCommand,
        reset: Boolean = false,
        fromPreset: Pair<Long?, Set<String>>? = null,
    ): MemberPermissionsView {
        access.requireIn(Permissions.SOCIETY_PERMISSION_UPDATE, societyId)
        if (userId == access.userId) throw ConflictException("You cannot change your own permissions")
        val inSociety = membership(societyId, targetGrants)
        if (!outranksAll(access, societyId, inSociety)) {
            throw AccessDeniedException("You can only change the permissions of people ranked below you")
        }
        validateCodes(command.grant, command.revoke)
        validateReason(command.reason)
        val base = accessService.rolePermissionsIn(societyId, inSociety)
        val before = adjustments.forUser(userId)[societyId] ?: Adjustment.NONE
        val after = Adjustment(granted = command.grant - base, revoked = command.revoke intersect base)
        val (gained, lost) = diff(before.applyTo(base), after.applyTo(base))
        requireHeld(access, societyId, gained)

        val presetOf = { code: String -> fromPreset?.takeIf { code in it.second }?.first }
        val stored = userOverrides.findBySocietyIdAndUserId(societyId, userId).associateBy { it.permissionCode }
        sync(stored, after, effectOf = { it.effect },
            update = { row, effect ->
                row.effect = effect; row.changedBy = access.userId; row.changedAt = Instant.now(); row.presetId = presetOf(row.permissionCode)
            },
            create = { code, effect ->
                userOverrides.save(UserPermissionOverride(societyId, userId, code, effect, access.userId, presetId = presetOf(code)))
            },
            delete = { userOverrides.deleteAll(it) },
        )
        if (reset && stored.isNotEmpty()) logReset(societyId, PermissionTargetType.USER, null, userId, command.reason, access.userId)
        log(societyId, PermissionTargetType.USER, null, userId, gained, lost, command.reason, access.userId)
        userOverrides.flush()
        adjustments.evictUser(userId)
        if (gained.isNotEmpty() || lost.isNotEmpty()) {
            events.publishEvent(MemberPermissionsChanged(societyId, userId, gained, lost, access.userId))
        }
        return memberView(access, societyId, userId, targetGrants, inSociety)
    }

    // The person left the society's last role: their adjustments go, with a RESET line (by nobody).
    @Transactional
    override fun forgetMember(societyId: Long, userId: Long) {
        val stored = userOverrides.findBySocietyIdAndUserId(societyId, userId)
        if (stored.isEmpty()) return
        userOverrides.deleteAll(stored)
        userOverrides.flush()
        logReset(societyId, PermissionTargetType.USER, null, userId, "Left the society", null)
        adjustments.evictUser(userId)
    }

    // ---- History ----

    @Transactional(readOnly = true)
    fun history(access: Access, societyId: Long, filter: HistoryFilter, limit: Int): List<PermissionChangeLog> {
        access.requireIn(Permissions.SOCIETY_PERMISSION_VIEW, societyId)
        val role = filter.role?.trim()?.uppercase()
        return changeLog.findBySocietyIdOrderByChangedAtDescIdDesc(societyId).asSequence()
            .filter { filter.userId == null || it.userId == filter.userId }
            .filter { role == null || it.roleCode == role }
            .filter { filter.from == null || !it.changedAt.isBefore(filter.from) }
            .filter { filter.to == null || it.changedAt.isBefore(filter.to) }
            .take(limit)
            .toList()
    }

    // ---- Shared checks (presets use them too) ----

    fun validateCodes(grant: Set<String>, revoke: Set<String>) {
        val codes = grant + revoke
        val unknown = codes - permissionRepository.findAllCodes()
        require(unknown.isEmpty()) { "Unknown permission codes: ${unknown.sorted()}" }
        val locked = codes.filter(PermissionLocks::isLocked)
        require(locked.isEmpty()) { "These permissions can't be changed by a society: ${locked.sorted()}" }
        val both = grant intersect revoke
        require(both.isEmpty()) { "Both added and removed: ${both.sorted()}" }
    }

    private fun validateReason(reason: String?) =
        require((reason?.length ?: 0) <= 500) { "Reason must be at most 500 characters" }

    private fun roleView(access: Access, societyId: Long, role: Role): RolePermissionsView {
        val defaults = permissionService.getPermissionsForRole(role.code)
        val adjustment = adjustments.forSociety(societyId)[role.code] ?: Adjustment.NONE
        return RolePermissionsView(
            societyId = societyId,
            role = role.code,
            roleName = role.name,
            defaults = visible(defaults),
            granted = visible(adjustment.granted),
            revoked = visible(adjustment.revoked),
            effective = visible(adjustment.applyTo(defaults)),
            editable = access.can(Permissions.SOCIETY_PERMISSION_UPDATE, societyId) && access.outranks(role.code, societyId),
        )
    }

    private fun memberView(
        access: Access,
        societyId: Long,
        userId: Long,
        targetGrants: List<RoleGrant>,
        inSociety: List<RoleGrant>,
    ): MemberPermissionsView {
        val adjustment = adjustments.forUser(userId)[societyId] ?: Adjustment.NONE
        return MemberPermissionsView(
            societyId = societyId,
            userId = userId,
            roles = inSociety.map { it.roleCode }.distinct(),
            fromRole = visible(accessService.rolePermissionsIn(societyId, inSociety)),
            added = visible(adjustment.granted),
            removed = visible(adjustment.revoked),
            effective = visible(accessService.accessFor(userId, targetGrants).societyPermissions[societyId].orEmpty()),
            editable = userId != access.userId &&
                access.can(Permissions.SOCIETY_PERMISSION_UPDATE, societyId) &&
                outranksAll(access, societyId, inSociety),
        )
    }

    private fun societyRole(code: String): Role {
        val role = roleRepository.findByCode(code.trim().uppercase()) ?: throw NoSuchElementException("Role $code not found")
        require(role.scopeLevel == RoleScope.SOCIETY && !role.allPermissions) {
            "Role ${role.code} is not a society role; its permissions are set by the platform"
        }
        return role
    }

    private fun membership(societyId: Long, grants: List<RoleGrant>): List<RoleGrant> =
        grants.filter { it.societyId == societyId }.ifEmpty { throw NoSuchElementException("This person has no role in the society") }

    private fun outranksAll(access: Access, societyId: Long, grants: List<RoleGrant>) =
        grants.all { access.outranks(it.roleCode, societyId) }

    private fun requireHeld(access: Access, societyId: Long, gained: Set<String>) {
        val missing = gained.filterNot { access.holds(it, societyId) }
        if (missing.isNotEmpty()) {
            throw AccessDeniedException("You can only give permissions you have yourself; you don't have ${missing.sorted()}")
        }
    }

    private fun diff(before: Set<String>, after: Set<String>) = (after - before) to (before - after)

    private fun <T> sync(
        stored: Map<String, T>,
        wanted: Adjustment,
        effectOf: (T) -> PermissionEffect,
        update: (T, PermissionEffect) -> Unit,
        create: (String, PermissionEffect) -> Unit,
        delete: (Collection<T>) -> Unit,
    ) {
        val target = wanted.granted.associateWith { PermissionEffect.GRANT } + wanted.revoked.associateWith { PermissionEffect.REVOKE }
        delete(stored.filterKeys { it !in target }.values)
        target.forEach { (code, effect) ->
            val row = stored[code]
            when {
                row == null -> create(code, effect)
                effectOf(row) != effect -> update(row, effect)
            }
        }
    }

    private fun log(
        societyId: Long,
        type: PermissionTargetType,
        roleCode: String?,
        userId: Long?,
        gained: Set<String>,
        lost: Set<String>,
        reason: String?,
        by: Long,
    ) {
        val note = reason?.trim()?.ifEmpty { null }
        val rows = gained.sorted().map { PermissionChange.GRANTED to it } + lost.sorted().map { PermissionChange.REVOKED to it }
        changeLog.saveAll(rows.map { (change, code) ->
            PermissionChangeLog(societyId, type, roleCode, userId, code, change, note, by)
        })
    }

    private fun logReset(societyId: Long, type: PermissionTargetType, roleCode: String?, userId: Long?, reason: String?, by: Long?) {
        changeLog.save(
            PermissionChangeLog(societyId, type, roleCode, userId, null, PermissionChange.RESET, reason?.trim()?.ifEmpty { null }, by)
        )
    }

    private fun visible(codes: Set<String>): Set<String> = codes.filterNot(PermissionLocks::isLocked).toSortedSet()
}
