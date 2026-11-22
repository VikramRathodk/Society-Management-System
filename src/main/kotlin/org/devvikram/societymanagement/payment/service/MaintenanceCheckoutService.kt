package org.devvikram.societymanagement.payment.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.razorpay.HttpRazorpayClient
import org.devvikram.societymanagement.common.razorpay.RazorpayClient
import org.devvikram.societymanagement.common.razorpay.RazorpaySettings
import org.devvikram.societymanagement.common.razorpay.RazorpayWebhookHandler
import org.devvikram.societymanagement.maintenance.model.PaymentMethod
import org.devvikram.societymanagement.maintenance.service.PaymentService
import org.devvikram.societymanagement.maintenance.service.RecordPaymentCommand
import org.devvikram.societymanagement.payment.model.FeeMode
import org.devvikram.societymanagement.payment.model.MaintenanceOnlineOrder
import org.devvikram.societymanagement.payment.model.OnlineOrderStatus
import org.devvikram.societymanagement.payment.model.PaymentTransfer
import org.devvikram.societymanagement.payment.repository.OnlineOrderRepository
import org.devvikram.societymanagement.payment.repository.TransferRepository
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.subscription.service.SubscriptionService
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant

// What a resident would pay: the dues part (on the bills) and the convenience fee on top.
data class OnlineQuote(
    val owed: BigDecimal,
    val minimum: BigDecimal,
    val amount: BigDecimal,
    val convenienceFee: BigDecimal,
    val total: BigDecimal,
    val feeMode: FeeMode,
    val billId: Long?,
)

// What the web needs to open Razorpay Checkout.
data class MaintenanceCheckout(
    val keyId: String,
    val orderId: String,
    // Paise.
    val amount: Long,
    val currency: String,
    val merchantName: String,
    val description: String,
    val quote: OnlineQuote,
)

// A verified payment: recorded now or before (the other path got there first), or not recorded and why.
data class OnlineCapture(val maintenancePaymentId: Long?, val receiptNumber: String?, val alreadyRecorded: Boolean, val problem: String?)

// The payer is told their receipt; the job is woken to move the society's share.
data class OnlineMaintenancePaid(
    val orderId: Long,
    val societyId: Long,
    val flatId: Long,
    val payerId: Long,
    val receiptNumber: String,
    val amount: BigDecimal,
    val transferId: Long,
)

