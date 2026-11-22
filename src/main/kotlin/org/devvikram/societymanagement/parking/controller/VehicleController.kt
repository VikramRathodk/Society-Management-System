package org.devvikram.societymanagement.parking.controller

import jakarta.validation.Valid
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.parking.dto.ReasonRequest
import org.devvikram.societymanagement.parking.dto.RegisterVehicleRequest
import org.devvikram.societymanagement.parking.dto.UpdateVehicleRequest
import org.devvikram.societymanagement.parking.dto.VehicleResponse
import org.devvikram.societymanagement.parking.dto.VehicleView
import org.devvikram.societymanagement.parking.model.Vehicle
import org.devvikram.societymanagement.parking.model.VehicleStatus
import org.devvikram.societymanagement.parking.service.ParkingService
import org.devvikram.societymanagement.parking.service.RcUpload
import org.devvikram.societymanagement.parking.service.VehicleActor
import org.devvikram.societymanagement.parking.service.VehicleService
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

// Who may do what with vehicles (within one society; part of the paid parking module):
//  - residents register their flat's vehicles, change, remove and see them (PARKING.VEHICLE.CREATE and
//    PARKING.SLOT.VIEW on their own flat); the number and type only until approved;
//  - COMMITTEE and above approve (a sticker number) or reject with a reason (PARKING.VEHICLE.APPROVE)
//    and see every vehicle (PARKING.ADMIN.VIEW);
//  - GUARD and above search by number at the gate (PARKING.GATE.VIEW): flat, slot, sticker, status.
@RestController
class VehicleController(
    private val vehicleService: VehicleService,
    private val parkingService: ParkingService,
    private val accessService: AccessService,
) {
    @PostMapping("/api/flats/{flatId}/vehicles", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.PARKING_VEHICLE_CREATE)
    fun register(
        @PathVariable flatId: Long,
        @Valid @ModelAttribute request: RegisterVehicleRequest,
        @RequestPart("rc", required = false) rc: MultipartFile?,
    ): VehicleResponse {
        val access = accessService.current()
        val societyId = parkingService.societyOfFlat(flatId)
        if (!access.canOnFlat(Permissions.PARKING_VEHICLE_CREATE, societyId, flatId)) {
            throw AccessDeniedException("You can only register vehicles for your own flat")
        }
        val vehicle = vehicleService.register(flatId, request.details(), rc?.upload(), actor(access, societyId, flatId))
        return respond(access, vehicle)
    }

    @GetMapping("/api/vehicles/{id}")
    fun get(@PathVariable id: Long): VehicleResponse = respond(accessService.current(), vehicleService.get(id))

    @PutMapping("/api/vehicles/{id}")
    @RequiresPermission(Permissions.PARKING_VEHICLE_CREATE)
    fun update(@PathVariable id: Long, @RequestBody request: UpdateVehicleRequest): VehicleResponse {
        val access = accessService.current()
        return respond(access, vehicleService.update(id, request.changes(), actorFor(access, id)))
    }

    @PutMapping("/api/vehicles/{id}/rc", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @RequiresPermission(Permissions.PARKING_VEHICLE_CREATE)
    fun setRc(@PathVariable id: Long, @RequestPart("file") file: MultipartFile): VehicleResponse {
        val access = accessService.current()
        val upload = file.upload() ?: throw IllegalArgumentException("The file is empty")
        return respond(access, vehicleService.setRc(id, upload, actorFor(access, id)))
    }

    // Removed, kept as history.
    @DeleteMapping("/api/vehicles/{id}")
    @RequiresPermission(Permissions.PARKING_VEHICLE_CREATE)
    fun remove(@PathVariable id: Long): VehicleResponse {
        val access = accessService.current()
        return respond(access, vehicleService.remove(id, actorFor(access, id)))
    }

    @PostMapping("/api/vehicles/{id}/approve")
    @RequiresPermission(Permissions.PARKING_VEHICLE_APPROVE)
    fun approve(@PathVariable id: Long): VehicleResponse {
        val access = accessService.current()
        return respond(access, vehicleService.approve(id, actorFor(access, id)))
    }

    @PostMapping("/api/vehicles/{id}/reject")
    @RequiresPermission(Permissions.PARKING_VEHICLE_APPROVE)
    fun reject(@PathVariable id: Long, @Valid @RequestBody request: ReasonRequest): VehicleResponse {
        val access = accessService.current()
        return respond(access, vehicleService.reject(id, request.reason!!, actorFor(access, id)))
    }

    // The committee and the vehicle's own flat.
    @GetMapping("/api/vehicles/{id}/rc")
    fun rc(@PathVariable id: Long): ResponseEntity<ByteArray> {
        val access = accessService.current()
        val vehicle = vehicleService.get(id)
        if (viewOf(access, vehicle) !in setOf(VehicleView.FULL, VehicleView.FLAT)) throw AccessDeniedException("You cannot see this RC")
        val (_, file) = vehicleService.rc(id)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(file.contentType))
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.inline().filename(vehicle.rcName ?: "rc-${vehicle.registrationNumber}", Charsets.UTF_8).build().toString(),
            )
            .cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .body(file.data)
    }

    // The committee's register; q matches part of the number.
    @GetMapping("/api/societies/{societyId}/vehicles")
    @RequiresPermission(Permissions.PARKING_ADMIN_VIEW)
    fun list(
        @PathVariable societyId: Long,
        @RequestParam(required = false) status: VehicleStatus?,
        @RequestParam(required = false) q: String?,
    ): List<VehicleResponse> {
        val access = requireSocietyWide(Permissions.PARKING_ADMIN_VIEW, societyId)
        return respond(access, vehicleService.list(societyId, status, q), VehicleView.FULL)
    }

    // At the gate: live vehicles whose number contains what was typed. Empty = not registered.
    @GetMapping("/api/societies/{societyId}/vehicles/search")
    @RequiresPermission(Permissions.PARKING_GATE_VIEW)
    fun search(@PathVariable societyId: Long, @RequestParam number: String): List<VehicleResponse> {
        val access = requireSocietyWide(Permissions.PARKING_GATE_VIEW, societyId)
        return respond(access, vehicleService.search(societyId, number), VehicleView.GATE)
    }

    // ---- Helpers ----

    private fun respond(access: Access, vehicle: Vehicle): VehicleResponse {
        val view = viewOf(access, vehicle) ?: throw AccessDeniedException("You cannot see this vehicle")
        return respond(access, listOf(vehicle), view).single()
    }

    private fun respond(access: Access, vehicles: List<Vehicle>, view: VehicleView): List<VehicleResponse> {
        val labels = parkingService.flatLabels(vehicles.map { it.flatId })
        val slots = vehicleService.slotNumbers(vehicles.mapNotNull { it.slotId })
        val names = if (view == VehicleView.FULL) parkingService.names(vehicles.flatMap { listOfNotNull(it.createdBy, it.approvedBy) }) else emptyMap()
        return vehicles.map { VehicleResponse.from(it, view, labels, slots, names) }
    }

    private fun viewOf(access: Access, vehicle: Vehicle): VehicleView? = when {
        access.canSocietyWide(Permissions.PARKING_ADMIN_VIEW, vehicle.societyId) -> VehicleView.FULL
        access.canOnFlat(Permissions.PARKING_SLOT_VIEW, vehicle.societyId, vehicle.flatId) -> VehicleView.FLAT
        access.canSocietyWide(Permissions.PARKING_GATE_VIEW, vehicle.societyId) -> VehicleView.GATE
        else -> null
    }

    private fun actor(access: Access, societyId: Long, flatId: Long?) = VehicleActor(
        userId = access.userId,
        approver = access.canSocietyWide(Permissions.PARKING_VEHICLE_APPROVE, societyId),
        flatIds = flatId?.takeIf { access.canOnFlat(Permissions.PARKING_VEHICLE_CREATE, societyId, it) }?.let { setOf(it) }.orEmpty(),
    )

    private fun actorFor(access: Access, vehicleId: Long): VehicleActor {
        val vehicle = vehicleService.get(vehicleId)
        return actor(access, vehicle.societyId, vehicle.flatId)
    }

    private fun requireSocietyWide(permission: String, societyId: Long): Access {
        val access = accessService.current()
        if (!access.canSocietyWide(permission, societyId)) throw AccessDeniedException("Missing permission: $permission for this society")
        return access
    }

    private fun MultipartFile.upload(): RcUpload? = takeUnless { it.isEmpty }?.let { RcUpload(it.bytes, it.originalFilename) }
}
