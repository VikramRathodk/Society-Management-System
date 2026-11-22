package org.devvikram.societymanagement.payment.repository

import org.devvikram.societymanagement.payment.model.GatewayRefund
import org.devvikram.societymanagement.payment.model.GatewayRefundStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface GatewayRefundRepository {
    fun save(refund: GatewayRefund): GatewayRefund
    fun findById(id: Long): GatewayRefund?
    fun findByRazorpayRefundId(refundId: String): GatewayRefund?
    // Newest first.
    fun findBySociety(societyId: Long): List<GatewayRefund>
    // A refund waiting, sent or done for the gateway payment (at most one).
    fun findLive(gatewayPaymentId: String): GatewayRefund?
    fun findByOrders(orderIds: Collection<Long>): List<GatewayRefund>
}

interface GatewayRefundJpaRepository : JpaRepository<GatewayRefund, Long> {
    fun findByRazorpayRefundId(refundId: String): GatewayRefund?
    fun findBySocietyIdOrderByIdDesc(societyId: Long): List<GatewayRefund>
    fun findFirstByGatewayPaymentIdAndStatusIn(gatewayPaymentId: String, statuses: Collection<GatewayRefundStatus>): GatewayRefund?
    fun findByOnlineOrderIdIn(orderIds: Collection<Long>): List<GatewayRefund>
}

@Repository
class GatewayRefundRepositoryImpl(private val jpa: GatewayRefundJpaRepository) : GatewayRefundRepository {
    override fun save(refund: GatewayRefund): GatewayRefund = jpa.saveAndFlush(refund)
    override fun findById(id: Long): GatewayRefund? = jpa.findById(id).orElse(null)
    override fun findByRazorpayRefundId(refundId: String): GatewayRefund? = jpa.findByRazorpayRefundId(refundId)
    override fun findBySociety(societyId: Long): List<GatewayRefund> = jpa.findBySocietyIdOrderByIdDesc(societyId)
    override fun findLive(gatewayPaymentId: String): GatewayRefund? = jpa.findFirstByGatewayPaymentIdAndStatusIn(
        gatewayPaymentId, listOf(GatewayRefundStatus.PENDING_APPROVAL, GatewayRefundStatus.REQUESTED, GatewayRefundStatus.PROCESSED),
    )
    override fun findByOrders(orderIds: Collection<Long>): List<GatewayRefund> =
        if (orderIds.isEmpty()) emptyList() else jpa.findByOnlineOrderIdIn(orderIds)
}
