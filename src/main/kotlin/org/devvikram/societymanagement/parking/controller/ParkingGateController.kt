package org.devvikram.societymanagement.parking.controller

import jakarta.validation.Valid
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.parking.dto.DecideRequest
import org.devvikram.societymanagement.parking.dto.ParkVisitorRequest
import org.devvikram.societymanagement.parking.dto.ReplyRequest
import org.devvikram.societymanagement.parking.dto.ReportViolationRequest
import org.devvikram.societymanagement.parking.dto.ViolationResponse
import org.devvikram.societymanagement.parking.dto.ViolationView
import org.devvikram.societymanagement.parking.dto.VisitorParkingResponse
import org.devvikram.societymanagement.parking.dto.VisitorSlotResponse
import org.devvikram.societymanagement.parking.model.ParkingViolation
import org.devvikram.societymanagement.parking.model.ViolationStatus
import org.devvikram.societymanagement.parking.model.VisitorParking
import org.devvikram.societymanagement.parking.service.ParkingService
import org.devvikram.societymanagement.parking.service.ReportCommand
import org.devvikram.societymanagement.parking.service.VehicleService
import org.devvikram.societymanagement.parking.service.ViolationService
import org.devvikram.societymanagement.parking.service.VisitorParkingService
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

// Visitor parking and wrong-parking reports (within one society; part of the paid parking module, but
// the gate's actions keep working while a subscription is suspended):
//  - GUARD and above see the visitor slots (PARKING.GATE.VIEW), park visitors and free the slots
//    (PARKING.VISITOR.UPDATE);
//  - residents and GUARD and above report wrong parking (PARKING.VIOLATION.CREATE); the matched flat sees
//    the reports against it and replies once; nobody but the committee sees who reported;
//  - COMMITTEE and above see every report with the flat's offence count and decide (PARKING.VIOLATION.DECIDE).
@RestController
class ParkingGateController(
    private val visitorParking: VisitorParkingService,
    private val violations: ViolationService,
    private val parkingService: ParkingService,
    private val vehicleService: VehicleService,
    private val accessService: AccessService,
) {
    // ---- Visitor parking ----

    @GetMapping("/api/societies/{societyId}/parking/visitor-slots")
    @RequiresPermission(Permissions.PARKING_GATE_VIEW)
    fun visitorSlots(@PathVariable societyId: Long): List<VisitorSlotResponse> {
        requireSocietyWide(Permissions.PARKING_GATE_VIEW, societyId)
        val views = visitorParking.visitorSlots(societyId)
        val labels = parkingService.flatLabels(views.mapNotNull { it.parking?.flatId })
        return views.map { v ->
            VisitorSlotResponse(
                slotId = v.slot.id!!,
                slotNumber = v.slot.slotNumber,
                area = v.slot.area,
                vehicleType = v.slot.vehicleType,
                occupied = v.parking != null,
                parking = v.parking?.let { VisitorParkingResponse.from(it, v.slot.slotNumber, labels[it.flatId] ?: "") },
                visitorName = v.visitorName,
                overstaying = v.overstaying,
            )
        }
    }

    @PostMapping("/api/visitors/{visitorId}/parking")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.PARKING_VISITOR_UPDATE)
    fun park(@PathVariable visitorId: Long, @Valid @RequestBody request: ParkVisitorRequest): VisitorParkingResponse {
        val access = requireSocietyWide(Permissions.PARKING_VISITOR_UPDATE, visitorParking.societyOfVisitor(visitorId))
        return parkingResponse(visitorParking.assign(visitorId, request.slotId!!, request.vehicleNumber, access.userId))
    }

    // The visitor's slot, if they are parked.
    @GetMapping("/api/visitors/{visitorId}/parking")
    @RequiresPermission(Permissions.PARKING_GATE_VIEW)
    fun parkingOf(@PathVariable visitorId: Long): VisitorParkingResponse {
        requireSocietyWide(Permissions.PARKING_GATE_VIEW, visitorParking.societyOfVisitor(visitorId))
        return parkingResponse(visitorParking.openForVisitor(visitorId) ?: throw NoSuchElementException("The visitor isn't parked"))
    }

    @PostMapping("/api/parking/visitor/{id}/free")
    @RequiresPermission(Permissions.PARKING_VISITOR_UPDATE)
    fun free(@PathVariable id: Long): VisitorParkingResponse {
        val access = requireSocietyWide(Permissions.PARKING_VISITOR_UPDATE, visitorParking.get(id).societyId)
        return parkingResponse(visitorParking.free(id, access.userId))
    }

    // ---- Violations ----

    @PostMapping("/api/societies/{societyId}/parking/violations", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.PARKING_VIOLATION_CREATE)
    fun report(
        @PathVariable societyId: Long,
        @Valid @ModelAttribute request: ReportViolationRequest,
        @RequestPart("photo", required = false) photo: MultipartFile?,
    ): ViolationResponse {
        val access = accessService.current()
        access.requireIn(Permissions.PARKING_VIOLATION_CREATE, societyId)
        val violation = violations.report(
            societyId,
            ReportCommand(request.vehicleNumber!!, request.kind!!, request.slotId, request.place, request.note, photo?.takeUnless { it.isEmpty }?.bytes),
            access.userId,
        )
        return respond(access, listOf(violation)).single()
    }

    @GetMapping("/api/societies/{societyId}/parking/violations")
    @RequiresPermission(Permissions.PARKING_VIOLATION_DECIDE)
    fun list(@PathVariable societyId: Long, @RequestParam(required = false) status: ViolationStatus?): List<ViolationResponse> {
        val access = requireSocietyWide(Permissions.PARKING_VIOLATION_DECIDE, societyId)
        return respond(access, violations.list(societyId, status))
    }

    // Reports against the flat's vehicles.
    @GetMapping("/api/flats/{flatId}/parking/violations")
    @RequiresPermission(Permissions.PARKING_SLOT_VIEW)
    fun ofFlat(@PathVariable flatId: Long): List<ViolationResponse> {
        val access = accessService.current()
        if (!access.canOnFlat(Permissions.PARKING_SLOT_VIEW, parkingService.societyOfFlat(flatId), flatId)) {
            throw AccessDeniedException("You can only see your own flat's reports")
        }
        return respond(access, violations.ofFlat(flatId), ViolationView.FLAT)
    }

    @GetMapping("/api/parking/violations/{id}")
    fun get(@PathVariable id: Long): ViolationResponse {
        val access = accessService.current()
        return respond(access, listOf(violations.get(id))).single()
    }

    @GetMapping("/api/parking/violations/{id}/photo")
    fun photo(@PathVariable id: Long): ResponseEntity<ByteArray> {
        val access = accessService.current()
        viewOf(access, violations.get(id)) ?: throw AccessDeniedException("You cannot see this report")
        val photo = violations.photo(id)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(photo.contentType))
            .cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .body(photo.data)
    }

    @PostMapping("/api/parking/violations/{id}/reply")
    @RequiresPermission(Permissions.PARKING_VIOLATION_CREATE)
    fun reply(@PathVariable id: Long, @Valid @RequestBody request: ReplyRequest): ViolationResponse {
        val access = accessService.current()
        val violation = violations.get(id)
        val flats = violation.flatId?.takeIf { access.canOnFlat(Permissions.PARKING_VIOLATION_CREATE, violation.societyId, it) }
        return respond(access, listOf(violations.reply(id, request.text!!, setOfNotNull(flats), access.userId))).single()
    }

    @PostMapping("/api/parking/violations/{id}/decide")
    @RequiresPermission(Permissions.PARKING_VIOLATION_DECIDE)
    fun decide(@PathVariable id: Long, @Valid @RequestBody request: DecideRequest): ViolationResponse {
        val access = requireSocietyWide(Permissions.PARKING_VIOLATION_DECIDE, violations.get(id).societyId)
        return respond(access, listOf(violations.decide(id, request.outcome!!, request.amount, request.note, access.userId))).single()
    }

    // ---- Helpers ----

    private fun parkingResponse(p: VisitorParking): VisitorParkingResponse {
        val slot = parkingService.getSlot(p.slotId)
        return VisitorParkingResponse.from(p, slot.slotNumber, parkingService.flatLabels(listOf(p.flatId)).getValue(p.flatId))
    }

    // Each report as the caller may see it; ones they may not see are refused (single) or left out (lists).
    private fun respond(access: Access, list: List<ParkingViolation>, forced: ViolationView? = null): List<ViolationResponse> {
        val shown = list.mapNotNull { v -> (forced ?: viewOf(access, v))?.let { v to it } }
        if (shown.isEmpty() && list.size == 1) throw AccessDeniedException("You cannot see this report")
        val labels = parkingService.flatLabels(shown.mapNotNull { it.first.flatId })
        val slots = vehicleService.slotNumbers(shown.mapNotNull { it.first.slotId })
        val names = parkingService.names(shown.flatMap { (v, _) -> listOfNotNull(v.reportedBy, v.decidedBy) })
        val offences = violations.offences(shown.mapNotNull { it.first.flatId })
        return shown.map { (v, view) -> ViolationResponse.from(v, view, labels, slots, names, offences) }
    }

    private fun viewOf(access: Access, v: ParkingViolation): ViolationView? = when {
        access.canSocietyWide(Permissions.PARKING_VIOLATION_DECIDE, v.societyId) -> ViolationView.FULL
        v.flatId != null && access.canOnFlat(Permissions.PARKING_SLOT_VIEW, v.societyId, v.flatId!!) -> ViolationView.FLAT
        v.reportedBy == access.userId -> ViolationView.FLAT
        else -> null
    }

    private fun requireSocietyWide(permission: String, societyId: Long): Access {
        val access = accessService.current()
        if (!access.canSocietyWide(permission, societyId)) throw AccessDeniedException("Missing permission: $permission for this society")
        return access
    }
}
