package org.devvikram.societymanagement.parking.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.devvikram.societymanagement.parking.model.ParkingAllotment
import org.devvikram.societymanagement.parking.model.ParkingSlot
import org.devvikram.societymanagement.parking.model.RequestStatus
import org.devvikram.societymanagement.parking.model.SlotPurpose
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.service.BulkSlots
import org.devvikram.societymanagement.parking.service.RequestView
import org.devvikram.societymanagement.parking.service.SlotDetails
import org.devvikram.societymanagement.parking.service.SlotView
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

// ---- Requests ----

// The whole set of a slot's details (an update replaces them). monthlyCharge null = the society default.
data class SlotRequest(
    @field:NotBlank val slotNumber: String?,
    @field:NotNull val vehicleType: VehicleType?,
    val purpose: SlotPurpose = SlotPurpose.RESIDENT,
    val area: String? = null,
    val covered: Boolean = false,
    val monthlyCharge: BigDecimal? = null,
) {
    fun details() = SlotDetails(slotNumber!!, vehicleType!!, purpose, area, covered, monthlyCharge)
}

// e.g. prefix "B1-", from 1, to 60, digits 3 → B1-001 … B1-060.
data class BulkSlotsRequest(
    val prefix: String = "",
    @field:NotNull val from: Int?,
    @field:NotNull val to: Int?,
    val digits: Int? = null,
    @field:NotNull val vehicleType: VehicleType?,
    val purpose: SlotPurpose = SlotPurpose.RESIDENT,
    val area: String? = null,
    val covered: Boolean = false,
    val monthlyCharge: BigDecimal? = null,
) {
    fun bulk() = BulkSlots(prefix, from!!, to!!, digits, vehicleType!!, purpose, area, covered, monthlyCharge)
}

// requestId: allot from the waitlist; note: required when the slot goes past the head of the queue.
data class AllotRequest(
    @field:NotNull val flatId: Long?,
    val from: LocalDate? = null,
    val note: String? = null,
    val requestId: Long? = null,
)

data class ReleaseRequest(val on: LocalDate? = null, val note: String? = null)

data class SlotAskRequest(
    @field:NotNull val vehicleType: VehicleType?,
    val coveredPreferred: Boolean = false,
    val note: String? = null,
)

data class ReasonRequest(@field:NotBlank val reason: String?)

// ---- Responses ----

data class PersonRef(val id: Long, val name: String)

data class AllotmentResponse(
    val id: Long,
    val slotId: Long,
    val slotNumber: String?,
    val flatId: Long,
    val flat: String,
    val fromDate: LocalDate,
    val toDate: LocalDate?,
    val current: Boolean,
    val note: String?,
    val surrendered: Boolean,
    val allottedBy: PersonRef?,
    val releasedBy: PersonRef?,
) {
    companion object {
        fun from(a: ParkingAllotment, labels: Map<Long, String>, names: Map<Long, String>, slotNumber: String? = null) = AllotmentResponse(
            id = a.id!!,
            slotId = a.slotId,
            slotNumber = slotNumber,
            flatId = a.flatId,
            flat = labels[a.flatId] ?: "",
            fromDate = a.fromDate,
            toDate = a.toDate,
            current = a.current,
            note = a.note,
            surrendered = a.surrendered,
            allottedBy = a.allottedBy?.let { PersonRef(it, names[it] ?: "Someone") },
            releasedBy = a.releasedBy?.let { PersonRef(it, names[it] ?: "Someone") },
        )
    }
}

data class SlotResponse(
    val id: Long,
    val societyId: Long,
    val slotNumber: String,
    val area: String?,
    val vehicleType: VehicleType,
    val covered: Boolean,
    val purpose: SlotPurpose,
    // Null: the society's default.
    val monthlyCharge: BigDecimal?,
    val active: Boolean,
    val current: AllotmentResponse?,
) {
    companion object {
        fun from(view: SlotView, labels: Map<Long, String>, names: Map<Long, String>) = SlotResponse(
            id = view.slot.id!!,
            societyId = view.slot.societyId,
            slotNumber = view.slot.slotNumber,
            area = view.slot.area,
            vehicleType = view.slot.vehicleType,
            covered = view.slot.covered,
            purpose = view.slot.purpose,
            monthlyCharge = view.slot.monthlyCharge,
            active = view.slot.active,
            current = view.current?.let { AllotmentResponse.from(it, labels, names, view.slot.slotNumber) },
        )

        fun from(slot: ParkingSlot) = from(SlotView(slot, null), emptyMap(), emptyMap())
    }
}

data class RequestResponse(
    val id: Long,
    val flatId: Long,
    val flat: String,
    val vehicleType: VehicleType,
    val coveredPreferred: Boolean,
    val note: String?,
    val status: RequestStatus,
    // Place in the vehicle type's queue (1 = next), while waiting.
    val position: Int?,
    val requestedAt: Instant,
    val requestedBy: PersonRef,
    val decidedAt: Instant?,
    val reason: String?,
    val allotmentId: Long?,
) {
    companion object {
        fun from(view: RequestView, labels: Map<Long, String>, names: Map<Long, String>): RequestResponse {
            val r = view.request
            return RequestResponse(
                id = r.id!!,
                flatId = r.flatId,
                flat = labels[r.flatId] ?: "",
                vehicleType = r.vehicleType,
                coveredPreferred = r.coveredPreferred,
                note = r.note,
                status = r.status,
                position = view.position,
                requestedAt = r.requestedAt,
                requestedBy = PersonRef(r.requestedBy, names[r.requestedBy] ?: "Someone"),
                decidedAt = r.decidedAt,
                reason = r.reason,
                allotmentId = r.allotmentId,
            )
        }
    }
}

data class FlatParkingResponse(
    val flatId: Long,
    val flat: String,
    val slots: List<SlotResponse>,
    val past: List<AllotmentResponse>,
    val requests: List<RequestResponse>,
    // Registered, waiting and rejected (removed ones are left out).
    val vehicles: List<VehicleResponse>,
)
