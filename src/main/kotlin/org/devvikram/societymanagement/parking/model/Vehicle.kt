package org.devvikram.societymanagement.parking.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

// REJECTED and REMOVED vehicles are kept as history; their number may be registered again.
enum class VehicleStatus {
    PENDING, APPROVED, REJECTED, REMOVED;

    val live: Boolean get() = this == PENDING || this == APPROVED
}

// A flat's vehicle. Approved vehicles carry a sticker number, one sequence per society.
@Entity
@Table(name = "vehicle")
class Vehicle(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "flat_id", nullable = false)
    var flatId: Long,

    @Column(name = "registration_number", nullable = false)
    var registrationNumber: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false)
    var vehicleType: VehicleType,

    @Column(name = "created_by", nullable = false)
    var createdBy: Long,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    var make: String? = null

    var model: String? = null

    var colour: String? = null

    @Column(name = "rc_key")
    var rcKey: String? = null

    @Column(name = "rc_name")
    var rcName: String? = null

    @Column(name = "rc_type")
    var rcType: String? = null

    @Column(name = "rc_size")
    var rcSize: Int? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: VehicleStatus = VehicleStatus.PENDING

    @Column(name = "sticker_number")
    var stickerNumber: String? = null

    @Column(name = "slot_id")
    var slotId: Long? = null

    @Column(name = "approved_by")
    var approvedBy: Long? = null

    @Column(name = "approved_at")
    var approvedAt: Instant? = null

    @Column(name = "rejection_reason")
    var rejectionReason: String? = null

    @Column(name = "rejected_by")
    var rejectedBy: Long? = null

    @Column(name = "rejected_at")
    var rejectedAt: Instant? = null

    @Column(name = "removed_by")
    var removedBy: Long? = null

    @Column(name = "removed_at")
    var removedAt: Instant? = null

    @Column(name = "updated_by")
    var updatedBy: Long? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null
}
