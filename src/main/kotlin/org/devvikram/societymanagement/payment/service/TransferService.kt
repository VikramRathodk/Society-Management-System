package org.devvikram.societymanagement.payment.service

import org.devvikram.societymanagement.common.razorpay.RazorpayClient
import org.devvikram.societymanagement.common.razorpay.RazorpayWebhookHandler
import org.devvikram.societymanagement.finance.service.GatewayPostings
import org.devvikram.societymanagement.maintenance.service.PaymentService
import org.devvikram.societymanagement.payment.model.FeeMode
import org.devvikram.societymanagement.payment.model.PaymentTransfer
import org.devvikram.societymanagement.payment.model.TransferStatus
import org.devvikram.societymanagement.payment.repository.OnlineOrderRepository
import org.devvikram.societymanagement.payment.repository.TransferRepository
import org.devvikram.societymanagement.payment.service.MaintenanceCheckoutService.Companion.rupees
import org.devvikram.societymanagement.subscription.service.SubscriptionService
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Lazy
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionalEventListener
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant

// A payment the transfer worked out: what the society gets, the platform's commission, and what the
// society bears of the payment (Razorpay's fee, GST included, when it absorbs it, plus the commission). Paise.
data class TransferSplit(val amount: Long, val commission: Long, val charges: Long)

