package org.devvikram.societymanagement.parking.service

import org.devvikram.societymanagement.maintenance.model.BillLineType
import org.devvikram.societymanagement.maintenance.service.BillLineContributor
import org.devvikram.societymanagement.maintenance.service.BillingPeriod
import org.devvikram.societymanagement.maintenance.service.LineDraft
import org.devvikram.societymanagement.maintenance.service.months
import org.devvikram.societymanagement.parking.model.ParkingSlot
import org.devvikram.societymanagement.parking.model.SlotPurpose
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.repository.ParkingAllotmentRepository
import org.devvikram.societymanagement.parking.repository.ParkingSlotRepository
import org.devvikram.societymanagement.society.model.Flat
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

// A "Parking" line on each maintenance bill for every slot the flat holds on the day the bills are
// issued: the slot's own monthly charge, or the society's default for its kind, times the cycle's
// months (no part months). The cheapest `freeSlotsPerFlat` slots of each flat, and slots that cost
// nothing, add no line.
@Component
class ParkingBillLines(
    private val slotRepository: ParkingSlotRepository,
    private val allotmentRepository: ParkingAllotmentRepository,
    private val settings: SocietySettingsService,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) : BillLineContributor {

    override fun linesFor(societyId: Long, flats: List<Flat>, period: BillingPeriod): Map<Long, List<LineDraft>> {
        val today = LocalDate.now(clock.withZone(zone))
        val slots = slotRepository.findBySociety(societyId).filter { it.purpose == SlotPurpose.RESIDENT }.associateBy { it.id!! }
        if (slots.isEmpty()) return emptyMap()
        val flatIds = flats.mapNotNull { it.id }.toSet()
        val held = allotmentRepository.findBySlots(slots.keys)
            .filter { !it.fromDate.isAfter(today) && (it.toDate == null || !it.toDate!!.isBefore(today)) }
            .filter { it.flatId in flatIds }
        if (held.isEmpty()) return emptyMap()
        val free = settings.integer(societyId, SocietySettingKeys.FREE_SLOTS_PER_FLAT).toInt()
        val months = period.months()
        return held.groupBy { it.flatId }.mapValues { (_, allotments) ->
            allotments.map { slots.getValue(it.slotId) }
                .map { it to monthly(societyId, it) }
                .sortedWith(compareBy<Pair<ParkingSlot, BigDecimal>>({ it.second }, { it.first.slotNumber }))
                .drop(free)
                .filter { (_, rate) -> rate.signum() > 0 }
                .map { (slot, rate) ->
                    LineDraft(
                        headName = "Parking · slot ${slot.slotNumber}",
                        calcType = BillLineType.PARKING,
                        rate = rate,
                        quantity = BigDecimal(months).setScale(2),
                        amount = (rate * BigDecimal(months)).setScale(2, RoundingMode.HALF_UP),
                        sortOrder = 0,
                        note = describe(slot, months),
                    )
                }
        }.filterValues { it.isNotEmpty() }
    }

    // The slot's own charge, or the society's default for its kind.
    fun monthly(societyId: Long, slot: ParkingSlot): BigDecimal {
        slot.monthlyCharge?.let { return it.setScale(2) }
        val key = when (slot.vehicleType) {
            VehicleType.CAR -> if (slot.covered) SocietySettingKeys.PARKING_CHARGE_CAR_COVERED else SocietySettingKeys.PARKING_CHARGE_CAR_OPEN
            VehicleType.BIKE -> SocietySettingKeys.PARKING_CHARGE_BIKE
            VehicleType.OTHER -> SocietySettingKeys.PARKING_CHARGE_OTHER
        }
        return BigDecimal(settings.integer(societyId, key)).setScale(2)
    }

    private fun describe(slot: ParkingSlot, months: Long): String {
        val kind = when (slot.vehicleType) {
            VehicleType.CAR -> if (slot.covered) "Covered car slot" else "Open car slot"
            VehicleType.BIKE -> "Two-wheeler slot"
            VehicleType.OTHER -> "Vehicle slot"
        }
        return "$kind · $months month${if (months == 1L) "" else "s"}"
    }
}
