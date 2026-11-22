package org.devvikram.societymanagement.parking.controller

import jakarta.validation.Valid
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.common.export.Csv
import org.devvikram.societymanagement.parking.dto.AllotRequest
import org.devvikram.societymanagement.parking.dto.AllotmentResponse
import org.devvikram.societymanagement.parking.dto.BulkSlotsRequest
import org.devvikram.societymanagement.parking.dto.FlatParkingResponse
import org.devvikram.societymanagement.parking.dto.ReasonRequest
import org.devvikram.societymanagement.parking.dto.ReleaseRequest
import org.devvikram.societymanagement.parking.dto.RequestResponse
import org.devvikram.societymanagement.parking.dto.SlotAskRequest
import org.devvikram.societymanagement.parking.dto.SlotRequest
import org.devvikram.societymanagement.parking.dto.SlotResponse
import org.devvikram.societymanagement.parking.model.SlotPurpose
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.service.AllotCommand
import org.devvikram.societymanagement.parking.service.ParkingService
import org.devvikram.societymanagement.parking.service.RequestView
import org.devvikram.societymanagement.parking.service.SlotFilter
import org.devvikram.societymanagement.parking.service.SlotState
import org.devvikram.societymanagement.parking.service.SlotView
import org.devvikram.societymanagement.parking.service.VehicleService
import org.devvikram.societymanagement.parking.service.ViolationService
import org.devvikram.societymanagement.parking.dto.VehicleResponse
import org.devvikram.societymanagement.parking.dto.VehicleView
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// Who may do what with parking (all within one society; a paid module, so the plan may answer 402):
//  - residents (flat-tied roles) see their flat's slots and requests (PARKING.SLOT.VIEW), ask for a
//    slot, withdraw the request and give a slot up (PARKING.REQUEST.CREATE), on their own flat only;
//  - COMMITTEE and above see every slot, allotment and the waitlist (PARKING.ADMIN.VIEW), export them
//    (PARKING.ADMIN.EXPORT), and manage slots, allot, release and reject requests (PARKING.SLOT.MANAGE).
@RestController
class ParkingController(
    private val parkingService: ParkingService,
    private val vehicleService: VehicleService,
    private val violationService: ViolationService,
    private val accessService: AccessService,
) {
    // ---- Slots ----

    // state: free | allotted | inactive.
    @GetMapping("/api/societies/{societyId}/parking/slots")
    @RequiresPermission(Permissions.PARKING_ADMIN_VIEW)
    fun slots(
        @PathVariable societyId: Long,
        @RequestParam(required = false) purpose: SlotPurpose?,
        @RequestParam(required = false) type: VehicleType?,
        @RequestParam(required = false) area: String?,
        @RequestParam(required = false) state: SlotState?,
    ): List<SlotResponse> {
        requireSocietyWide(Permissions.PARKING_ADMIN_VIEW, societyId)
        return respond(parkingService.slots(societyId, SlotFilter(purpose, type, area?.ifBlank { null }, state)))
    }

    @PostMapping("/api/societies/{societyId}/parking/slots")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun createSlot(@PathVariable societyId: Long, @Valid @RequestBody request: SlotRequest): SlotResponse {
        val access = requireSocietyWide(Permissions.PARKING_SLOT_MANAGE, societyId)
        return SlotResponse.from(parkingService.createSlot(societyId, request.details(), access.userId))
    }

    @PostMapping("/api/societies/{societyId}/parking/slots/bulk")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun createSlots(@PathVariable societyId: Long, @Valid @RequestBody request: BulkSlotsRequest): List<SlotResponse> {
        val access = requireSocietyWide(Permissions.PARKING_SLOT_MANAGE, societyId)
        return parkingService.createSlots(societyId, request.bulk(), access.userId).map(SlotResponse::from)
    }

    @GetMapping("/api/parking/slots/{id}")
    @RequiresPermission(Permissions.PARKING_ADMIN_VIEW)
    fun slot(@PathVariable id: Long): SlotResponse {
        val view = parkingService.slot(id)
        requireSocietyWide(Permissions.PARKING_ADMIN_VIEW, view.slot.societyId)
        return respond(listOf(view)).single()
    }

    @PutMapping("/api/parking/slots/{id}")
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun updateSlot(@PathVariable id: Long, @Valid @RequestBody request: SlotRequest): SlotResponse {
        val access = manager(id)
        parkingService.updateSlot(id, request.details(), access.userId)
        return respond(listOf(parkingService.slot(id))).single()
    }

    @PostMapping("/api/parking/slots/{id}/deactivate")
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun deactivate(@PathVariable id: Long): SlotResponse = SlotResponse.from(parkingService.setActive(id, false, manager(id).userId))

    @PostMapping("/api/parking/slots/{id}/activate")
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun activate(@PathVariable id: Long): SlotResponse = SlotResponse.from(parkingService.setActive(id, true, manager(id).userId))

    // Only a slot that was never allotted.
    @DeleteMapping("/api/parking/slots/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun deleteSlot(@PathVariable id: Long) {
        manager(id)
        parkingService.deleteSlot(id)
    }

    // ---- Allotment ----

    @PostMapping("/api/parking/slots/{id}/allot")
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun allot(@PathVariable id: Long, @Valid @RequestBody request: AllotRequest): SlotResponse {
        val access = manager(id)
        val view = parkingService.allot(id, AllotCommand(request.flatId!!, request.from, request.note, request.requestId), access.userId)
        return respond(listOf(view)).single()
    }

    @PostMapping("/api/parking/slots/{id}/release")
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun release(@PathVariable id: Long, @RequestBody(required = false) request: ReleaseRequest?): SlotResponse {
        val access = manager(id)
        return respond(listOf(parkingService.release(id, request?.on, request?.note, access.userId))).single()
    }

    // The flat holding the slot gives it up.
    @PostMapping("/api/parking/slots/{id}/surrender")
    @RequiresPermission(Permissions.PARKING_REQUEST_CREATE)
    fun surrender(@PathVariable id: Long): SlotResponse {
        val access = accessService.current()
        val view = parkingService.slot(id)
        val flatId = view.current?.flatId ?: throw NoSuchElementException("Your flat doesn't hold slot ${view.slot.slotNumber}")
        requireOnFlat(access, Permissions.PARKING_REQUEST_CREATE, flatId)
        return respond(listOf(parkingService.surrender(id, setOf(flatId), access.userId))).single()
    }

    @GetMapping("/api/parking/slots/{id}/history")
    @RequiresPermission(Permissions.PARKING_ADMIN_VIEW)
    fun history(@PathVariable id: Long): List<AllotmentResponse> {
        val slot = parkingService.getSlot(id)
        requireSocietyWide(Permissions.PARKING_ADMIN_VIEW, slot.societyId)
        val history = parkingService.history(id)
        val labels = parkingService.flatLabels(history.map { it.flatId })
        val names = parkingService.names(history.flatMap { listOfNotNull(it.allottedBy, it.releasedBy) })
        return history.map { AllotmentResponse.from(it, labels, names, slot.slotNumber) }
    }

    // ---- A flat's parking ----

    @GetMapping("/api/flats/{flatId}/parking")
    @RequiresPermission(Permissions.PARKING_SLOT_VIEW)
    fun ofFlat(@PathVariable flatId: Long): FlatParkingResponse {
        requireOnFlat(accessService.current(), Permissions.PARKING_SLOT_VIEW, flatId)
        val parking = parkingService.ofFlat(flatId)
        val labels = parkingService.flatLabels(listOf(flatId))
        val names = parkingService.names(
            parking.current.mapNotNull { it.current?.allottedBy } +
                parking.past.flatMap { (a, _) -> listOfNotNull(a.allottedBy, a.releasedBy) } +
                parking.requests.map { it.request.requestedBy }
        )
        return FlatParkingResponse(
            flatId = flatId,
            flat = labels.getValue(flatId),
            slots = parking.current.map { SlotResponse.from(it, labels, names) },
            past = parking.past.map { (a, slot) -> AllotmentResponse.from(a, labels, names, slot.slotNumber) },
            requests = parking.requests.map { RequestResponse.from(it, labels, names) },
            vehicles = vehicleService.ofFlat(flatId).let { list ->
                val slots = vehicleService.slotNumbers(list.mapNotNull { it.slotId })
                list.map { VehicleResponse.from(it, VehicleView.FLAT, labels, slots) }
            },
        )
    }

    @PostMapping("/api/flats/{flatId}/parking/requests")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.PARKING_REQUEST_CREATE)
    fun ask(@PathVariable flatId: Long, @Valid @RequestBody request: SlotAskRequest): RequestResponse {
        val access = accessService.current()
        requireOnFlat(access, Permissions.PARKING_REQUEST_CREATE, flatId)
        val view = parkingService.request(flatId, request.vehicleType!!, request.coveredPreferred, request.note, access.userId)
        return requestResponse(view)
    }

    @PostMapping("/api/parking/requests/{id}/withdraw")
    @RequiresPermission(Permissions.PARKING_REQUEST_CREATE)
    fun withdraw(@PathVariable id: Long): RequestResponse {
        val access = accessService.current()
        val flatId = parkingService.getRequest(id).flatId
        requireOnFlat(access, Permissions.PARKING_REQUEST_CREATE, flatId)
        return requestResponse(parkingService.withdraw(id, setOf(flatId), access.userId))
    }

    // ---- Waitlist ----

    // First come first; each request with its place in its vehicle type's queue.
    @GetMapping("/api/societies/{societyId}/parking/waitlist")
    @RequiresPermission(Permissions.PARKING_ADMIN_VIEW)
    fun waitlist(@PathVariable societyId: Long, @RequestParam(required = false) type: VehicleType?): List<RequestResponse> {
        requireSocietyWide(Permissions.PARKING_ADMIN_VIEW, societyId)
        val list = parkingService.waitlist(societyId, type)
        val labels = parkingService.flatLabels(list.map { it.request.flatId })
        val names = parkingService.names(list.map { it.request.requestedBy })
        return list.map { RequestResponse.from(it, labels, names) }
    }

    @PostMapping("/api/parking/requests/{id}/reject")
    @RequiresPermission(Permissions.PARKING_SLOT_MANAGE)
    fun reject(@PathVariable id: Long, @Valid @RequestBody request: ReasonRequest): RequestResponse {
        val societyId = parkingService.getRequest(id).societyId
        val access = requireSocietyWide(Permissions.PARKING_SLOT_MANAGE, societyId)
        return requestResponse(parkingService.reject(id, request.reason!!, access.userId))
    }

    // ---- Export ----

    // what=allotments: every allotment, current and past; what=vehicles: every vehicle, removed included.
    @GetMapping("/api/societies/{societyId}/parking/export")
    @RequiresPermission(Permissions.PARKING_ADMIN_EXPORT)
    fun export(@PathVariable societyId: Long, @RequestParam(defaultValue = "allotments") what: String): ResponseEntity<ByteArray> {
        requireSocietyWide(Permissions.PARKING_ADMIN_EXPORT, societyId)
        when (what) {
            "allotments" -> Unit
            "vehicles" -> return exportVehicles(societyId)
            "violations" -> return exportViolations(societyId)
            else -> throw IllegalArgumentException("what must be allotments, vehicles or violations")
        }
        val slots = parkingService.slots(societyId, SlotFilter())
        val rows = slots.flatMap { v -> parkingService.history(v.slot.id!!).map { v.slot to it } }
        val labels = parkingService.flatLabels(rows.map { it.second.flatId })
        val csv = Csv.write(
            listOf("slot", "area", "vehicle_type", "covered", "flat", "from", "to", "surrendered", "note"),
            rows.map { (slot, a) ->
                listOf(slot.slotNumber, slot.area, slot.vehicleType, slot.covered, labels[a.flatId], a.fromDate, a.toDate, a.surrendered, a.note)
            },
        )
        return Csv.download("parking-allotments-$societyId.csv", csv)
    }

    private fun exportVehicles(societyId: Long): ResponseEntity<ByteArray> {
        val vehicles = vehicleService.list(societyId, null, null)
        val labels = parkingService.flatLabels(vehicles.map { it.flatId })
        val slots = vehicleService.slotNumbers(vehicles.mapNotNull { it.slotId })
        val csv = Csv.write(
            listOf("number", "type", "make", "model", "colour", "flat", "slot", "sticker", "status"),
            vehicles.map {
                listOf(it.registrationNumber, it.vehicleType, it.make, it.model, it.colour, labels[it.flatId], it.slotId?.let(slots::get), it.stickerNumber, it.status)
            },
        )
        return Csv.download("parking-vehicles-$societyId.csv", csv)
    }

    private fun exportViolations(societyId: Long): ResponseEntity<ByteArray> {
        val list = violationService.list(societyId, null)
        val labels = parkingService.flatLabels(list.mapNotNull { it.flatId })
        val slots = vehicleService.slotNumbers(list.mapNotNull { it.slotId })
        val names = parkingService.names(list.map { it.reportedBy })
        val csv = Csv.write(
            listOf("reported_at", "vehicle", "kind", "flat", "slot", "place", "reported_by", "status", "fine", "reply", "decision_note"),
            list.map {
                listOf(
                    it.reportedAt, it.vehicleNumber, it.kind, it.flatId?.let(labels::get), it.slotId?.let(slots::get), it.place,
                    names[it.reportedBy], it.status, it.fineAmount, it.reply, it.decisionNote,
                )
            },
        )
        return Csv.download("parking-violations-$societyId.csv", csv)
    }

    // ---- Helpers ----

    private fun respond(views: List<SlotView>): List<SlotResponse> {
        val labels = parkingService.flatLabels(views.mapNotNull { it.current?.flatId })
        val names = parkingService.names(views.mapNotNull { it.current?.allottedBy })
        return views.map { SlotResponse.from(it, labels, names) }
    }

    private fun requestResponse(view: RequestView): RequestResponse = RequestResponse.from(
        view,
        parkingService.flatLabels(listOf(view.request.flatId)),
        parkingService.names(listOf(view.request.requestedBy)),
    )

    private fun manager(slotId: Long): Access =
        requireSocietyWide(Permissions.PARKING_SLOT_MANAGE, parkingService.getSlot(slotId).societyId)

    private fun requireSocietyWide(permission: String, societyId: Long): Access {
        val access = accessService.current()
        if (!access.canSocietyWide(permission, societyId)) throw AccessDeniedException("Missing permission: $permission for this society")
        return access
    }

    private fun requireOnFlat(access: Access, permission: String, flatId: Long) {
        if (!access.canOnFlat(permission, parkingService.societyOfFlat(flatId), flatId)) {
            throw AccessDeniedException("You can only see and ask for parking for your own flat")
        }
    }
}
