package org.devvikram.societymanagement.authorization.model

import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embeddable
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import java.time.Instant

@Embeddable
data class PresetItem(
    @Column(name = "permission_code", nullable = false)
    var permissionCode: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var effect: PermissionEffect,
)

// A named set of person adjustments a society keeps ("Treasurer"). Applying one copies its items onto a
// person as ordinary changes; editing the preset later changes nobody.
@Entity
@Table(name = "permission_preset")
class PermissionPreset(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(nullable = false)
    var name: String,

    var description: String? = null,

    @Column(name = "created_by")
    var createdBy: Long?,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "permission_preset_item", joinColumns = [JoinColumn(name = "preset_id")])
    var items: MutableSet<PresetItem> = mutableSetOf(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    val granted: Set<String> get() = items.filter { it.effect == PermissionEffect.GRANT }.map { it.permissionCode }.toSet()
    val revoked: Set<String> get() = items.filter { it.effect == PermissionEffect.REVOKE }.map { it.permissionCode }.toSet()
}
