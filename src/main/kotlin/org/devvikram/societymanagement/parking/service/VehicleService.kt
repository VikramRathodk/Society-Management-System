package org.devvikram.societymanagement.parking.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.storage.DocumentFormat
import org.devvikram.societymanagement.common.storage.Photo
import org.devvikram.societymanagement.common.storage.PhotoStorage
import org.devvikram.societymanagement.parking.model.Vehicle
import org.devvikram.societymanagement.parking.model.VehicleStatus
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.repository.ParkingAllotmentRepository
import org.devvikram.societymanagement.parking.repository.ParkingSlotRepository
import org.devvikram.societymanagement.parking.repository.VehicleRepository
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

// Who acts: approver = PARKING.VEHICLE.APPROVE across the society (the committee); flatIds = the flats
// the caller may act for through PARKING.VEHICLE.CREATE (empty for the committee acting society-wide).
data class VehicleActor(val userId: Long, val approver: Boolean, val flatIds: Set<Long> = emptySet())

class RcUpload(val data: ByteArray, val filename: String?)

data class VehicleDetails(
    val registrationNumber: String,
    val vehicleType: VehicleType,
    val make: String? = null,
    val model: String? = null,
    val colour: String? = null,
    val slotId: Long? = null,
)

// null leaves a field unchanged; clearSlot unlinks the slot.
data class VehicleChanges(
    val registrationNumber: String? = null,
    val vehicleType: VehicleType? = null,
    val make: String? = null,
    val model: String? = null,
    val colour: String? = null,
    val slotId: Long? = null,
    val clearSlot: Boolean = false,
)

