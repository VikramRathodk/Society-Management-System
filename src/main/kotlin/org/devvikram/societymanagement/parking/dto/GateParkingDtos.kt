package org.devvikram.societymanagement.parking.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.devvikram.societymanagement.parking.model.ParkingViolation
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.model.ViolationKind
import org.devvikram.societymanagement.parking.model.ViolationStatus
import org.devvikram.societymanagement.parking.model.VisitorParking
import org.devvikram.societymanagement.parking.service.ViolationOutcome
import java.math.BigDecimal
import java.time.Instant

// ---- Visitor parking ----

data class ParkVisitorRequest(@field:NotNull val slotId: Long?, val vehicleNumber: String? = null)

data class VisitorParkingResponse(
    val id: Long,
    val slotId: Long,
    val slotNumber: String,
    val visitorId: Long,
    val flatId: Long,
    val flat: String,
    val vehicleNumber: String?,
    val fromAt: Instant,
    val toAt: Instant?,
    // The overstay charge raised when the slot was freed, if any.
    val flatChargeId: Long?,
) {
    companion object {
        fun from(p: VisitorParking, slotNumber: String, flat: String) = VisitorParkingResponse(
            p.id!!, p.slotId, slotNumber, p.visitorEntryId, p.flatId, flat, p.vehicleNumber, p.fromAt, p.toAt, p.flatChargeId,
        )
    }
}

// A visitor slot at the gate: free, or who is in it and whether they are past the limit.
data class VisitorSlotResponse(
    val slotId: Long,
    val slotNumber: String,
    val area: String?,
    val vehicleType: VehicleType,
    val occupied: Boolean,
    val parking: VisitorParkingResponse?,
    val visitorName: String?,
    val overstaying: Boolean,
)

// ---- Violations ----

// Multipart form fields for a report (the photo travels as a "photo" part).
data class ReportViolationRequest(
    @field:NotBlank val vehicleNumber: String?,
    @field:NotNull val kind: ViolationKind?,
    val slotId: Long? = null,
    val place: String? = null,
    val note: String? = null,
)

data class ReplyRequest(@field:NotBlank val text: String?)

data class DecideRequest(@field:NotNull val outcome: ViolationOutcome?, val amount: BigDecimal? = null, val note: String? = null)

// FULL: the committee — with who reported it and the flat's offence count. FLAT: the matched flat and the
// reporter — never the reporter's name.
enum class ViolationView { FULL, FLAT }

data class ViolationResponse(
    val id: Long,
    val societyId: Long,
    val vehicleNumber: String,
    val kind: ViolationKind,
    val flatId: Long?,
    val flat: String?,
    val registered: Boolean,
    val slotId: Long?,
    val slotNumber: String?,
    val place: String?,
    val note: String?,
    val photoUrl: String?,
    val reportedAt: Instant,
    val reply: String?,
    val repliedAt: Instant?,
    val status: ViolationStatus,
    val fineAmount: BigDecimal?,
    val decisionNote: String?,
    val decidedAt: Instant?,
    val view: ViolationView,
    // FULL only.
    val reportedBy: PersonRef?,
    val decidedBy: PersonRef?,
    // Warnings and fines against the flat over the last 12 months (FULL only).
    val flatOffences: Int?,
) {
    companion object {
        fun from(
            v: ParkingViolation,
            view: ViolationView,
            labels: Map<Long, String>,
            slots: Map<Long, String>,
            names: Map<Long, String>,
            offences: Map<Long, Int>,
        ): ViolationResponse {
            val full = view == ViolationView.FULL
            fun ref(id: Long?) = id?.let { PersonRef(it, names[it] ?: "Someone") }
            return ViolationResponse(
                id = v.id!!,
                societyId = v.societyId,
                vehicleNumber = v.vehicleNumber,
                kind = v.kind,
                flatId = v.flatId,
                flat = v.flatId?.let { labels[it] },
                registered = v.vehicleId != null,
                slotId = v.slotId,
                slotNumber = v.slotId?.let { slots[it] },
                place = v.place,
                note = v.note,
                photoUrl = v.photoKey?.let { "/api/parking/violations/${v.id}/photo" },
                reportedAt = v.reportedAt,
                reply = v.reply,
                repliedAt = v.repliedAt,
                status = v.status,
                fineAmount = v.fineAmount,
                decisionNote = v.decisionNote,
                decidedAt = v.decidedAt,
                view = view,
                reportedBy = ref(v.reportedBy).takeIf { full },
                decidedBy = ref(v.decidedBy).takeIf { full },
                flatOffences = v.flatId?.let { offences[it] }.takeIf { full },
            )
        }
    }
}
