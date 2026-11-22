package org.devvikram.societymanagement.maintenance.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.maintenance.model.BillLineType
import org.devvikram.societymanagement.maintenance.model.FlatCharge
import org.devvikram.societymanagement.maintenance.model.FlatChargeKind
import org.devvikram.societymanagement.maintenance.model.FlatChargeStatus
import org.devvikram.societymanagement.maintenance.repository.FlatChargeRepository
import org.devvikram.societymanagement.maintenance.repository.MaintenanceCycleRepository
import org.devvikram.societymanagement.society.model.Flat
import org.devvikram.societymanagement.society.service.FlatService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.time.temporal.ChronoUnit

// Other modules add their own recurring lines to every bill of a cycle (parking: one per allotted
// slot). Called when the plan is worked out, for the preview and again at issue, so the two match.
// Maintenance never depends on the modules that implement it.
interface BillLineContributor {
    // Lines per flat id; sort orders are reassigned by the bill.
    fun linesFor(societyId: Long, flats: List<Flat>, period: BillingPeriod): Map<Long, List<LineDraft>>
}

// Whole months in a period (a monthly cycle is 1, a quarterly one 3); at least 1.
fun BillingPeriod.months(): Long = ChronoUnit.MONTHS.between(start, end.plusDays(1)).coerceAtLeast(1)

data class NewFlatCharge(
    val flatId: Long,
    val description: String,
    val amount: BigDecimal,
    val kind: FlatChargeKind,
    // The module raising it and its record; one live charge per source record.
    val source: String? = null,
    val sourceId: Long? = null,
)

// One-off charges waiting for a flat's next bill. Other modules (parking fines, visitor overstay) and the
// committee add them; the next issued cycle bills each once; cancelling that cycle frees them again.
@Service
class FlatChargeService(
    private val chargeRepository: FlatChargeRepository,
    private val cycleRepository: MaintenanceCycleRepository,
    private val flatService: FlatService,
) {
    @Transactional
    fun add(charge: NewFlatCharge, userId: Long?): FlatCharge {
        val societyId = flatService.societyIdOf(charge.flatId)
        val description = charge.description.trim()
        require(description.isNotEmpty()) { "Say what the charge is for" }
        require(description.length <= 200) { "The description can be at most 200 characters" }
        require(charge.amount.signum() > 0) { "The amount must be more than zero" }
        require(charge.amount.scale() <= 2) { "Amounts can have at most 2 decimal places" }
        require(charge.amount < MAX) { "The amount is too large" }
        require((charge.source == null) == (charge.sourceId == null)) { "A source needs its id" }
        cycleRepository.lockSociety(societyId)
        if (charge.source != null && chargeRepository.findBySource(charge.source, charge.sourceId!!) != null) {
            throw ConflictException("This has already been charged")
        }
        return chargeRepository.save(
            FlatCharge(societyId, charge.flatId, description, charge.amount.setScale(2), charge.kind, charge.source, charge.sourceId, userId)
        )
    }

    // Only while it waits for a bill; a billed charge is undone by waiving or cancelling the bill.
    @Transactional
    fun cancel(chargeId: Long, reason: String, userId: Long): FlatCharge {
        val clean = reason.trim()
        require(clean.isNotEmpty()) { "Say why the charge is cancelled" }
        require(clean.length <= 500) { "The reason can be at most 500 characters" }
        val existing = get(chargeId)
        cycleRepository.lockSociety(existing.societyId)
        val charge = chargeRepository.lock(chargeId)!!
        if (charge.status != FlatChargeStatus.PENDING) throw ConflictException("Only a charge waiting for a bill can be cancelled")
        charge.status = FlatChargeStatus.CANCELLED
        charge.cancelledAt = Instant.now()
        charge.cancelledBy = userId
        charge.cancelReason = clean
        return chargeRepository.save(charge)
    }

    // Cancels the charge a source record raised, if it hasn't been billed yet (e.g. a fine reconsidered).
    @Transactional
    fun cancelBySource(source: String, sourceId: Long, reason: String, userId: Long): Boolean {
        val charge = chargeRepository.findBySource(source, sourceId) ?: return false
        if (charge.status != FlatChargeStatus.PENDING) return false
        cancel(charge.id!!, reason, userId)
        return true
    }

    fun get(chargeId: Long): FlatCharge = chargeRepository.findById(chargeId) ?: throw NoSuchElementException("Charge $chargeId not found")

    fun ofSociety(societyId: Long, status: FlatChargeStatus?): List<FlatCharge> =
        chargeRepository.findBySociety(societyId).filter { status == null || it.status == status }

    fun ofFlat(flatId: Long): List<FlatCharge> = chargeRepository.findByFlat(flatId)

    fun bySource(source: String, sourceId: Long): FlatCharge? = chargeRepository.findBySource(source, sourceId)

    // ---- For billing (inside the issuing transaction, under the society lock) ----

    // A CHARGE line per waiting charge, by flat.
    fun pendingLines(societyId: Long): Map<Long, List<LineDraft>> =
        chargeRepository.findPending(societyId).groupBy { it.flatId }.mapValues { (_, charges) ->
            charges.map {
                LineDraft(
                    headName = it.description,
                    calcType = BillLineType.CHARGE,
                    rate = it.amount,
                    quantity = BigDecimal.ONE.setScale(2),
                    amount = it.amount,
                    sortOrder = 0,
                    flatChargeId = it.id,
                    chargeKind = it.kind,
                )
            }
        }

    // The charges on these issued bills are now billed.
    fun markBilled(chargeBills: Map<Long, Long>) {
        chargeBills.forEach { (chargeId, billId) ->
            val charge = chargeRepository.lock(chargeId) ?: return@forEach
            if (charge.status != FlatChargeStatus.PENDING) throw ConflictException("Charge $chargeId changed while the bills were issued")
            charge.status = FlatChargeStatus.BILLED
            charge.billId = billId
            chargeRepository.save(charge)
        }
    }

    // A cancelled cycle's bills give their charges back to the next bill.
    fun releaseForBills(billIds: Collection<Long>) {
        chargeRepository.findByBills(billIds).filter { it.status == FlatChargeStatus.BILLED }.forEach {
            it.status = FlatChargeStatus.PENDING
            it.billId = null
            chargeRepository.save(it)
        }
    }

    private companion object {
        val MAX: BigDecimal = BigDecimal(BigInteger.TEN.pow(10))
    }
}