// The vehicle registry: residents register their flat's vehicles, the committee approves them and each
// approved vehicle gets the society's next sticker number. A number belongs to one live vehicle.
@Service
class VehicleService(
    private val vehicleRepository: VehicleRepository,
    private val slotRepository: ParkingSlotRepository,
    private val allotmentRepository: ParkingAllotmentRepository,
    private val flatService: FlatService,
    private val settings: SocietySettingsService,
    private val storage: PhotoStorage,
    private val events: ApplicationEventPublisher,
) {
    @Transactional
    fun register(flatId: Long, details: VehicleDetails, rc: RcUpload?, actor: VehicleActor): Vehicle {
        val societyId = flatService.societyIdOf(flatId)
        val number = VehicleNumbers.normalise(details.registrationNumber)
        requireFree(societyId, number, null)
        val max = settings.integer(societyId, SocietySettingKeys.MAX_VEHICLES_PER_FLAT)
        if (max > 0 && vehicleRepository.findByFlat(flatId).count { it.status.live } >= max) {
            throw ConflictException("A flat can register at most $max vehicles; remove one first")
        }
        val vehicle = Vehicle(societyId, flatId, number, details.vehicleType, actor.userId)
        describe(vehicle, details.make, details.model, details.colour)
        details.slotId?.let { vehicle.slotId = flatSlot(flatId, it) }
        rc?.let { putRc(vehicle, it) }
        val approveNow = actor.approver || !settings.boolean(societyId, SocietySettingKeys.VEHICLE_APPROVAL_REQUIRED)
        if (approveNow) approve(vehicle, actor.userId)
        vehicleRepository.save(vehicle)
        if (!approveNow) events.publishEvent(VehiclePending(vehicle.id!!, societyId, number, flatService.labelOf(flatId)))
        return vehicle
    }

    // The flat changes details and its slot at any time; the number and type only until approved
    // (a rejected vehicle changed this way goes back for approval). The committee changes anything.
    @Transactional
    fun update(vehicleId: Long, changes: VehicleChanges, actor: VehicleActor): Vehicle {
        val vehicle = lockLive(vehicleId)
        requireCanEdit(vehicle, actor)
        val identity = (changes.registrationNumber != null &&
            VehicleNumbers.normalise(changes.registrationNumber) != vehicle.registrationNumber) ||
            (changes.vehicleType != null && changes.vehicleType != vehicle.vehicleType)
        if (identity && !actor.approver && vehicle.status == VehicleStatus.APPROVED) {
            throw ConflictException("${vehicle.registrationNumber} is approved; ask the committee to change its number or type")
        }
        changes.registrationNumber?.let {
            val number = VehicleNumbers.normalise(it)
            if (number != vehicle.registrationNumber) requireFree(vehicle.societyId, number, vehicle.id)
            vehicle.registrationNumber = number
        }
        changes.vehicleType?.let { vehicle.vehicleType = it }
        describe(vehicle, changes.make ?: vehicle.make, changes.model ?: vehicle.model, changes.colour ?: vehicle.colour)
        when {
            changes.clearSlot -> vehicle.slotId = null
            changes.slotId != null -> vehicle.slotId = flatSlot(vehicle.flatId, changes.slotId)
        }
        resubmitIfRejected(vehicle, actor)
        touch(vehicle, actor)
        return vehicleRepository.save(vehicle)
    }

    @Transactional
    fun setRc(vehicleId: Long, rc: RcUpload, actor: VehicleActor): Vehicle {
        val vehicle = lockLive(vehicleId)
        requireCanEdit(vehicle, actor)
        val old = vehicle.rcKey
        putRc(vehicle, rc)
        resubmitIfRejected(vehicle, actor)
        touch(vehicle, actor)
        vehicleRepository.save(vehicle)
        old?.let(storage::delete)
        return vehicle
    }

    // Kept as history; the sticker number isn't given out again.
    @Transactional
    fun remove(vehicleId: Long, actor: VehicleActor): Vehicle {
        val vehicle = lockLive(vehicleId)
        requireCanEdit(vehicle, actor)
        vehicle.status = VehicleStatus.REMOVED
        vehicle.removedAt = Instant.now()
        vehicle.removedBy = actor.userId
        vehicle.slotId = null
        return vehicleRepository.save(vehicle)
    }

    @Transactional
    fun approve(vehicleId: Long, actor: VehicleActor): Vehicle {
        requireApprover(actor)
        val vehicle = lock(vehicleId)
        when (vehicle.status) {
            VehicleStatus.APPROVED -> throw ConflictException("${vehicle.registrationNumber} is already approved")
            VehicleStatus.REMOVED -> throw ConflictException("${vehicle.registrationNumber} was removed")
            VehicleStatus.REJECTED -> requireFree(vehicle.societyId, vehicle.registrationNumber, vehicle.id)
            VehicleStatus.PENDING -> Unit
        }
        approve(vehicle, actor.userId)
        vehicleRepository.save(vehicle)
        events.publishEvent(VehicleReviewed(vehicle.id!!, vehicle.flatId, vehicle.registrationNumber, vehicle.stickerNumber, null))
        return vehicle
    }

    @Transactional
    fun reject(vehicleId: Long, reason: String, actor: VehicleActor): Vehicle {
        requireApprover(actor)
        val clean = ParkingRules.optional(reason, 500, "The reason") ?: throw IllegalArgumentException("Say why the vehicle is rejected")
        val vehicle = lock(vehicleId)
        if (vehicle.status != VehicleStatus.PENDING) throw ConflictException("Only a vehicle waiting for approval can be rejected")
        vehicle.status = VehicleStatus.REJECTED
        vehicle.rejectionReason = clean
        vehicle.rejectedAt = Instant.now()
        vehicle.rejectedBy = actor.userId
        vehicle.slotId = null
        vehicleRepository.save(vehicle)
        events.publishEvent(VehicleReviewed(vehicle.id!!, vehicle.flatId, vehicle.registrationNumber, null, clean))
        return vehicle
    }

    // A released slot no longer carries the flat's vehicles.
    @Transactional
    fun unlinkSlot(slotId: Long) {
        vehicleRepository.findBySlot(slotId).forEach {
            it.slotId = null
            vehicleRepository.save(it)
        }
    }

    // ---- Reads ----

    fun get(vehicleId: Long): Vehicle = vehicleRepository.findById(vehicleId) ?: throw NoSuchElementException("Vehicle $vehicleId not found")

    fun ofFlat(flatId: Long, includeGone: Boolean = false): List<Vehicle> =
        vehicleRepository.findByFlat(flatId).filter { includeGone || it.status != VehicleStatus.REMOVED }

    // q matches part of the number.
    fun list(societyId: Long, status: VehicleStatus?, q: String?): List<Vehicle> {
        val text = q?.let { VehicleNumbers.searchText(it) }?.ifEmpty { null }
        return vehicleRepository.findBySociety(societyId)
            .filter { status == null || it.status == status }
            .filter { text == null || it.registrationNumber.contains(text) }
    }

    // At the gate: live vehicles whose number contains what the guard typed (at least 3 characters).
    fun search(societyId: Long, number: String): List<Vehicle> {
        val text = VehicleNumbers.searchText(number)
        require(text.length >= 3) { "Type at least 3 letters or digits of the number" }
        return vehicleRepository.searchLive(societyId, text)
    }

    fun rc(vehicleId: Long): Pair<Vehicle, Photo> {
        val vehicle = get(vehicleId)
        val key = vehicle.rcKey ?: throw NoSuchElementException("No RC on file")
        return vehicle to (storage.load(key) ?: throw NoSuchElementException("The RC is missing"))
    }

    fun slotNumbers(slotIds: Collection<Long>): Map<Long, String> =
        slotRepository.findByIds(slotIds.toSet()).associate { it.id!! to it.slotNumber }

    // ---- Helpers ----

    private fun approve(vehicle: Vehicle, userId: Long) {
        // The sticker first: the counter's native query flushes pending changes, and an approved row
        // must already carry its sticker.
        if (vehicle.stickerNumber == null) vehicle.stickerNumber = "P-" + vehicleRepository.nextSticker(vehicle.societyId).toString().padStart(4, '0')
        vehicle.status = VehicleStatus.APPROVED
        vehicle.approvedAt = Instant.now()
        vehicle.approvedBy = userId
        vehicle.rejectionReason = null
    }

    private fun requireFree(societyId: Long, number: String, exceptId: Long?) {
        vehicleRepository.findLiveByNumber(societyId, number)?.takeIf { it.id != exceptId }?.let {
            throw ConflictException("$number is already registered in the society")
        }
    }

    // The slot must be allotted to the flat now.
    private fun flatSlot(flatId: Long, slotId: Long): Long {
        val slot = slotRepository.findById(slotId) ?: throw IllegalArgumentException("Slot $slotId not found")
        if (allotmentRepository.findCurrent(slotId)?.flatId != flatId) {
            throw IllegalArgumentException("Slot ${slot.slotNumber} isn't allotted to this flat")
        }
        return slotId
    }

    private fun requireCanEdit(vehicle: Vehicle, actor: VehicleActor) {
        if (!actor.approver && vehicle.flatId !in actor.flatIds) throw AccessDeniedException("You can only change your own flat's vehicles")
    }

    // A rejected vehicle changed by its flat goes back for approval.
    private fun resubmitIfRejected(vehicle: Vehicle, actor: VehicleActor) {
        if (vehicle.status == VehicleStatus.REJECTED && !actor.approver) {
            vehicle.status = VehicleStatus.PENDING
            vehicle.rejectedAt = null
            vehicle.rejectedBy = null
            requireFree(vehicle.societyId, vehicle.registrationNumber, vehicle.id)
            events.publishEvent(VehiclePending(vehicle.id!!, vehicle.societyId, vehicle.registrationNumber, flatService.labelOf(vehicle.flatId)))
        }
    }

    private fun requireApprover(actor: VehicleActor) {
        if (!actor.approver) throw AccessDeniedException("Only the committee approves vehicles")
    }

    private fun describe(vehicle: Vehicle, make: String?, model: String?, colour: String?) {
        vehicle.make = ParkingRules.optional(make, 40, "The make")
        vehicle.model = ParkingRules.optional(model, 40, "The model")
        vehicle.colour = ParkingRules.optional(colour, 30, "The colour")
    }

    private fun putRc(vehicle: Vehicle, rc: RcUpload) {
        require(rc.data.isNotEmpty()) { "The file is empty" }
        require(rc.data.size <= DocumentFormat.MAX_BYTES) { "Files can be at most 5 MB" }
        val type = DocumentFormat.detect(rc.data) ?: throw IllegalArgumentException("The RC must be a PDF, JPEG, PNG or WebP file")
        vehicle.rcKey = storage.save(rc.data, type)
        vehicle.rcName = rc.filename?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.take(255)?.ifEmpty { null }
        vehicle.rcType = type
        vehicle.rcSize = rc.data.size
    }

    private fun touch(vehicle: Vehicle, actor: VehicleActor) {
        vehicle.updatedAt = Instant.now()
        vehicle.updatedBy = actor.userId
    }

    private fun lock(vehicleId: Long): Vehicle = vehicleRepository.lock(vehicleId) ?: throw NoSuchElementException("Vehicle $vehicleId not found")

    private fun lockLive(vehicleId: Long): Vehicle {
        val vehicle = lock(vehicleId)
        if (vehicle.status == VehicleStatus.REMOVED) throw ConflictException("${vehicle.registrationNumber} was removed")
        return vehicle
    }
}

object VehicleNumbers {
    private val shape = Regex("[A-Z0-9]{5,11}")

    // "mh 12 ab-1234" → "MH12AB1234". Indian numbers, including BH series (22BH1234AB).
    fun normalise(raw: String): String {
        val clean = searchText(raw)
        require(shape.matches(clean) && clean.any { it.isLetter() } && clean.any { it.isDigit() }) {
            "Enter the registration number as on the RC, e.g. MH12AB1234"
        }
        return clean
    }

    fun searchText(raw: String): String = raw.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
}
