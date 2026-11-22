package org.devvikram.societymanagement.parking.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.maintenance.model.FlatChargeKind
import org.devvikram.societymanagement.maintenance.service.FlatChargeService
import org.devvikram.societymanagement.maintenance.service.NewFlatCharge
import org.devvikram.societymanagement.parking.model.ParkingSlot
import org.devvikram.societymanagement.parking.model.SlotPurpose
import org.devvikram.societymanagement.parking.model.VisitorParking
import org.devvikram.societymanagement.parking.repository.ParkingSlotRepository
import org.devvikram.societymanagement.parking.repository.VisitorParkingRepository
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.visitor.model.VisitorStatus
import org.devvikram.societymanagement.visitor.service.VisitorExited
import org.devvikram.societymanagement.visitor.service.VisitorService
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant

// A visitor slot and who is in it, if anyone; overstaying = past the society's limit.
data class VisitorSlotView(val slot: ParkingSlot, val parking: VisitorParking?, val visitorName: String?, val overstaying: Boolean)

// Visitor parking at the gate: the guard lends a free VISITOR slot to a visitor; the visitor's exit (or
// the guard) frees it. Past `visitorParkingHours` the guards and the host flat are told once; with
// `visitorOverstayHourlyCharge` set, every started hour past the limit goes on the host flat's next bill.
@Service
class VisitorParkingService(
    private val slotRepository: ParkingSlotRepository,
    private val parkingRepository: VisitorParkingRepository,
    private val visitorService: VisitorService,
    private val flatCharges: FlatChargeService,
    private val settings: SocietySettingsService,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    // Only while the visitor is at the gate or inside, in a free, active visitor slot of their society.
    @Transactional
    fun assign(visitorId: Long, slotId: Long, vehicleNumber: String?, userId: Long): VisitorParking {
        val visitor = visitorService.getById(visitorId)
        if (visitor.status !in setOf(VisitorStatus.PENDING, VisitorStatus.APPROVED, VisitorStatus.ENTERED)) {
            throw ConflictException("The visitor is ${visitor.status.name.lowercase()}; only someone at the gate or inside can be parked")
        }
        val slot = slotRepository.lock(slotId) ?: throw NoSuchElementException("Parking slot $slotId not found")
        if (slot.societyId != visitor.society.id) throw NoSuchElementException("Parking slot $slotId not found")
        if (slot.purpose != SlotPurpose.VISITOR) throw ConflictException("Slot ${slot.slotNumber} isn't a visitor slot")
        if (!slot.active) throw ConflictException("Slot ${slot.slotNumber} is out of use")
        parkingRepository.findOpenBySlot(slotId)?.let { throw ConflictException("Slot ${slot.slotNumber} is taken") }
        parkingRepository.findOpenByVisitor(visitorId)?.let { throw ConflictException("${visitor.visitorName} is already parked") }
        val number = (vehicleNumber?.let(VehicleNumbers::searchText)?.ifEmpty { null } ?: visitor.vehicleNumber)
            ?.also { require(it.length in 4..15) { "The vehicle number must have 4 to 15 letters or digits" } }
        return parkingRepository.save(
            VisitorParking(slot.societyId, slotId, visitorId, visitor.flat.id!!, number, userId, clock.instant())
        )
    }

    // The guard frees it (the visitor drove off before being marked out, say).
    @Transactional
    fun free(parkingId: Long, userId: Long): VisitorParking {
        val parking = parkingRepository.lock(parkingId) ?: throw NoSuchElementException("Visitor parking $parkingId not found")
        if (!parking.open) throw ConflictException("The slot was already freed")
        return close(parking, userId)
    }

    // The visitor left: their slot is free again, in the same transaction as the exit.
    @EventListener
    fun onVisitorExited(event: VisitorExited) {
        val open = parkingRepository.findOpenByVisitor(event.visitorId) ?: return
        close(parkingRepository.lock(open.id!!)!!, null)
    }

    // Every active visitor slot of the society, by number, with whoever is in it.
    fun visitorSlots(societyId: Long): List<VisitorSlotView> {
        val now = clock.instant()
        val limit = limitHours(societyId)
        val open = parkingRepository.findOpenBySociety(societyId).associateBy { it.slotId }
        return slotRepository.findBySociety(societyId)
            .filter { it.purpose == SlotPurpose.VISITOR && it.active }
            .map { slot ->
                val parking = open[slot.id]
                VisitorSlotView(
                    slot,
                    parking,
                    parking?.let { visitorService.getById(it.visitorEntryId).visitorName },
                    parking != null && overstaying(parking, limit, now),
                )
            }
    }

    // Flags each open parking past its society's limit once and tells the guards and the host flat.
    @Transactional
    fun notifyOverstays(now: Instant): Int {
        var flagged = 0
        for ((societyId, open) in parkingRepository.findAllOpenUnflagged().groupBy { it.societyId }) {
            val limit = limitHours(societyId)
            if (limit == 0L) continue
            for (parking in open.filter { overstaying(it, limit, now) }) {
                parking.overstayNotifiedAt = now
                parkingRepository.save(parking)
                val slot = slotRepository.findById(parking.slotId)!!
                val visitor = visitorService.getById(parking.visitorEntryId)
                events.publishEvent(
                    VisitorOverstayed(parking.id!!, societyId, parking.flatId, slot.slotNumber, visitor.visitorName, parking.vehicleNumber, limit)
                )
                flagged++
            }
        }
        return flagged
    }

    fun get(parkingId: Long): VisitorParking =
        parkingRepository.findById(parkingId) ?: throw NoSuchElementException("Visitor parking $parkingId not found")

    fun openForVisitor(visitorId: Long): VisitorParking? = parkingRepository.findOpenByVisitor(visitorId)

    fun societyOfVisitor(visitorId: Long): Long = visitorService.getById(visitorId).society.id!!

    private fun close(parking: VisitorParking, userId: Long?): VisitorParking {
        val now = clock.instant()
        parking.toAt = now
        parking.freedBy = userId
        parkingRepository.save(parking)
        overstayCharge(parking, now)?.let { (amount, hours) ->
            val slot = slotRepository.findById(parking.slotId)!!
            val charge = flatCharges.add(
                NewFlatCharge(
                    flatId = parking.flatId,
                    description = "Visitor parking overstay: slot ${slot.slotNumber}, $hours h past the limit",
                    amount = amount,
                    kind = FlatChargeKind.VISITOR_OVERSTAY,
                    source = SOURCE,
                    sourceId = parking.id,
                ),
                userId,
            )
            parking.flatChargeId = charge.id
            parkingRepository.save(parking)
        }
        return parking
    }

    // Started hours past the limit times the hourly charge; null when nothing is owed.
    private fun overstayCharge(parking: VisitorParking, until: Instant): Pair<BigDecimal, Long>? {
        val limit = limitHours(parking.societyId)
        val hourly = settings.integer(parking.societyId, SocietySettingKeys.VISITOR_OVERSTAY_HOURLY_CHARGE)
        if (limit == 0L || hourly == 0L) return null
        val over = Duration.between(parking.fromAt.plus(Duration.ofHours(limit)), until)
        if (over <= Duration.ZERO) return null
        // Every started hour: 61 minutes past the limit is 2 hours.
        val hours = (over.seconds + 3599) / 3600
        return BigDecimal(hourly * hours).setScale(2) to hours
    }

    private fun overstaying(parking: VisitorParking, limit: Long, now: Instant) =
        limit > 0 && parking.fromAt.plus(Duration.ofHours(limit)).isBefore(now)

    private fun limitHours(societyId: Long) = settings.integer(societyId, SocietySettingKeys.VISITOR_PARKING_HOURS)

    companion object {
        const val SOURCE = "PARKING_VISITOR"
    }
}
