package org.devvikram.societymanagement.authorization.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

enum class PermissionEffect { GRANT, REVOKE }

// What a role may do in one society besides the platform default. Applies to that role only: roles
// that inherit it keep the default.
@Entity
@Table(name = "society_role_permission")
class SocietyRolePermission(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "role_code", nullable = false)
    var roleCode: String,

    @Column(name = "permission_code", nullable = false)
    var permissionCode: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var effect: PermissionEffect,

    @Column(name = "changed_by")
    var changedBy: Long?,

    @Column(name = "changed_at", nullable = false)
    var changedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}

// What one person may do in one society on top of their roles there.
@Entity
@Table(name = "user_permission_override")
class UserPermissionOverride(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "user_id", nullable = false)
    var userId: Long,

    @Column(name = "permission_code", nullable = false)
    var permissionCode: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var effect: PermissionEffect,

    @Column(name = "changed_by")
    var changedBy: Long?,

    @Column(name = "changed_at", nullable = false)
    var changedAt: Instant = Instant.now(),

    // The preset it was applied from, if any (no live link).
    @Column(name = "preset_id")
    var presetId: Long? = null,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}

enum class PermissionTargetType { ROLE, USER }

enum class PermissionChange { GRANTED, REVOKED, RESET }

// One line of the society's permission history: what the target gained or lost, or a reset.
@Entity
@Table(name = "permission_change_log")
class PermissionChangeLog(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false)
    var targetType: PermissionTargetType,

    @Column(name = "role_code")
    var roleCode: String?,

    @Column(name = "user_id")
    var userId: Long?,

    // Null for a reset.
    @Column(name = "permission_code")
    var permissionCode: String?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var change: PermissionChange,

    var reason: String?,

    @Column(name = "changed_by")
    var changedBy: Long?,

    @Column(name = "changed_at", nullable = false)
    var changedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}
