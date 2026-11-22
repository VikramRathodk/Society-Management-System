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
import java.time.LocalDate

enum class VehicleType { CAR, BIKE, OTHER }

// RESIDENT slots are allotted to flats; VISITOR slots are lent at the gate.
enum class SlotPurpose { RESIDENT, VISITOR }

// One parking slot of the society. Never deleted once it has been allotted: taken out of use instead.
@Entity
@Table(name = "parking_slot")
class ParkingSlot(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "slot_number", nullable = false)
    var slotNumber: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false)
    var vehicleType: VehicleType,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var purpose: SlotPurpose,

    @Column(name = "created_by")
    var createdBy: Long?,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    // "Basement 1", "Open — Wing A".
    var area: String? = null

    @Column(nullable = false)
    var covered: Boolean = false

    // Null: the society's default for the vehicle type.
    @Column(name = "monthly_charge", precision = 10, scale = 2)
    var monthlyCharge: BigDecimal? = null

    @Column(nullable = false)
    var active: Boolean = true

    @Column(name = "updated_at")
    var updatedAt: Instant? = null

    @Column(name = "updated_by")
    var updatedBy: Long? = null
}

// A flat holding a slot from a day, until it is released (toDate set). At most one current per slot.
@Entity
@Table(name = "parking_allotment")
class ParkingAllotment(
    @Column(name = "slot_id", nullable = false)
    var slotId: Long,

    @Column(name = "flat_id", nullable = false)
    var flatId: Long,

    @Column(name = "from_date", nullable = false)
    var fromDate: LocalDate,

    @Column(name = "allotted_by")
    var allottedBy: Long?,

    @Column(name = "allotted_at", nullable = false)
    var allottedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "to_date")
    var toDate: LocalDate? = null

    var note: String? = null

    @Column(name = "released_by")
    var releasedBy: Long? = null

    @Column(name = "released_at")
    var releasedAt: Instant? = null

    // The flat gave it up itself.
    @Column(nullable = false)
    var surrendered: Boolean = false

    val current: Boolean get() = toDate == null
}

enum class RequestStatus { WAITING, ALLOTTED, REJECTED, WITHDRAWN }

// A flat asking for a slot of a vehicle type; WAITING requests queue first come, first served per type.
@Entity
@Table(name = "parking_request")
class ParkingRequest(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "flat_id", nullable = false)
    var flatId: Long,

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false)
    var vehicleType: VehicleType,

    @Column(name = "covered_preferred", nullable = false)
    var coveredPreferred: Boolean,

    var note: String?,

    @Column(name = "requested_by", nullable = false)
    var requestedBy: Long,

    @Column(name = "requested_at", nullable = false)
    var requestedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: RequestStatus = RequestStatus.WAITING

    @Column(name = "decided_at")
    var decidedAt: Instant? = null

    @Column(name = "decided_by")
    var decidedBy: Long? = null

    // Why it was rejected, or why earlier requests were passed over when it was allotted.
    var reason: String? = null

    @Column(name = "allotment_id")
    var allotmentId: Long? = null
}
