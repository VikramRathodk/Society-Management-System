package org.devvikram.societymanagement.parking.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.storage.ImageFormat
import org.devvikram.societymanagement.common.storage.Photo
import org.devvikram.societymanagement.common.storage.PhotoStorage
import org.devvikram.societymanagement.maintenance.model.FlatChargeKind
import org.devvikram.societymanagement.maintenance.service.FlatChargeService
import org.devvikram.societymanagement.maintenance.service.NewFlatCharge
import org.devvikram.societymanagement.parking.model.ParkingViolation
import org.devvikram.societymanagement.parking.model.ViolationKind
import org.devvikram.societymanagement.parking.model.ViolationStatus
import org.devvikram.societymanagement.parking.repository.ParkingSlotRepository
import org.devvikram.societymanagement.parking.repository.ParkingViolationRepository
import org.devvikram.societymanagement.parking.repository.VehicleRepository
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ReportCommand(
    val vehicleNumber: String,
    val kind: ViolationKind,
    val slotId: Long? = null,
    val place: String? = null,
    val note: String? = null,
    val photo: ByteArray? = null,
)

enum class ViolationOutcome { DISMISS, WARN, FINE }

// Wrong-parking reports: anyone in the society reports, the registered vehicle's flat is matched and may
// explain once, and the committee dismisses, warns or fines. A fine goes on the flat's next bill.
@Service
class ViolationService(
    private val violationRepository: ParkingViolationRepository,
    private val vehicleRepository: VehicleRepository,
    private val slotRepository: ParkingSlotRepository,
    private val flatCharges: FlatChargeService,
    private val settings: SocietySettingsService,
    private val storage: PhotoStorage,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) {
    @Transactional
    fun report(societyId: Long, command: ReportCommand, reporterId: Long): ParkingViolation {
        val number = VehicleNumbers.searchText(command.vehicleNumber)
        require(number.length in 4..15) { "Give the vehicle number, at least 4 letters or digits" }
        command.slotId?.let { id ->
            val slot = slotRepository.findById(id)
            require(slot != null && slot.societyId == societyId) { "Slot $id not found" }
        }
        val place = ParkingRules.optional(command.place, 100, "The place")
        require(command.slotId != null || place != null) { "Say where it is parked: a slot or a place" }
        val violation = ParkingViolation(societyId, reporterId, number, command.kind, clock.instant())
        violation.slotId = command.slotId
        violation.place = place
        violation.note = ParkingRules.optional(command.note, 500, "The note")
        vehicleRepository.findLiveByNumber(societyId, number)?.let {
            violation.vehicleId = it.id
            violation.flatId = it.flatId
        }
        command.photo?.takeIf { it.isNotEmpty() }?.let {
            require(it.size <= ImageFormat.MAX_BYTES) { "The photo can be at most 5 MB" }
            val type = ImageFormat.detect(it) ?: throw IllegalArgumentException("The photo must be a JPEG, PNG or WebP image")
            violation.photoKey = storage.save(it, type)
            violation.photoType = type
        }
        violationRepository.save(violation)
        events.publishEvent(ViolationReported(violation.id!!, societyId, violation.flatId, number, command.kind))
        return violation
    }

    // The matched flat's one explanation, while the report is open. flatIds: the flats the caller acts for.
    @Transactional
    fun reply(violationId: Long, text: String, flatIds: Set<Long>, userId: Long): ParkingViolation {
        val violation = lock(violationId)
        if (violation.flatId == null || violation.flatId !in flatIds) throw AccessDeniedException("Only the vehicle's flat can reply")
        if (violation.status != ViolationStatus.OPEN) throw ConflictException("The committee has already decided")
        if (violation.reply != null) throw ConflictException("The flat has already replied")
        violation.reply = ParkingRules.optional(text, 1000, "The reply") ?: throw IllegalArgumentException("Write the reply")
        violation.repliedBy = userId
        violation.repliedAt = clock.instant()
        return violationRepository.save(violation)
    }

    // A fine needs a registered vehicle's flat; its amount defaults to `violationFineAmount`.
    @Transactional
    fun decide(violationId: Long, outcome: ViolationOutcome, amount: BigDecimal?, note: String?, userId: Long): ParkingViolation {
        val violation = lock(violationId)
        if (violation.status != ViolationStatus.OPEN) throw ConflictException("This report has already been decided")
        violation.decisionNote = ParkingRules.optional(note, 500, "The note")
        violation.decidedBy = userId
        violation.decidedAt = clock.instant()
        when (outcome) {
            ViolationOutcome.DISMISS -> violation.status = ViolationStatus.DISMISSED
            ViolationOutcome.WARN -> {
                if (violation.flatId == null) throw ConflictException("The vehicle isn't registered, so no flat can be warned")
                violation.status = ViolationStatus.WARNED
            }
            ViolationOutcome.FINE -> {
                val flatId = violation.flatId ?: throw ConflictException("The vehicle isn't registered, so no flat can be fined")
                val fine = (amount ?: BigDecimal(settings.integer(violation.societyId, SocietySettingKeys.VIOLATION_FINE_AMOUNT))).setScale(2)
                require(fine.signum() > 0) { "The fine must be more than zero" }
                val day = violation.reportedAt.atZone(zone).format(DateTimeFormatter.ofPattern("d MMM yyyy"))
                val charge = flatCharges.add(
                    NewFlatCharge(
                        flatId = flatId,
                        description = "Parking fine: ${label(violation.kind)} (${violation.vehicleNumber}, $day)",
                        amount = fine,
                        kind = FlatChargeKind.PARKING_FINE,
                        source = SOURCE,
                        sourceId = violation.id,
                    ),
                    userId,
                )
                violation.status = ViolationStatus.FINED
                violation.fineAmount = fine
                violation.flatChargeId = charge.id
            }
        }
        violationRepository.save(violation)
        violation.flatId?.takeIf { violation.status != ViolationStatus.DISMISSED }?.let {
            events.publishEvent(ViolationDecided(violation.id!!, it, violation.vehicleNumber, violation.status, violation.fineAmount))
        }
        return violation
    }

    fun get(violationId: Long): ParkingViolation =
        violationRepository.findById(violationId) ?: throw NoSuchElementException("Report $violationId not found")

    fun list(societyId: Long, status: ViolationStatus?): List<ParkingViolation> =
        violationRepository.findBySociety(societyId).filter { status == null || it.status == status }

    fun ofFlat(flatId: Long): List<ParkingViolation> = violationRepository.findByFlat(flatId)

    // Warnings and fines against each flat over the last 12 months.
    fun offences(flatIds: Collection<Long>): Map<Long, Int> {
        val since = clock.instant().minus(Duration.ofDays(365))
        return flatIds.toSet().associateWith { flatId ->
            violationRepository.findByFlat(flatId).count {
                it.status in setOf(ViolationStatus.WARNED, ViolationStatus.FINED) && it.reportedAt.isAfter(since)
            }
        }
    }

    fun photo(violationId: Long): Photo {
        val key = get(violationId).photoKey ?: throw NoSuchElementException("No photo")
        return storage.load(key) ?: throw NoSuchElementException("The photo is missing")
    }

    private fun lock(id: Long): ParkingViolation = violationRepository.lock(id) ?: throw NoSuchElementException("Report $id not found")

    companion object {
        const val SOURCE = "PARKING"

        fun label(kind: ViolationKind): String = when (kind) {
            ViolationKind.WRONG_SLOT -> "parked in someone else's slot"
            ViolationKind.NO_PARKING_ZONE -> "no-parking zone"
            ViolationKind.DOUBLE_PARKING -> "double parking"
            ViolationKind.UNREGISTERED -> "unregistered vehicle"
            ViolationKind.OTHER -> "wrong parking"
        }
    }
}
