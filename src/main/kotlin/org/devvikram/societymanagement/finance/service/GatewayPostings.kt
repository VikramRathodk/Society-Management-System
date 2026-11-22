package org.devvikram.societymanagement.finance.service

import org.devvikram.societymanagement.finance.model.LineEntry
import org.devvikram.societymanagement.finance.model.SystemAccounts
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate

// Online payments in the books, beyond the receipt itself (which maintenance posts into Online
// collections): what of a payment never reaches the society (the gateway's fee and GST when the society
// absorbs it, and the platform's commission) is a bank charge out of Online collections. Called by the
// payment module; posted once per payment, and not at all before the books start.
@Component
class GatewayPostings(
    private val poster: SystemPoster,
    private val chartService: ChartService,
) {
    @Transactional
    fun charges(societyId: Long, maintenancePaymentId: Long, amount: BigDecimal, day: LocalDate, narration: String) {
        if (amount.signum() <= 0 || poster.booksOf(societyId) == null) return
        val charges = chartService.systemAccount(societyId, SystemAccounts.BANK_CHARGES).id!!
        val online = chartService.systemAccount(societyId, SystemAccounts.ONLINE_COLLECTIONS).id!!
        poster.post(
            societyId,
            PostingSource(PostingSource.PAYMENT, maintenancePaymentId, "GATEWAY_CHARGES"),
            day,
            listOf(LineEntry.debit(charges, amount), LineEntry.credit(online, amount)),
            narration,
        )
    }

    // A payment refunded in full: the resident got everything back, so the society bore nothing after all.
    // Undoes what `charges` booked for it (if anything).
    @Transactional
    fun reverseCharges(societyId: Long, maintenancePaymentId: Long, day: LocalDate, narration: String) {
        if (poster.booksOf(societyId) == null) return
        val booked = poster.existing(societyId, PostingSource(PostingSource.PAYMENT, maintenancePaymentId, "GATEWAY_CHARGES")) ?: return
        val charges = chartService.systemAccount(societyId, SystemAccounts.BANK_CHARGES).id!!
        val online = chartService.systemAccount(societyId, SystemAccounts.ONLINE_COLLECTIONS).id!!
        val amount = booked.lines.filter { it.accountId == charges }.fold(BigDecimal.ZERO) { sum, it -> sum + it.debit - it.credit }
        if (amount.signum() <= 0) return
        poster.post(
            societyId,
            PostingSource(PostingSource.PAYMENT, maintenancePaymentId, "GATEWAY_CHARGES_REVERSED"),
            day,
            listOf(LineEntry.debit(online, amount), LineEntry.credit(charges, amount)),
            narration,
        )
    }
}
