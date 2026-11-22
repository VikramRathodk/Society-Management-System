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

// Who bears the gateway's fee (frozen on each order from the society's setting).
enum class FeeMode { SOCIETY_ABSORBS, CONVENIENCE_PERCENT, CONVENIENCE_FIXED }

// CREATED → PAID (recorded on the bills) or FAILED (Razorpay said so); PROBLEM: money was taken but couldn't
// be recorded as it is (a wrong amount) and waits for a refund.
enum class OnlineOrderStatus { CREATED, PAID, FAILED, PROBLEM }

// A Razorpay order for part or all of a flat's dues, plus the convenience fee (if the society charges one).
@Entity
@Table(name = "maintenance_online_order")
class MaintenanceOnlineOrder(
    @Column(name = "society_id", nullable = false) var societyId: Long,
    @Column(name = "flat_id", nullable = false) var flatId: Long,
    // Pay this bill first (the rest oldest first).
    @Column(name = "bill_id") var billId: Long?,
    // Rupees: what goes on the bills, and the fee on top.
    @Column(name = "dues_amount", nullable = false, precision = 12, scale = 2) var duesAmount: BigDecimal,
    @Column(name = "convenience_fee", nullable = false, precision = 12, scale = 2) var convenienceFee: BigDecimal,
    // Paise: the order (dues + fee).
    @Column(nullable = false) var amount: Long,
    @Enumerated(EnumType.STRING) @Column(name = "fee_mode", nullable = false) var feeMode: FeeMode,
    @Column(name = "commission_percent", nullable = false, precision = 5, scale = 2) var commissionPercent: BigDecimal,
    @Column(name = "order_id", nullable = false) var orderId: String,
    @Column(name = "created_by", nullable = false) var createdBy: Long,
    @Column(name = "created_at", nullable = false) var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: OnlineOrderStatus = OnlineOrderStatus.CREATED

    @Column(name = "payment_id")
    var paymentId: String? = null

    var error: String? = null

    @Column(name = "maintenance_payment_id")
    var maintenancePaymentId: Long? = null

    @Column(name = "gateway_fee")
    var gatewayFee: Long? = null

    @Column(name = "gateway_tax")
    var gatewayTax: Long? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null
}

// PENDING (not made yet, or retrying) → CREATED (Razorpay accepted it) → PROCESSED (moved to the linked
// account); FAILED: given up (or Razorpay failed it), waits for the platform.
enum class TransferStatus { PENDING, CREATED, PROCESSED, FAILED }

// The society's share of a paid order, moved to its linked account. Paise.
@Entity
@Table(name = "payment_transfer")
class PaymentTransfer(
    @Column(name = "online_order_id", nullable = false) var onlineOrderId: Long,
    @Column(name = "society_id", nullable = false) var societyId: Long,
    @Column(name = "gateway_payment_id", nullable = false) var gatewayPaymentId: String,
    @Column(name = "next_attempt_at", nullable = false) var nextAttemptAt: Instant = Instant.now(),
    @Column(name = "created_at", nullable = false) var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    var amount: Long? = null
    var commission: Long? = null
    var charges: Long? = null

    @Column(name = "razorpay_transfer_id")
    var razorpayTransferId: String? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: TransferStatus = TransferStatus.PENDING

    @Column(name = "charges_posted", nullable = false)
    var chargesPosted: Boolean = false

    @Column(nullable = false)
    var attempts: Int = 0

    var error: String? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null
}
