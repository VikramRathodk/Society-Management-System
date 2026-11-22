package org.devvikram.societymanagement.parking.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.parking.model.ParkingAllotment
import org.devvikram.societymanagement.parking.model.ParkingRequest
import org.devvikram.societymanagement.parking.model.ParkingSlot
import org.devvikram.societymanagement.parking.model.RequestStatus
import org.devvikram.societymanagement.parking.model.SlotPurpose
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.repository.ParkingAllotmentRepository
import org.devvikram.societymanagement.parking.repository.ParkingRequestRepository
import org.devvikram.societymanagement.parking.repository.ParkingSlotRepository
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.user.repository.UserRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// A slot's editable details; the whole set is replaced on update. monthlyCharge null = the default.
data class SlotDetails(
    val slotNumber: String,
    val vehicleType: VehicleType,
    val purpose: SlotPurpose = SlotPurpose.RESIDENT,
    val area: String? = null,
    val covered: Boolean = false,
    val monthlyCharge: BigDecimal? = null,
)

// Slots prefix + from..to, zero-padded to `digits` (default: as many as `to` has).
data class BulkSlots(
    val prefix: String,
    val from: Int,
    val to: Int,
    val digits: Int? = null,
    val vehicleType: VehicleType,
    val purpose: SlotPurpose = SlotPurpose.RESIDENT,
    val area: String? = null,
    val covered: Boolean = false,
    val monthlyCharge: BigDecimal? = null,
)

enum class SlotState { FREE, ALLOTTED, INACTIVE }

data class SlotFilter(
    val purpose: SlotPurpose? = null,
    val vehicleType: VehicleType? = null,
    val area: String? = null,
    val state: SlotState? = null,
)

data class AllotCommand(val flatId: Long, val from: LocalDate? = null, val note: String? = null, val requestId: Long? = null)

// A slot with its current allotment, if any.
data class SlotView(val slot: ParkingSlot, val current: ParkingAllotment?)

// A waiting request's place in its vehicle type's queue (1 = next); null when it isn't waiting.
data class RequestView(val request: ParkingRequest, val position: Int?)

// A flat's parking: what it holds now, what it held, and its requests (newest first).
data class FlatParking(
    val current: List<SlotView>,
    val past: List<Pair<ParkingAllotment, ParkingSlot>>,
    val requests: List<RequestView>,
)

