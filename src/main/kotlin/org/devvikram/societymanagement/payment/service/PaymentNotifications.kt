package org.devvikram.societymanagement.payment.service

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.notification.PushNotifier
import org.devvikram.societymanagement.payment.model.PaymentAccountStatus
import org.devvikram.societymanagement.user.repository.UserRepository
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

// After commit, best-effort: a failed push is logged, never surfaced to whoever acted. The account setup
// runs outside a transaction (each Razorpay step is kept as it succeeds), so its events fire at once.
@Component
class PaymentNotificationListener(
    private val userRepository: UserRepository,
    private val userRoleRepository: UserRoleRepository,
    private val accessService: AccessService,
    private val pushNotifier: PushNotifier,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // To everyone who sets up online payments in the society.
    @TransactionalEventListener(fallbackExecution = true)
    fun onStatusChanged(event: PaymentAccountStatusChanged) {
        try {
            val body = when (event.status) {
                PaymentAccountStatus.ACTIVATED -> "Razorpay activated the society's account. Switch on \"Residents can pay online\" in the settings to start."
                PaymentAccountStatus.NEEDS_CLARIFICATION -> "Razorpay needs a correction: ${event.reason ?: "see the online payments page"}"
                PaymentAccountStatus.FAILED -> "Setting up online payments failed: ${event.reason ?: "see the online payments page"}"
                PaymentAccountStatus.SUSPENDED -> "Online payments are suspended${event.reason?.let { ": $it" } ?: ""}"
                PaymentAccountStatus.UNDER_REVIEW, PaymentAccountStatus.SUBMITTED -> "Razorpay is reviewing the society's details"
            }
            send(
                holders(event.societyId, Permissions.PAYMENT_ACCOUNT_MANAGE),
                title = "Online payments",
                body = body,
                data = mapOf("type" to "PAYMENT_ACCOUNT_STATUS", "status" to event.status.name, "societyId" to event.societyId.toString()),
            )
        } catch (e: Exception) {
            log.warn("Push notification failed for the payment account of society {}", event.societyId, e)
        }
    }

    // The resident who paid (the treasurer gets maintenance's own "payment recorded" push).
    @TransactionalEventListener
    fun onPaid(event: OnlineMaintenancePaid) {
        try {
            send(
                setOf(event.payerId),
                title = "Payment received",
                body = "₹${event.amount.toPlainString()} received online. Receipt ${event.receiptNumber}.",
                data = mapOf("type" to "MAINTENANCE_ONLINE_PAID", "flatId" to event.flatId.toString(), "receiptNumber" to event.receiptNumber),
            )
        } catch (e: Exception) {
            log.warn("Push notification failed for online payment order {}", event.orderId, e)
        }
    }

    // To everyone else who may refund, for their approval.
    @TransactionalEventListener
    fun onRefundNeedsApproval(event: GatewayRefundNeedsApproval) {
        try {
            send(
                holders(event.societyId, Permissions.PAYMENT_REFUND_CREATE) - event.requestedBy,
                title = "Refund to approve",
                body = "An online refund of ₹${event.amount.toPlainString()} needs your approval",
                data = mapOf("type" to "PAYMENT_REFUND_APPROVAL", "refundId" to event.refundId.toString()),
            )
        } catch (e: Exception) {
            log.warn("Push notification failed for gateway refund {}", event.refundId, e)
        }
    }

    @TransactionalEventListener
    fun onRefundProcessed(event: GatewayRefundProcessed) {
        try {
            send(
                setOf(event.payerId, event.requestedBy),
                title = "Refund sent",
                body = "₹${event.amount.toPlainString()} was refunded online; it reaches the payer's account in a few days",
                data = mapOf("type" to "PAYMENT_REFUND_PROCESSED", "refundId" to event.refundId.toString()),
            )
        } catch (e: Exception) {
            log.warn("Push notification failed for gateway refund {}", event.refundId, e)
        }
    }

    private fun holders(societyId: Long, permission: String): Set<Long> {
        val roles = userRoleRepository.findByUserIds(userRoleRepository.findUserIdsBySocietyIds(listOf(societyId)))
        return roles.groupBy { it.user.id!! }
            .filter { (userId, userRoles) ->
                accessService.accessFor(userId, userRoles.map { it.toGrant() }).canSocietyWide(permission, societyId)
            }
            .keys
    }

    private fun send(userIds: Collection<Long>, title: String, body: String, data: Map<String, String>) {
        if (userIds.isEmpty()) return
        val tokens = userRepository.findAllById(userIds).filter { it.isActive }.mapNotNull { it.fcmToken }.distinct()
        if (tokens.isNotEmpty()) pushNotifier.send(tokens, title = title, body = body, data = data)
    }
}
