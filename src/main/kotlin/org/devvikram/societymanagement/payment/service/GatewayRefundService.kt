package org.devvikram.societymanagement.payment.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.razorpay.RazorpayApiException
import org.devvikram.societymanagement.common.razorpay.RazorpayClient
import org.devvikram.societymanagement.common.razorpay.RazorpayWebhookHandler
import org.devvikram.societymanagement.finance.service.GatewayPostings
import org.devvikram.societymanagement.maintenance.model.PaymentMethod
import org.devvikram.societymanagement.maintenance.model.PaymentStatus
import org.devvikram.societymanagement.maintenance.service.PaymentService
import org.devvikram.societymanagement.payment.model.GatewayRefund
import org.devvikram.societymanagement.payment.model.GatewayRefundKind
import org.devvikram.societymanagement.payment.model.GatewayRefundStatus
import org.devvikram.societymanagement.payment.model.OnlineOrderStatus
import org.devvikram.societymanagement.payment.model.TransferStatus
import org.devvikram.societymanagement.payment.repository.GatewayRefundRepository
import org.devvikram.societymanagement.payment.repository.OnlineOrderRepository
import org.devvikram.societymanagement.payment.repository.TransferRepository
import org.devvikram.societymanagement.payment.service.MaintenanceCheckoutService.Companion.paise
import org.devvikram.societymanagement.payment.service.MaintenanceCheckoutService.Companion.rupees
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.subscription.service.SubscriptionService
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Instant

// A refund waits for a second person (above the society's approval limit).
data class GatewayRefundNeedsApproval(val refundId: Long, val societyId: Long, val amount: BigDecimal, val requestedBy: Long)

// Razorpay paid the refund back (to the payer and whoever asked for it).
data class GatewayRefundProcessed(val refundId: Long, val societyId: Long, val payerId: Long, val requestedBy: Long, val amount: BigDecimal)

