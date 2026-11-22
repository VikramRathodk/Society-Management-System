package org.devvikram.societymanagement.parking.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.devvikram.societymanagement.parking.model.Vehicle
import org.devvikram.societymanagement.parking.model.VehicleStatus
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.service.VehicleChanges
import org.devvikram.societymanagement.parking.service.VehicleDetails
import java.time.Instant

// Multipart form fields for registering a vehicle (the RC scan travels as an "rc" part).
data class RegisterVehicleRequest(
    @field:NotBlank val registrationNumber: String?,
    @field:NotNull val vehicleType: VehicleType?,
    val make: String? = null,
    val model: String? = null,
    val colour: String? = null,
    val slotId: Long? = null,
) {
    fun details() = VehicleDetails(registrationNumber!!, vehicleType!!, make, model, colour, slotId)
}

// null leaves a field unchanged; clearSlot = true unlinks the slot.
data class UpdateVehicleRequest(
    val registrationNumber: String? = null,
    val vehicleType: VehicleType? = null,
    val make: String? = null,
    val model: String? = null,
    val colour: String? = null,
    val slotId: Long? = null,
    val clearSlot: Boolean = false,
) {
    fun changes() = VehicleChanges(registrationNumber, vehicleType, make, model, colour, slotId, clearSlot)
}

// FULL: the committee. FLAT: the vehicle's own flat. GATE: guards — number, type, looks, flat, slot,
// sticker and status only.
enum class VehicleView { FULL, FLAT, GATE }

data class VehicleResponse(
    val id: Long,
    val societyId: Long,
    val flatId: Long,
    val flat: String,
    val registrationNumber: String,
    val vehicleType: VehicleType,
    val make: String?,
    val model: String?,
    val colour: String?,
    val status: VehicleStatus,
    val stickerNumber: String?,
    val slotId: Long?,
    val slotNumber: String?,
    val view: VehicleView,
    // FULL and FLAT.
    val rcUrl: String?,
    val rejectionReason: String?,
    // FULL.
    val createdBy: PersonRef?,
    val createdAt: Instant?,
    val approvedBy: PersonRef?,
    val approvedAt: Instant?,
) {
    companion object {
        fun from(
            v: Vehicle,
            view: VehicleView,
            labels: Map<Long, String>,
            slots: Map<Long, String>,
            names: Map<Long, String> = emptyMap(),
        ): VehicleResponse {
            val personal = view != VehicleView.GATE
            val full = view == VehicleView.FULL
            fun ref(id: Long?) = id?.let { PersonRef(it, names[it] ?: "Someone") }
            return VehicleResponse(
                id = v.id!!,
                societyId = v.societyId,
                flatId = v.flatId,
                flat = labels[v.flatId] ?: "",
                registrationNumber = v.registrationNumber,
                vehicleType = v.vehicleType,
                make = v.make,
                model = v.model,
                colour = v.colour,
                status = v.status,
                stickerNumber = v.stickerNumber,
                slotId = v.slotId,
                slotNumber = v.slotId?.let { slots[it] },
                view = view,
                rcUrl = v.rcKey?.takeIf { personal }?.let { "/api/vehicles/${v.id}/rc" },
                rejectionReason = v.rejectionReason.takeIf { personal },
                createdBy = ref(v.createdBy).takeIf { full },
                createdAt = v.createdAt.takeIf { full },
                approvedBy = ref(v.approvedBy).takeIf { full },
                approvedAt = v.approvedAt.takeIf { full },
            )
        }
    }
}
