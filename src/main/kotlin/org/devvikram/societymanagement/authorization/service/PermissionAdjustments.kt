package org.devvikram.societymanagement.authorization.service

import org.devvikram.societymanagement.authorization.PermissionLocks
import org.devvikram.societymanagement.authorization.model.PermissionEffect
import org.devvikram.societymanagement.authorization.repository.SocietyRolePermissionJpaRepository
import org.devvikram.societymanagement.authorization.repository.UserPermissionOverrideJpaRepository
import org.springframework.cache.annotation.CacheEvict
import org.springframework.cache.annotation.Cacheable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// Codes added to and taken from a set of permissions. Locked codes never pass, whatever is stored.
data class Adjustment(val granted: Set<String> = emptySet(), val revoked: Set<String> = emptySet()) {
    fun applyTo(permissions: Set<String>): Set<String> =
        permissions - revoked.filterNot(PermissionLocks::isLocked).toSet() + granted.filterNot(PermissionLocks::isLocked)

    // Only the removals (where added codes must not apply).
    fun removeFrom(permissions: Set<String>): Set<String> =
        permissions - revoked.filterNot(PermissionLocks::isLocked).toSet()

    val isEmpty: Boolean get() = granted.isEmpty() && revoked.isEmpty()

    companion object {
        val NONE = Adjustment()

        fun of(rows: List<Pair<String, PermissionEffect>>) = Adjustment(
            granted = rows.filter { it.second == PermissionEffect.GRANT }.map { it.first }.toSet(),
            revoked = rows.filter { it.second == PermissionEffect.REVOKE }.map { it.first }.toSet(),
        )
    }
}

// The society layers on top of the platform's role defaults, read on every request and so cached:
// per society (its role adjustments) and per person (their adjustments in every society). Whoever writes
// the tables evicts the entry (SocietyPermissionService does), so changes apply on the next request.
@Service
class PermissionAdjustments(
    private val rolePermissions: SocietyRolePermissionJpaRepository,
    private val userOverrides: UserPermissionOverrideJpaRepository,
) {
    // Role code -> adjustment, for one society.
    @Cacheable("societyRolePermissions")
    @Transactional(readOnly = true)
    fun forSociety(societyId: Long): Map<String, Adjustment> =
        rolePermissions.findBySocietyId(societyId)
            .groupBy { it.roleCode }
            .mapValues { (_, rows) -> Adjustment.of(rows.map { it.permissionCode to it.effect }) }

    // Society id -> adjustment, for one person.
    @Cacheable("userPermissionOverrides")
    @Transactional(readOnly = true)
    fun forUser(userId: Long): Map<Long, Adjustment> =
        userOverrides.findByUserId(userId)
            .groupBy { it.societyId }
            .mapValues { (_, rows) -> Adjustment.of(rows.map { it.permissionCode to it.effect }) }

    @CacheEvict("societyRolePermissions")
    fun evictSociety(societyId: Long) = Unit

    @CacheEvict("userPermissionOverrides")
    fun evictUser(userId: Long) = Unit
}