// Refunds through Razorpay, always of the whole amount:
// - a recorded online payment: its maintenance payment is voided (the bills are owed again), Razorpay takes the
//   society's share back from its linked account (`reverse_all`; a transfer not made yet is cancelled), the
//   resident gets the dues part back, and the charges booked for it are undone (the society bore nothing);
// - a PROBLEM order (money taken that couldn't be recorded): the whole order goes back; nothing was
//   transferred or recorded.
// Above the society's approval limit (`financeApprovalAbove`, as for other refunds) someone other than the
// requester approves first. If Razorpay refuses, nothing is changed (409 with its reason).
@Service
class GatewayRefundService(
    private val refunds: GatewayRefundRepository,
    private val orders: OnlineOrderRepository,
    private val transfers: TransferRepository,
    private val client: RazorpayClient,
    private val paymentService: PaymentService,
    private val gatewayPostings: GatewayPostings,
    private val settings: SocietySettingsService,
    private val subscriptionService: SubscriptionService,
    private val events: ApplicationEventPublisher,
) : RazorpayWebhookHandler {

    fun get(id: Long): GatewayRefund = refunds.findById(id) ?: throw NoSuchElementException("Refund $id not found")

    fun ofSociety(societyId: Long): List<GatewayRefund> = refunds.findBySociety(societyId)

    @Transactional
    fun refundPayment(societyId: Long, maintenancePaymentId: Long, reason: String, userId: Long): GatewayRefund {
        val payment = paymentService.get(maintenancePaymentId)
        if (payment.society.id != societyId) throw NoSuchElementException("Payment $maintenancePaymentId not found")
        require(payment.method == PaymentMethod.ONLINE) { "Only an online payment can be refunded through the gateway; refund offline payments from the flat's credit" }
        if (payment.status != PaymentStatus.RECORDED) throw ConflictException("Receipt ${payment.receiptNumber} is void")
        val gatewayPaymentId = payment.gatewayPaymentId ?: throw ConflictException("Receipt ${payment.receiptNumber} has no gateway payment")
        val order = orders.findByPaymentId(gatewayPaymentId) ?: throw ConflictException("The online order of ${payment.receiptNumber} wasn't found")
        return request(societyId, order.id!!, maintenancePaymentId, GatewayRefundKind.PAYMENT, gatewayPaymentId, payment.amount, reason, userId, approvalLimit = true)
    }

    // A PROBLEM order: by the society (approval rules apply) or the platform (`approvalLimit = false`).
    @Transactional
    fun refundOrder(societyId: Long?, onlineOrderId: Long, reason: String, userId: Long): GatewayRefund {
        val order = orders.findById(onlineOrderId) ?: throw NoSuchElementException("Order $onlineOrderId not found")
        if (societyId != null && order.societyId != societyId) throw NoSuchElementException("Order $onlineOrderId not found")
        if (order.status != OnlineOrderStatus.PROBLEM) throw ConflictException("Only an order whose payment couldn't be recorded is refunded this way")
        val gatewayPaymentId = order.paymentId ?: throw ConflictException("The order has no payment")
        return request(order.societyId, order.id!!, null, GatewayRefundKind.ORDER, gatewayPaymentId, rupees(order.amount), reason, userId, approvalLimit = societyId != null)
    }

    @Transactional
    fun approve(id: Long, userId: Long): GatewayRefund {
        val refund = waiting(id)
        if (refund.requestedBy == userId) throw AccessDeniedException("You asked for this refund, so someone else has to approve it")
        refund.decidedBy = userId
        refund.decidedAt = Instant.now()
        return execute(refund, userId)
    }

    @Transactional
    fun reject(id: Long, userId: Long, reason: String): GatewayRefund {
        val refund = waiting(id)
        val why = reason.trim().ifEmpty { throw IllegalArgumentException("Give a reason for rejecting") }
        refund.status = GatewayRefundStatus.REJECTED
        refund.decidedBy = userId
        refund.decidedAt = Instant.now()
        refund.decisionReason = why.take(500)
        refund.updatedAt = Instant.now()
        return refunds.save(refund)
    }

    // refund.processed / refund.failed for one of our refunds; null otherwise.
    @Transactional
    override fun handle(type: String, event: JsonNode): String? {
        if (type != "refund.processed" && type != "refund.failed") return null
        val entity = event.path("payload").path("refund").path("entity")
        val refund = entity.path("id").asString("").ifEmpty { null }?.let(refunds::findByRazorpayRefundId) ?: return null
        if (type == "refund.processed") {
            refund.status = GatewayRefundStatus.PROCESSED
            refund.error = null
            val payer = orders.findById(refund.onlineOrderId)?.createdBy
            if (payer != null) events.publishEvent(GatewayRefundProcessed(refund.id!!, refund.societyId, payer, refund.requestedBy, refund.amount))
        } else {
            // The payment stays void; the platform sorts it out with Razorpay.
            refund.status = GatewayRefundStatus.FAILED
            refund.error = entity.path("error_description").asString("").ifEmpty { "Razorpay failed the refund" }.take(500)
        }
        refund.updatedAt = Instant.now()
        refunds.save(refund)
        return "refund ${refund.id}: ${refund.status}"
    }

    private fun request(
        societyId: Long, orderId: Long, maintenancePaymentId: Long?, kind: GatewayRefundKind, gatewayPaymentId: String,
        amount: BigDecimal, reason: String, userId: Long, approvalLimit: Boolean,
    ): GatewayRefund {
        val why = reason.trim().ifEmpty { throw IllegalArgumentException("Give a reason for the refund") }
        refunds.findLive(gatewayPaymentId)?.let { throw ConflictException("This payment already has a refund (${it.status})") }
        val limit = BigDecimal.valueOf(settings.integer(societyId, SocietySettingKeys.FINANCE_APPROVAL_ABOVE))
        val needsApproval = approvalLimit && limit.signum() > 0 && amount > limit
        val refund = refunds.save(
            GatewayRefund(
                societyId = societyId, onlineOrderId = orderId, maintenancePaymentId = maintenancePaymentId, kind = kind,
                gatewayPaymentId = gatewayPaymentId, amount = amount.setScale(2), reason = why.take(500),
                status = GatewayRefundStatus.PENDING_APPROVAL, requestedBy = userId,
            )
        )
        if (needsApproval) {
            events.publishEvent(GatewayRefundNeedsApproval(refund.id!!, societyId, refund.amount, userId))
            return refund
        }
        return execute(refund, userId)
    }

    // Razorpay is asked first: if it refuses, nothing here has changed.
    private fun execute(refund: GatewayRefund, userId: Long): GatewayRefund {
        val transfer = if (refund.kind == GatewayRefundKind.PAYMENT) transfers.findByOrder(refund.onlineOrderId) else null
        val reverse = transfer?.status == TransferStatus.CREATED || transfer?.status == TransferStatus.PROCESSED
        refund.razorpayRefundId = try {
            client.refund(refund.gatewayPaymentId, paise(refund.amount), reverse, mapOf("refundId" to refund.id.toString(), "societyId" to refund.societyId.toString()))
        } catch (e: RazorpayApiException) {
            throw ConflictException("Razorpay refused the refund: ${e.message}")
        }
        if (refund.kind == GatewayRefundKind.PAYMENT) {
            when (transfer?.status) {
                TransferStatus.CREATED, TransferStatus.PROCESSED -> {}
                TransferStatus.PENDING, TransferStatus.FAILED -> {
                    transfer.status = TransferStatus.FAILED
                    transfer.error = "Refunded before it was transferred"
                    transfer.updatedAt = Instant.now()
                }
                null -> {}
            }
            if (transfer != null) {
                // Nothing (more) to book for a payment that is going back.
                transfer.chargesPosted = true
                transfers.save(transfer)
            }
            val paymentId = refund.maintenancePaymentId!!
            paymentService.void(paymentId, userId, "Refunded online: ${refund.reason}")
            gatewayPostings.reverseCharges(refund.societyId, paymentId, subscriptionService.today(), "Online refund of receipt ${paymentService.get(paymentId).receiptNumber}: no charges after all")
        } else {
            val order = orders.findById(refund.onlineOrderId)!!
            order.error = "Refunded: ${refund.reason}".take(500)
            order.updatedAt = Instant.now()
            orders.save(order)
        }
        refund.status = GatewayRefundStatus.REQUESTED
        refund.updatedAt = Instant.now()
        return refunds.save(refund)
    }

    private fun waiting(id: Long): GatewayRefund {
        val refund = get(id)
        if (refund.status != GatewayRefundStatus.PENDING_APPROVAL) throw ConflictException("This refund is not waiting for approval")
        return refund
    }
}
