package org.devvikram.societymanagement.payment.service

import org.devvikram.societymanagement.maintenance.service.PaymentService
import org.devvikram.societymanagement.payment.model.FeeMode
import org.devvikram.societymanagement.payment.model.GatewayRefundStatus
import org.devvikram.societymanagement.payment.model.MaintenanceOnlineOrder
import org.devvikram.societymanagement.payment.model.OnlineOrderStatus
import org.devvikram.societymanagement.payment.model.PaymentTransfer
import org.devvikram.societymanagement.payment.model.TransferStatus
import org.devvikram.societymanagement.payment.repository.GatewayRefundRepository
import org.devvikram.societymanagement.payment.repository.OnlineOrderRepository
import org.devvikram.societymanagement.payment.repository.TransferRepository
import org.devvikram.societymanagement.payment.service.MaintenanceCheckoutService.Companion.rupees
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.user.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant

// One online payment as the society (or the platform) sees it. Rupees.
data class OnlinePaymentRow(
    val orderId: Long,
    val societyId: Long,
    val paidAt: Instant,
    val flatId: Long,
    val flatLabel: String,
    val payerName: String?,
    val status: OnlineOrderStatus,
    val problem: String?,
    val gatewayPaymentId: String?,
    val maintenancePaymentId: Long?,
    val receiptNumber: String?,
    val dues: BigDecimal,
    val convenienceFee: BigDecimal,
    val feeMode: FeeMode,
    // Razorpay's fee (GST included), once known.
    val gatewayFee: BigDecimal?,
    val commission: BigDecimal?,
    // What reached (or will reach) the society.
    val transferAmount: BigDecimal?,
    val transferId: Long?,
    val transferStatus: TransferStatus?,
    val transferError: String?,
    val refundId: Long?,
    val refundStatus: GatewayRefundStatus?,
)

// The society's online payments with their fees, commission, transfer and refund; and the platform's lists of
// transfers that need a hand and of payments that couldn't be recorded.
@Service
class OnlinePaymentReport(
    private val orders: OnlineOrderRepository,
    private val transfers: TransferRepository,
    private val refunds: GatewayRefundRepository,
    private val paymentService: PaymentService,
    private val flatService: FlatService,
    private val userRepository: UserRepository,
) {
    @Transactional(readOnly = true)
    fun ofSociety(societyId: Long, from: Instant, to: Instant): List<OnlinePaymentRow> = rows(orders.findTaken(societyId, from, to))

    // PROBLEM orders of every society (money taken, nothing recorded): they wait for a refund.
    @Transactional(readOnly = true)
    fun problems(): List<OnlinePaymentRow> = rows(orders.findByStatus(OnlineOrderStatus.PROBLEM))

    // Transfers given up or still being retried, of every society.
    @Transactional(readOnly = true)
    fun stuckTransfers(): List<OnlinePaymentRow> {
        val stuck = transfers.findByStatuses(listOf(TransferStatus.FAILED, TransferStatus.PENDING))
        return rows(orders.findByIds(stuck.map { it.onlineOrderId }).sortedByDescending { it.id })
    }

    private fun rows(list: List<MaintenanceOnlineOrder>): List<OnlinePaymentRow> {
        val ids = list.map { it.id!! }
        val transferByOrder: Map<Long, PaymentTransfer> = transfers.findByOrders(ids).associateBy { it.onlineOrderId }
        val refundByOrder = refunds.findByOrders(ids).groupBy { it.onlineOrderId }.mapValues { (_, r) -> r.maxBy { it.id!! } }
        val names = userRepository.findAllById(list.map { it.createdBy }.distinct()).associate { it.id!! to it.name }
        return list.map { order ->
            val transfer = transferByOrder[order.id]
            val refund = refundByOrder[order.id]
            OnlinePaymentRow(
                orderId = order.id!!,
                societyId = order.societyId,
                paidAt = order.updatedAt ?: order.createdAt,
                flatId = order.flatId,
                flatLabel = flatService.labelOf(order.flatId),
                payerName = names[order.createdBy],
                status = order.status,
                problem = order.error.takeIf { order.status == OnlineOrderStatus.PROBLEM },
                gatewayPaymentId = order.paymentId,
                maintenancePaymentId = order.maintenancePaymentId,
                receiptNumber = order.maintenancePaymentId?.let { paymentService.get(it).receiptNumber },
                dues = order.duesAmount,
                convenienceFee = order.convenienceFee,
                feeMode = order.feeMode,
                gatewayFee = order.gatewayFee?.let(::rupees),
                commission = transfer?.commission?.let(::rupees),
                transferAmount = transfer?.amount?.let(::rupees),
                transferId = transfer?.id,
                transferStatus = transfer?.status,
                transferError = transfer?.error,
                refundId = refund?.id,
                refundStatus = refund?.status,
            )
        }
    }
}