// Slots, allotment with history, the request waitlist and surrender. The committee manages; a flat
// requests, withdraws and surrenders. A slot has at most one current allotment.
@Service
class ParkingService(
    private val slotRepository: ParkingSlotRepository,
    private val allotmentRepository: ParkingAllotmentRepository,
    private val requestRepository: ParkingRequestRepository,
    private val vehicleService: VehicleService,
    private val societyService: SocietyService,
    private val flatService: FlatService,
    private val settings: SocietySettingsService,
    private val userRepository: UserRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) {
    fun today(): LocalDate = LocalDate.now(clock.withZone(zone))

    // ---- Slots ----

    @Transactional
    fun createSlot(societyId: Long, details: SlotDetails, userId: Long): ParkingSlot {
        societyService.getById(societyId)
        val number = ParkingRules.slotNumber(details.slotNumber)
        if (slotRepository.numbersIn(societyId, listOf(number)).isNotEmpty()) throw ConflictException("Slot $number already exists")
        val slot = ParkingSlot(societyId, number, details.vehicleType, details.purpose, userId)
        apply(slot, details)
        return slotRepository.save(slot)
    }

    // All or nothing: refused if any of the numbers exists.
    @Transactional
    fun createSlots(societyId: Long, bulk: BulkSlots, userId: Long): List<ParkingSlot> {
        societyService.getById(societyId)
        require(bulk.from >= 0 && bulk.to >= bulk.from) { "'to' must not be below 'from'" }
        require(bulk.to - bulk.from < 500) { "At most 500 slots at a time" }
        val digits = bulk.digits ?: bulk.to.toString().length
        require(digits in 1..6) { "digits must be 1 to 6" }
        val prefix = bulk.prefix.trim()
        val numbers = (bulk.from..bulk.to).map { ParkingRules.slotNumber(prefix + it.toString().padStart(digits, '0')) }
        val taken = slotRepository.numbersIn(societyId, numbers)
        if (taken.isNotEmpty()) {
            throw ConflictException("These slots already exist: ${numbers.filter { it.lowercase() in taken }.take(10).joinToString()}")
        }
        val details = SlotDetails("", bulk.vehicleType, bulk.purpose, bulk.area, bulk.covered, bulk.monthlyCharge)
        return slotRepository.saveAll(
            numbers.map { n -> ParkingSlot(societyId, n, bulk.vehicleType, bulk.purpose, userId).also { apply(it, details) } }
        )
    }

    // The vehicle type and purpose can't change while the slot is allotted.
    @Transactional
    fun updateSlot(slotId: Long, details: SlotDetails, userId: Long): ParkingSlot {
        val slot = lock(slotId)
        val number = ParkingRules.slotNumber(details.slotNumber)
        if (!number.equals(slot.slotNumber, ignoreCase = true) && slotRepository.numbersIn(slot.societyId, listOf(number)).isNotEmpty()) {
            throw ConflictException("Slot $number already exists")
        }
        val allotted = allotmentRepository.findCurrent(slotId) != null
        if (allotted && (details.vehicleType != slot.vehicleType || details.purpose != slot.purpose)) {
            throw ConflictException("Release slot ${slot.slotNumber} before changing its vehicle type or purpose")
        }
        slot.slotNumber = number
        slot.vehicleType = details.vehicleType
        slot.purpose = details.purpose
        apply(slot, details)
        slot.updatedAt = Instant.now()
        slot.updatedBy = userId
        return slotRepository.save(slot)
    }

    @Transactional
    fun setActive(slotId: Long, active: Boolean, userId: Long): ParkingSlot {
        val slot = lock(slotId)
        if (!active && allotmentRepository.findCurrent(slotId) != null) {
            throw ConflictException("Release slot ${slot.slotNumber} before taking it out of use")
        }
        slot.active = active
        slot.updatedAt = Instant.now()
        slot.updatedBy = userId
        return slotRepository.save(slot)
    }

    // Only a slot that was never allotted; otherwise it is taken out of use.
    @Transactional
    fun deleteSlot(slotId: Long) {
        val slot = lock(slotId)
        if (allotmentRepository.existsForSlot(slotId)) {
            throw ConflictException("Slot ${slot.slotNumber} has been allotted before; take it out of use instead")
        }
        slotRepository.delete(slot)
    }

    // ---- Allotment ----

    // The committee gives a resident slot to a flat, from a day (default today). Allotting past the
    // head of the slot type's waitlist needs a note saying why.
    @Transactional
    fun allot(slotId: Long, command: AllotCommand, userId: Long): SlotView {
        val slot = lock(slotId)
        if (!slot.active) throw ConflictException("Slot ${slot.slotNumber} is out of use")
        if (slot.purpose != SlotPurpose.RESIDENT) throw ConflictException("Slot ${slot.slotNumber} is for visitors")
        if (flatService.societyIdOf(command.flatId) != slot.societyId) throw NoSuchElementException("Flat ${command.flatId} not found")
        if (allotmentRepository.findCurrent(slotId) != null) throw ConflictException("Slot ${slot.slotNumber} is already allotted; release it first")
        val from = command.from ?: today()
        allotmentRepository.findBySlot(slotId).lastOrNull()?.toDate?.let { last ->
            require(from.isAfter(last)) { "Slot ${slot.slotNumber} was held until $last; the new allotment must start after it" }
        }
        val note = ParkingRules.optional(command.note, 500, "The note")
        val request = command.requestId?.let { lockRequest(it) }?.also {
            if (it.status != RequestStatus.WAITING) throw ConflictException("The request is no longer waiting")
            if (it.flatId != command.flatId) throw IllegalArgumentException("The request is from another flat")
            if (it.vehicleType != slot.vehicleType) throw IllegalArgumentException("The request is for a ${it.vehicleType.name.lowercase()} slot")
        }
        val head = requestRepository.findWaiting(slot.societyId).firstOrNull { it.vehicleType == slot.vehicleType }
        if (head != null && head.id != request?.id && note == null) {
            throw IllegalArgumentException("Flats are waiting for a ${slot.vehicleType.name.lowercase()} slot; say why this allotment goes ahead of them")
        }
        // Converting a request keeps the flat's count the same; a direct allotment adds one.
        if (request == null) checkLimit(slot.societyId, command.flatId, slot.vehicleType)
        val allotment = allotmentRepository.save(ParkingAllotment(slotId, command.flatId, from, userId).also { it.note = note })
        request?.let {
            it.status = RequestStatus.ALLOTTED
            it.decidedAt = Instant.now()
            it.decidedBy = userId
            it.allotmentId = allotment.id
            it.reason = note.takeIf { head != null && head.id != request.id }
            requestRepository.save(it)
        }
        events.publishEvent(SlotAllotted(slot.id!!, slot.slotNumber, command.flatId, from))
        return SlotView(slot, allotment)
    }

    // The committee takes a slot back, on a day (default today; not in the future).
    @Transactional
    fun release(slotId: Long, on: LocalDate?, note: String?, userId: Long): SlotView {
        val slot = lock(slotId)
        val allotment = release(slot, on, userId, surrendered = false)
        ParkingRules.optional(note, 500, "The note")?.let { allotment.note = listOfNotNull(allotment.note, it).joinToString(" · ").take(500) }
        allotmentRepository.save(allotment)
        events.publishEvent(SlotReleased(slot.id!!, slot.slotNumber, allotment.flatId, surrendered = false))
        return SlotView(slot, null)
    }

    // The flat gives its own slot up, today. flatIds: the flats the caller acts for.
    @Transactional
    fun surrender(slotId: Long, flatIds: Set<Long>, userId: Long): SlotView {
        val slot = lock(slotId)
        val current = allotmentRepository.findCurrent(slotId)
        if (current == null || current.flatId !in flatIds) throw NoSuchElementException("Your flat doesn't hold slot ${slot.slotNumber}")
        release(slot, null, userId, surrendered = true)
        events.publishEvent(SlotReleased(slot.id!!, slot.slotNumber, current.flatId, surrendered = true))
        return SlotView(slot, null)
    }

    private fun release(slot: ParkingSlot, on: LocalDate?, userId: Long, surrendered: Boolean): ParkingAllotment {
        val allotment = allotmentRepository.findCurrent(slot.id!!) ?: throw ConflictException("Slot ${slot.slotNumber} isn't allotted")
        val day = on ?: today()
        require(!day.isAfter(today())) { "A slot can't be released on a future day" }
        require(!day.isBefore(allotment.fromDate)) { "The allotment began on ${allotment.fromDate}" }
        allotment.toDate = day
        allotment.releasedBy = userId
        allotment.releasedAt = Instant.now()
        allotment.surrendered = surrendered
        vehicleService.unlinkSlot(slot.id!!)
        return allotmentRepository.save(allotment)
    }

    // ---- Requests ----

    @Transactional
    fun request(flatId: Long, vehicleType: VehicleType, coveredPreferred: Boolean, note: String?, userId: Long): RequestView {
        val societyId = flatService.societyIdOf(flatId)
        checkLimit(societyId, flatId, vehicleType)
        val request = requestRepository.save(
            ParkingRequest(societyId, flatId, vehicleType, coveredPreferred, ParkingRules.optional(note, 500, "The note"), userId)
        )
        val position = positions(societyId)[request.id]
        events.publishEvent(SlotRequested(request.id!!, societyId, flatService.labelOf(flatId), vehicleType, position ?: 1))
        return RequestView(request, position)
    }

    // The flat changes its mind. flatIds: the flats the caller acts for.
    @Transactional
    fun withdraw(requestId: Long, flatIds: Set<Long>, userId: Long): RequestView {
        val request = lockRequest(requestId)
        if (request.flatId !in flatIds) throw NoSuchElementException("Request $requestId not found")
        if (request.status != RequestStatus.WAITING) throw ConflictException("The request is no longer waiting")
        request.status = RequestStatus.WITHDRAWN
        request.decidedAt = Instant.now()
        request.decidedBy = userId
        return RequestView(requestRepository.save(request), null)
    }

    @Transactional
    fun reject(requestId: Long, reason: String, userId: Long): RequestView {
        val clean = ParkingRules.optional(reason, 500, "The reason") ?: throw IllegalArgumentException("Say why the request is rejected")
        val request = lockRequest(requestId)
        if (request.status != RequestStatus.WAITING) throw ConflictException("The request is no longer waiting")
        request.status = RequestStatus.REJECTED
        request.reason = clean
        request.decidedAt = Instant.now()
        request.decidedBy = userId
        requestRepository.save(request)
        events.publishEvent(RequestRejected(request.id!!, request.flatId, request.vehicleType, clean))
        return RequestView(request, null)
    }

    // ---- Reads ----

    fun getSlot(slotId: Long): ParkingSlot = slotRepository.findById(slotId) ?: throw NoSuchElementException("Parking slot $slotId not found")

    fun getRequest(requestId: Long): ParkingRequest =
        requestRepository.findById(requestId) ?: throw NoSuchElementException("Request $requestId not found")

    fun slot(slotId: Long): SlotView = SlotView(getSlot(slotId), allotmentRepository.findCurrent(slotId))

    // By slot number.
    fun slots(societyId: Long, filter: SlotFilter): List<SlotView> {
        societyService.getById(societyId)
        val slots = slotRepository.findBySociety(societyId)
        val current = allotmentRepository.findCurrentBySlots(slots.map { it.id!! }).associateBy { it.slotId }
        return slots.map { SlotView(it, current[it.id]) }
            .filter { filter.purpose == null || it.slot.purpose == filter.purpose }
            .filter { filter.vehicleType == null || it.slot.vehicleType == filter.vehicleType }
            .filter { filter.area == null || it.slot.area.equals(filter.area.trim(), ignoreCase = true) }
            .filter { v ->
                when (filter.state) {
                    null -> true
                    SlotState.INACTIVE -> !v.slot.active
                    SlotState.ALLOTTED -> v.current != null
                    SlotState.FREE -> v.slot.active && v.current == null
                }
            }
    }

    fun history(slotId: Long): List<ParkingAllotment> {
        getSlot(slotId)
        return allotmentRepository.findBySlot(slotId)
    }

    fun ofFlat(flatId: Long): FlatParking {
        val societyId = flatService.societyIdOf(flatId)
        val allotments = allotmentRepository.findByFlat(flatId)
        val slots = slotRepository.findByIds(allotments.map { it.slotId }.toSet()).associateBy { it.id!! }
        val positions = positions(societyId)
        return FlatParking(
            current = allotments.filter { it.current }.map { SlotView(slots.getValue(it.slotId), it) },
            past = allotments.filter { !it.current }.reversed().map { it to slots.getValue(it.slotId) },
            requests = requestRepository.findByFlat(flatId).map { RequestView(it, positions[it.id]) },
        )
    }

    // The queue, first come first; type narrows it.
    fun waitlist(societyId: Long, type: VehicleType?): List<RequestView> {
        societyService.getById(societyId)
        val positions = positions(societyId)
        return requestRepository.findWaiting(societyId)
            .filter { type == null || it.vehicleType == type }
            .map { RequestView(it, positions[it.id]) }
    }

    fun flatLabels(flatIds: Collection<Long>): Map<Long, String> = flatIds.toSet().associateWith { flatService.labelOf(it) }

    fun names(userIds: Collection<Long>): Map<Long, String> =
        if (userIds.isEmpty()) emptyMap() else userRepository.findAllById(userIds.toSet()).associate { it.id!! to it.name }

    fun societyOfFlat(flatId: Long): Long = flatService.societyIdOf(flatId)

    // ---- Helpers ----

    // Request id → place in its vehicle type's queue.
    private fun positions(societyId: Long): Map<Long, Int> =
        requestRepository.findWaiting(societyId).groupBy { it.vehicleType }
            .flatMap { (_, queue) -> queue.mapIndexed { i, r -> r.id!! to i + 1 } }
            .toMap()

    // Slots held plus slots waited for, of the type, must stay within the society's limit.
    private fun checkLimit(societyId: Long, flatId: Long, type: VehicleType) {
        val key = when (type) {
            VehicleType.CAR -> SocietySettingKeys.MAX_CAR_SLOTS_PER_FLAT
            VehicleType.BIKE -> SocietySettingKeys.MAX_BIKE_SLOTS_PER_FLAT
            VehicleType.OTHER -> return
        }
        val max = settings.integer(societyId, key)
        if (max == 0L) return
        val held = allotmentRepository.findByFlat(flatId).filter { it.current }
        val heldOfType = slotRepository.findByIds(held.map { it.slotId }).count { it.vehicleType == type }
        val waiting = requestRepository.findByFlat(flatId).count { it.status == RequestStatus.WAITING && it.vehicleType == type }
        if (heldOfType + waiting + 1 > max) {
            val what = if (type == VehicleType.CAR) "car" else "two-wheeler"
            throw ConflictException("A flat can have at most $max $what slot${if (max == 1L) "" else "s"}, counting the ones it is waiting for")
        }
    }

    private fun apply(slot: ParkingSlot, details: SlotDetails) {
        details.monthlyCharge?.let { require(it.signum() >= 0 && it.scale() <= 2) { "The monthly charge must be a positive amount in rupees and paise" } }
        slot.area = ParkingRules.optional(details.area, 60, "The area")
        slot.covered = details.covered
        slot.monthlyCharge = details.monthlyCharge
    }

    private fun lock(slotId: Long): ParkingSlot = slotRepository.lock(slotId) ?: throw NoSuchElementException("Parking slot $slotId not found")

    private fun lockRequest(requestId: Long): ParkingRequest =
        requestRepository.lock(requestId) ?: throw NoSuchElementException("Request $requestId not found")
}

object ParkingRules {
    fun slotNumber(raw: String): String {
        val clean = raw.trim()
        require(clean.isNotEmpty()) { "Slot number must not be blank" }
        require(clean.length <= 20) { "Slot number can be at most 20 characters" }
        return clean
    }

    fun optional(raw: String?, max: Int, what: String): String? {
        val clean = raw?.trim()?.ifEmpty { null } ?: return null
        require(clean.length <= max) { "$what can be at most $max characters" }
        return clean
    }
}