// Moving the society's share of each recorded online payment to its linked account. Made after the payment
// is recorded and committed (at once after commit, then by the job with a back-off), so a Razorpay outage
// never undoes a recorded payment. The charges are booked in their own step once the transfer exists.
@Service
class TransferService(
    private val transfers: TransferRepository,
    private val orders: OnlineOrderRepository,
    private val accounts: PaymentAccountService,
    private val client: RazorpayClient,
    private val paymentService: PaymentService,
    private val gatewayPostings: GatewayPostings,
    private val subscriptionService: SubscriptionService,
) : RazorpayWebhookHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    // One attempt at a PENDING transfer (in the caller's transaction, or its own). Answers its status afterwards.
    @Transactional
    fun attempt(transferId: Long): TransferStatus {
        val transfer = transfers.findById(transferId) ?: throw NoSuchElementException("Transfer $transferId not found")
        if (transfer.status != TransferStatus.PENDING) return transfer.status
        val order = orders.findById(transfer.onlineOrderId) ?: throw NoSuchElementException("Order ${transfer.onlineOrderId} not found")
        try {
            val accountId = accounts.activeAccountId(transfer.societyId)
                ?: throw IllegalStateException("The society's linked account isn't active")
            if (order.feeMode == FeeMode.SOCIETY_ABSORBS && order.gatewayFee == null) {
                val payment = client.fetchPayment(transfer.gatewayPaymentId)
                order.gatewayFee = payment.fee ?: throw IllegalStateException("Razorpay hasn't charged its fee yet")
                order.gatewayTax = payment.tax ?: 0
                order.updatedAt = Instant.now()
                orders.save(order)
            }
            val split = split(paise(order.duesAmount), order.commissionPercent, order.feeMode, order.gatewayFee ?: 0)
            if (split.amount <= 0) {
                return giveUp(transfer, "Nothing is left for the society after the fee and commission")
            }
            val receipt = order.maintenancePaymentId?.let { paymentService.get(it).receiptNumber }
            transfer.razorpayTransferId = client.createTransfer(
                transfer.gatewayPaymentId, accountId, split.amount,
                listOfNotNull("societyId" to transfer.societyId.toString(), receipt?.let { "receipt" to it }).toMap(),
            )
            transfer.amount = split.amount
            transfer.commission = split.commission
            transfer.charges = split.charges
            transfer.status = TransferStatus.CREATED
            transfer.error = null
        } catch (e: RuntimeException) {
            transfer.attempts += 1
            transfer.error = (e.message ?: e.javaClass.simpleName).take(500)
            if (transfer.attempts >= BACKOFF.size) {
                log.warn("Transfer {} for payment {} given up after {} attempts: {}", transfer.id, transfer.gatewayPaymentId, transfer.attempts, transfer.error)
                transfer.status = TransferStatus.FAILED
            } else {
                log.info("Transfer {} for payment {} failed (attempt {}): {}", transfer.id, transfer.gatewayPaymentId, transfer.attempts, transfer.error)
                transfer.nextAttemptAt = Instant.now().plus(BACKOFF[transfer.attempts - 1])
            }
        }
        transfer.updatedAt = Instant.now()
        return transfers.save(transfer).status
    }

    // Books what the society bore of the payment (Bank charges out of Online collections), once. Called on
    // its own (by the job), never in the transaction that made the transfer.
    @Transactional
    fun postCharges(transferId: Long) {
        val transfer = transfers.findById(transferId) ?: return
        if (transfer.chargesPosted || transfer.status !in setOf(TransferStatus.CREATED, TransferStatus.PROCESSED)) return
        val order = orders.findById(transfer.onlineOrderId) ?: return
        val paymentId = order.maintenancePaymentId ?: return
        val receipt = paymentService.get(paymentId).receiptNumber
        gatewayPostings.charges(
            transfer.societyId, paymentId, rupees(transfer.charges ?: 0), subscriptionService.today(),
            "Gateway fee and commission on online receipt $receipt",
        )
        transfer.chargesPosted = true
        transfer.updatedAt = Instant.now()
        transfers.save(transfer)
    }

    // The platform tries a given-up transfer again (OP3 lists them).
    @Transactional
    fun retry(transferId: Long): PaymentTransfer {
        val transfer = transfers.findById(transferId) ?: throw NoSuchElementException("Transfer $transferId not found")
        require(transfer.status == TransferStatus.FAILED) { "Only a failed transfer can be retried" }
        transfer.status = TransferStatus.PENDING
        transfer.attempts = 0
        transfer.nextAttemptAt = Instant.now()
        transfer.razorpayTransferId = null
        transfer.updatedAt = Instant.now()
        return transfers.save(transfer)
    }

    fun due(limit: Int): List<Long> = transfers.findDue(Instant.now(), limit).map { it.id!! }

    fun chargesToPost(limit: Int): List<Long> = transfers.findChargesToPost(limit).map { it.id!! }

    // transfer.processed / transfer.failed for one of our transfers; null otherwise.
    @Transactional
    override fun handle(type: String, event: JsonNode): String? {
        if (type != "transfer.processed" && type != "transfer.failed") return null
        val entity = event.path("payload").path("transfer").path("entity")
        val transfer = entity.path("id").asString("").ifEmpty { null }?.let(transfers::findByRazorpayTransferId) ?: return null
        if (type == "transfer.processed") {
            transfer.status = TransferStatus.PROCESSED
            transfer.error = null
        } else {
            transfer.status = TransferStatus.FAILED
            transfer.error = entity.path("error").path("description").asString("").ifEmpty { "Razorpay failed the transfer" }.take(500)
            log.warn("Razorpay failed transfer {} (payment {}): {}", transfer.razorpayTransferId, transfer.gatewayPaymentId, transfer.error)
        }
        transfer.updatedAt = Instant.now()
        transfers.save(transfer)
        return "transfer ${transfer.id}: ${transfer.status}"
    }

    companion object {
        // Waits after the 1st, 2nd … failed attempt; after the last, the transfer is FAILED for the platform.
        val BACKOFF: List<Duration> = listOf(1, 5, 15, 60, 240, 720, 1440).map { Duration.ofMinutes(it.toLong()) }

        private fun paise(rupees: BigDecimal): Long = MaintenanceCheckoutService.paise(rupees)

        // The society's share of a payment's dues part. Absorbing the fee: dues − fee − commission (Razorpay's
        // fee includes its GST; `tax` is that GST, kept for the record); with a convenience fee (paid on top by
        // the resident) only the commission comes off.
        fun split(duesPaise: Long, commissionPercent: BigDecimal, mode: FeeMode, fee: Long): TransferSplit {
            val commission = BigDecimal(duesPaise).multiply(commissionPercent).divide(BigDecimal(100), 0, RoundingMode.HALF_UP).toLong()
            val charges = commission + if (mode == FeeMode.SOCIETY_ABSORBS) fee else 0
            return TransferSplit(duesPaise - charges, commission, charges)
        }
    }

    private fun giveUp(transfer: PaymentTransfer, reason: String): TransferStatus {
        log.warn("Transfer {} for payment {}: {}", transfer.id, transfer.gatewayPaymentId, reason)
        transfer.status = TransferStatus.FAILED
        transfer.error = reason
        transfer.updatedAt = Instant.now()
        return transfers.save(transfer).status
    }
}

// Wakes the transfer at once after the payment commits (in a new transaction), then every minute retries
// what is due and books the charges of transfers made, one transaction per call. Best-effort: a failure is
// logged and left for the next run.
@Component
class TransferJob(@Lazy private val transfers: TransferService) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun onPaid(event: OnlineMaintenancePaid) {
        try {
            transfers.attempt(event.transferId)
        } catch (e: Exception) {
            log.warn("Transfer {} couldn't be attempted", event.transferId, e)
        }
    }

    @Scheduled(fixedDelayString = "\${app.payments.transfer-interval:PT1M}", initialDelayString = "PT2M")
    fun runDue() = run(transfers.due(50))

    fun run(ids: List<Long>) {
        for (id in ids) {
            try {
                if (transfers.attempt(id) == TransferStatus.CREATED) transfers.postCharges(id)
            } catch (e: Exception) {
                log.warn("Transfer {} couldn't be attempted", id, e)
            }
        }
        for (id in transfers.chargesToPost(50)) {
            try {
                transfers.postCharges(id)
            } catch (e: Exception) {
                log.warn("Charges of transfer {} couldn't be booked", id, e)
            }
        }
    }
}
