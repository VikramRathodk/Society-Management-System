package org.devvikram.societymanagement.authorization

import org.devvikram.societymanagement.authorization.service.Adjustment
import org.devvikram.societymanagement.authorization.service.PermissionAdjustments
import org.devvikram.societymanagement.authorization.service.PermissionService
import org.springframework.beans.factory.ObjectProvider
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Service

// Builds a user's Access from their role assignments. In a society, each role's platform default is first
// adjusted by that society (society_role_permission, for that role only), then the person's own
// adjustments there (user_permission_override) are applied on top: the layer closest to the person wins.
// Every check (can, canOnFlat, @RequiresPermission, the subscription gate) works on the result.
@Service
class AccessService(
    private val permissionService: PermissionService,
    private val adjustments: PermissionAdjustments,
    // The subscription module's gate, when there is one.
    private val gates: ObjectProvider<SocietyGate>,
) {

    fun current(): Access = currentOrNull() ?: throw AccessDeniedException("Not authenticated")

    // For public endpoints that also accept a logged-in caller (e.g. opening an invitation link).
    fun currentOrNull(): Access? {
        val principal = SecurityContextHolder.getContext().authentication?.principal as? AuthenticatedUser
            ?: return null
        return accessFor(principal.id, principal.grants, gates.getIfAvailable())
    }

    fun accessFor(userId: Long, grants: List<RoleGrant>, gate: SocietyGate? = null): Access {
        val (platformGrants, societyGrants) = grants.partition { it.societyId == null }
        val bySociety = societyGrants.groupBy { it.societyId!! }
        val personal = if (bySociety.isEmpty()) emptyMap() else adjustments.forUser(userId)

        val societyWide = mutableMapOf<Long, Set<String>>()
        val flats = mutableMapOf<Long, Set<String>>()
        bySociety.forEach { (societyId, inSociety) ->
            val roleAdjustments = adjustments.forSociety(societyId)
            fun roleLayer(g: List<RoleGrant>) = g.flatMap { permissionsOf(it.roleCode, roleAdjustments) }.toSet()
            val person = personal[societyId] ?: Adjustment.NONE
            val (flatGrants, wideGrants) = inSociety.partition { it.flatId != null }
            // A person's added codes go where their roles act: society-wide if they hold a society-wide
            // role here, else on their own flats only (adjustments never widen a flat role's scope).
            if (wideGrants.isNotEmpty()) societyWide[societyId] = person.applyTo(roleLayer(wideGrants))
            flatGrants.groupBy { it.flatId!! }.forEach { (flatId, g) ->
                val flatSet = roleLayer(g)
                flats[flatId] = if (wideGrants.isEmpty()) person.applyTo(flatSet) else person.removeFrom(flatSet)
            }
        }
        return Access(
            userId = userId,
            grants = grants,
            platformPermissions = platformGrants.flatMap { permissionService.getPermissionsForRole(it.roleCode) }.toSet(),
            societyPermissions = bySociety.mapValues { (societyId, inSociety) ->
                societyWide[societyId].orEmpty() + inSociety.mapNotNull { it.flatId }.flatMap { flats[it].orEmpty() }
            },
            platformSubordinates = platformGrants.flatMap { permissionService.getSubordinateRoles(it.roleCode) }.toSet(),
            societySubordinates = bySociety.mapValues { (_, g) ->
                g.flatMap { permissionService.getSubordinateRoles(it.roleCode) }.toSet()
            },
            societyWidePermissions = societyWide,
            flatPermissions = flats,
            gate = gate,
        )
    }

    // The role layer alone: what these roles give in the society after its role adjustments, before the
    // person's own (the "from role" column of a person's permissions).
    fun rolePermissionsIn(societyId: Long, grants: List<RoleGrant>): Set<String> {
        val roleAdjustments = adjustments.forSociety(societyId)
        return grants.filter { it.societyId == societyId }.flatMap { permissionsOf(it.roleCode, roleAdjustments) }.toSet()
    }

    // A role's permissions in a society: the platform default with the society's adjustment for it.
    fun rolePermissionsIn(societyId: Long, roleCode: String): Set<String> =
        permissionsOf(roleCode, adjustments.forSociety(societyId))

    private fun permissionsOf(roleCode: String, roleAdjustments: Map<String, Adjustment>): Set<String> {
        val default = permissionService.getPermissionsForRole(roleCode)
        return roleAdjustments[roleCode]?.applyTo(default) ?: default
    }
}
