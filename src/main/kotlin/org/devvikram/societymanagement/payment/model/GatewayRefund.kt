package org.devvikram.societymanagement.payment.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant

// PAYMENT: a recorded online payment, refunded in full; ORDER: money taken for a PROBLEM order.
enum class GatewayRefundKind { PAYMENT, ORDER }

// PENDING_APPROVAL → REQUESTED (sent to Razorpay) → PROCESSED, or FAILED (Razorpay refused it); REJECTED by the
// approver.
enum class GatewayRefundStatus { PENDING_APPROVAL, REQUESTED, PROCESSED, FAILED, REJECTED }

@Entity
@Table(name = "payment_gateway_refund")
class GatewayRefund(
    @Column(name = "society_id", nullable = false) var societyId: Long,
    @Column(name = "online_order_id", nullable = false) var onlineOrderId: Long,
    @Column(name = "maintenance_payment_id") var maintenancePaymentId: Long?,
    @Enumerated(EnumType.STRING) @Column(nullable = false) var kind: GatewayRefundKind,
    @Column(name = "gateway_payment_id", nullable = false) var gatewayPaymentId: String,
    @Column(nullable = false, precision = 12, scale = 2) var amount: BigDecimal,
    @Column(nullable = false) var reason: String,
    @Enumerated(EnumType.STRING) @Column(nullable = false) var status: GatewayRefundStatus,
    @Column(name = "requested_by", nullable = false) var requestedBy: Long,
    @Column(name = "requested_at", nullable = false) var requestedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "razorpay_refund_id")
    var razorpayRefundId: String? = null

    var error: String? = null

    @Column(name = "decided_by")
    var decidedBy: Long? = null

    @Column(name = "decided_at")
    var decidedAt: Instant? = null

    @Column(name = "decision_reason")
    var decisionReason: String? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null
}
