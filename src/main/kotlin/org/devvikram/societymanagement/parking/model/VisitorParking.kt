package org.devvikram.societymanagement.parking.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant

// A visitor in a VISITOR slot until the slot is freed (by hand, or by the visitor's exit).
@Entity
@Table(name = "visitor_parking")
class VisitorParking(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "slot_id", nullable = false)
    var slotId: Long,

    @Column(name = "visitor_entry_id", nullable = false)
    var visitorEntryId: Long,

    // The flat the visitor came to.
    @Column(name = "flat_id", nullable = false)
    var flatId: Long,

    @Column(name = "vehicle_number")
    var vehicleNumber: String?,

    @Column(name = "assigned_by", nullable = false)
    var assignedBy: Long,

    @Column(name = "from_at", nullable = false)
    var fromAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "to_at")
    var toAt: Instant? = null

    // Null when the visitor's exit freed it.
    @Column(name = "freed_by")
    var freedBy: Long? = null

    @Column(name = "overstay_notified_at")
    var overstayNotifiedAt: Instant? = null

    @Column(name = "flat_charge_id")
    var flatChargeId: Long? = null

    val open: Boolean get() = toAt == null
}

enum class ViolationKind { WRONG_SLOT, NO_PARKING_ZONE, DOUBLE_PARKING, UNREGISTERED, OTHER }

enum class ViolationStatus { OPEN, DISMISSED, WARNED, FINED }

// A wrong-parking report; the committee dismisses, warns or fines.
@Entity
@Table(name = "parking_violation")
class ParkingViolation(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "reported_by", nullable = false)
    var reportedBy: Long,

    @Column(name = "vehicle_number", nullable = false)
    var vehicleNumber: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var kind: ViolationKind,

    @Column(name = "reported_at", nullable = false)
    var reportedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "vehicle_id")
    var vehicleId: Long? = null

    // The registered vehicle's flat, when the number matched one.
    @Column(name = "flat_id")
    var flatId: Long? = null

    @Column(name = "slot_id")
    var slotId: Long? = null

    var place: String? = null

    var note: String? = null

    @Column(name = "photo_key")
    var photoKey: String? = null

    @Column(name = "photo_type")
    var photoType: String? = null

    var reply: String? = null

    @Column(name = "replied_by")
    var repliedBy: Long? = null

    @Column(name = "replied_at")
    var repliedAt: Instant? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: ViolationStatus = ViolationStatus.OPEN

    @Column(name = "fine_amount", precision = 10, scale = 2)
    var fineAmount: BigDecimal? = null

    @Column(name = "decision_note")
    var decisionNote: String? = null

    @Column(name = "decided_by")
    var decidedBy: Long? = null

    @Column(name = "decided_at")
    var decidedAt: Instant? = null

    @Column(name = "flat_charge_id")
    var flatChargeId: Long? = null
}