// Residents paying their dues online. A quote says what they'd pay (any amount up to the dues, at least the
// society's minimum, plus the convenience fee when the society charges one); an order is made with Razorpay
// for that; the payment is recorded on the bills once verified — by the checkout signature when the browser
// comes back, or by the signed payment.captured webhook (so a closed tab is still recorded) — and only once.
// Recording also queues the transfer of the society's share (TransferService).
@Service
class MaintenanceCheckoutService(
    private val settings: RazorpaySettings,
    private val client: RazorpayClient,
    private val orders: OnlineOrderRepository,
    private val transfers: TransferRepository,
    private val accounts: PaymentAccountService,
    private val paymentService: PaymentService,
    private val societySettings: SocietySettingsService,
    private val subscriptionService: SubscriptionService,
    private val flatService: FlatService,
    private val events: ApplicationEventPublisher,
) : RazorpayWebhookHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    fun options(societyId: Long, flatId: Long): OnlineQuote? =
        if (!accounts.accepting(societyId)) null else owedOf(flatId).takeIf { it.signum() > 0 }?.let { quote(societyId, flatId, null, null) }

    // Throws IllegalArgumentException (400) for an amount or bill that doesn't fit.
    fun quote(societyId: Long, flatId: Long, amount: BigDecimal?, billId: Long?): OnlineQuote {
        val open = paymentService.openBillsOf(flatId)
        val owed = open.fold(BigDecimal.ZERO) { sum, it -> sum + it.outstanding }.setScale(2)
        require(owed.signum() > 0) { "This flat has nothing outstanding" }
        if (billId != null) require(open.any { it.id == billId }) { "Bill $billId is not an open bill of this flat" }
        val minimum = BigDecimal(societySettings.integer(societyId, SocietySettingKeys.ONLINE_PAYMENT_MINIMUM)).min(owed).setScale(2)
        val pay = (amount ?: owed).setScale(2, RoundingMode.HALF_UP)
        require(pay <= owed) { "₹${pay.toPlainString()} is more than the flat owes (₹${owed.toPlainString()})" }
        require(pay >= minimum) { "The smallest online payment is ₹${minimum.toPlainString()}" }
        val mode = FeeMode.valueOf(societySettings.text(societyId, SocietySettingKeys.ONLINE_PAYMENT_FEE_MODE))
        val fee = when (mode) {
            FeeMode.SOCIETY_ABSORBS -> BigDecimal.ZERO
            FeeMode.CONVENIENCE_PERCENT -> pay.multiply(BigDecimal(societySettings.text(societyId, SocietySettingKeys.ONLINE_PAYMENT_CONVENIENCE_PERCENT)))
                .divide(HUNDRED, 2, RoundingMode.HALF_UP)
            FeeMode.CONVENIENCE_FIXED -> BigDecimal(societySettings.integer(societyId, SocietySettingKeys.ONLINE_PAYMENT_CONVENIENCE_FIXED))
        }.setScale(2)
        return OnlineQuote(owed, minimum, pay, fee, pay + fee, mode, billId)
    }

    @Transactional
    fun order(societyId: Long, flatId: Long, amount: BigDecimal?, billId: Long?, userId: Long): MaintenanceCheckout {
        val account = accounts.find(societyId)
        if (!accounts.accepting(societyId) || account == null) throw ConflictException("This society doesn't take online payments yet. Pay offline and tell the society.")
        val quote = quote(societyId, flatId, amount, billId)
        val since = Instant.now().minus(REUSE_FOR)
        val order = orders.findReusable(flatId, userId, quote.amount, quote.convenienceFee, billId, since)
            ?: run {
                val total = paise(quote.total)
                val label = flatService.labelOf(flatId)
                val orderId = client.createOrder(
                    total, "MNT-$flatId-${System.currentTimeMillis()}",
                    mapOf("kind" to "MAINTENANCE", "societyId" to societyId.toString(), "flatId" to flatId.toString(), "flat" to label),
                )
                orders.save(
                    MaintenanceOnlineOrder(
                        societyId = societyId, flatId = flatId, billId = billId,
                        duesAmount = quote.amount, convenienceFee = quote.convenienceFee, amount = total,
                        feeMode = quote.feeMode, commissionPercent = commissionPercent(societyId),
                        orderId = orderId, createdBy = userId,
                    )
                )
            }
        return MaintenanceCheckout(
            keyId = settings.keyId, orderId = order.orderId, amount = order.amount, currency = "INR",
            merchantName = account.legalName, description = "Maintenance, flat ${flatService.labelOf(flatId)}", quote = quote,
        )
    }

    // The browser is back from Checkout with Razorpay's signature over "orderId|paymentId".
    @Transactional
    fun verify(flatId: Long, orderId: String, paymentId: String, signature: String): OnlineCapture {
        val order = orders.lockByOrderId(orderId) ?: throw NoSuchElementException("Order $orderId not found")
        require(order.flatId == flatId) { "Order $orderId is for another flat" }
        require(settings.checkoutSignatureValid(orderId, paymentId, signature)) { "The payment couldn't be verified" }
        return capture(order, paymentId, order.amount, null, null)
    }

    // payment.captured / payment.failed for a maintenance order; null for anything else.
    override fun handle(type: String, event: JsonNode): String? {
        if (type != "payment.captured" && type != "payment.failed") return null
        val entity = event.path("payload").path("payment").path("entity")
        val payment = HttpRazorpayClient.payment(entity)
        val order = payment.orderId?.let(orders::lockByOrderId) ?: return null
        return if (type == "payment.captured") {
            val result = capture(order, payment.id, payment.amount, payment.fee, payment.tax)
            when {
                result.problem != null -> result.problem
                result.alreadyRecorded -> "already recorded"
                else -> "recorded ${result.receiptNumber}"
            }
        } else {
            if (order.status == OnlineOrderStatus.CREATED) {
                order.status = OnlineOrderStatus.FAILED
                order.paymentId = payment.id
                order.error = entity.path("error_description").asString("").take(500).ifEmpty { null }
                order.updatedAt = Instant.now()
                orders.save(order)
            }
            "order failed"
        }
    }

    // Records a verified payment once (the order is locked by the caller): the dues part on the flat's
    // bills as an ONLINE payment by whoever made the order, what the bills no longer need (paid another way
    // meanwhile) kept as credit; then the transfer is queued.
    private fun capture(order: MaintenanceOnlineOrder, paymentId: String, amountPaise: Long, fee: Long?, tax: Long?): OnlineCapture {
        require(paymentId.isNotBlank()) { "The payment id is missing" }
        paymentService.findByGatewayPaymentId(paymentId)?.let {
            if (fee != null && order.gatewayFee == null) {
                order.gatewayFee = fee
                order.gatewayTax = tax ?: 0
                orders.save(order)
            }
            return OnlineCapture(it.id, it.receiptNumber, true, null)
        }
        if (order.status == OnlineOrderStatus.PAID) {
            return problem(order, paymentId, "Order ${order.orderId} was already paid by ${order.paymentId}; refund $paymentId in Razorpay")
        }
        if (amountPaise != order.amount) {
            return problem(order, paymentId, "Amount ₹${rupees(amountPaise).toPlainString()} doesn't match order ${order.orderId} (₹${rupees(order.amount).toPlainString()}); refund it in Razorpay")
        }
        val stillOpen = order.billId?.takeIf { id -> paymentService.openBillsOf(order.flatId).any { it.id == id } }
        val today = subscriptionService.today()
        val maintenancePaymentId = paymentService.record(
            order.societyId,
            RecordPaymentCommand(
                flatId = order.flatId,
                amount = order.duesAmount,
                paidOn = today,
                method = PaymentMethod.ONLINE,
                reference = paymentId,
                note = "Paid online",
                billId = stillOpen,
                gatewayPaymentId = paymentId,
                keepExcessAsCredit = true,
            ),
            order.createdBy,
            today,
        )
        order.status = OnlineOrderStatus.PAID
        order.paymentId = paymentId
        order.maintenancePaymentId = maintenancePaymentId
        order.gatewayFee = fee
        order.gatewayTax = tax
        order.error = null
        order.updatedAt = Instant.now()
        orders.save(order)
        val transfer = transfers.save(PaymentTransfer(onlineOrderId = order.id!!, societyId = order.societyId, gatewayPaymentId = paymentId))
        val receipt = paymentService.get(maintenancePaymentId).receiptNumber
        events.publishEvent(
            OnlineMaintenancePaid(order.id!!, order.societyId, order.flatId, order.createdBy, receipt, order.duesAmount, transfer.id!!)
        )
        return OnlineCapture(maintenancePaymentId, receipt, false, null)
    }

    private fun problem(order: MaintenanceOnlineOrder, paymentId: String, message: String): OnlineCapture {
        log.warn("Online maintenance payment {} not recorded: {}", paymentId, message)
        // The money for a PROBLEM order is refunded against this payment; a paid order keeps its own.
        if (order.status != OnlineOrderStatus.PAID) {
            order.status = OnlineOrderStatus.PROBLEM
            order.paymentId = paymentId
        }
        order.error = message.take(500)
        order.updatedAt = Instant.now()
        orders.save(order)
        return OnlineCapture(null, null, false, message)
    }

    private fun owedOf(flatId: Long): BigDecimal =
        paymentService.openBillsOf(flatId).fold(BigDecimal.ZERO) { sum, it -> sum + it.outstanding }

    private fun commissionPercent(societyId: Long): BigDecimal =
        subscriptionService.view(societyId)?.plan?.onlinePaymentCommissionPercent ?: BigDecimal.ZERO.setScale(2)

    companion object {
        private val HUNDRED = BigDecimal(100)
        private val REUSE_FOR: Duration = Duration.ofMinutes(30)

        fun paise(rupees: BigDecimal): Long = rupees.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
        fun rupees(paise: Long): BigDecimal = BigDecimal.valueOf(paise, 2)
    }
}
