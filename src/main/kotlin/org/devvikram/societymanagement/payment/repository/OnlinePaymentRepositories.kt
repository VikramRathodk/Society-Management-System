package org.devvikram.societymanagement.payment.repository

import jakarta.persistence.LockModeType
import org.devvikram.societymanagement.payment.model.MaintenanceOnlineOrder
import org.devvikram.societymanagement.payment.model.OnlineOrderStatus
import org.devvikram.societymanagement.payment.model.PaymentTransfer
import org.devvikram.societymanagement.payment.model.TransferStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant

interface OnlineOrderRepository {
    fun save(order: MaintenanceOnlineOrder): MaintenanceOnlineOrder
    fun findById(id: Long): MaintenanceOnlineOrder?
    // Locked, so the checkout return and the webhook for one payment record it once.
    fun lockByOrderId(orderId: String): MaintenanceOnlineOrder?
    // An open order the same person made for the same amounts recently (reused instead of a new one).
    fun findReusable(flatId: Long, createdBy: Long, dues: BigDecimal, fee: BigDecimal, billId: Long?, since: Instant): MaintenanceOnlineOrder?
    // Paid or problem orders of the society made within [from, to), newest first.
    fun findTaken(societyId: Long, from: Instant, to: Instant): List<MaintenanceOnlineOrder>
    fun findByStatus(status: OnlineOrderStatus): List<MaintenanceOnlineOrder>
    fun findByIds(ids: Collection<Long>): List<MaintenanceOnlineOrder>
    fun findByPaymentId(paymentId: String): MaintenanceOnlineOrder?
}

interface OnlineOrderJpaRepository : JpaRepository<MaintenanceOnlineOrder, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM MaintenanceOnlineOrder o WHERE o.orderId = :orderId")
    fun findLockedByOrderId(orderId: String): MaintenanceOnlineOrder?

    fun findByFlatIdAndCreatedByAndStatusAndCreatedAtAfterOrderByIdDesc(
        flatId: Long, createdBy: Long, status: OnlineOrderStatus, createdAt: Instant,
    ): List<MaintenanceOnlineOrder>

    fun findBySocietyIdAndStatusInAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByIdDesc(
        societyId: Long, statuses: Collection<OnlineOrderStatus>, from: Instant, to: Instant,
    ): List<MaintenanceOnlineOrder>

    fun findByStatusOrderByIdDesc(status: OnlineOrderStatus): List<MaintenanceOnlineOrder>

    fun findFirstByPaymentId(paymentId: String): MaintenanceOnlineOrder?
}

@Repository
class OnlineOrderRepositoryImpl(private val jpa: OnlineOrderJpaRepository) : OnlineOrderRepository {
    override fun save(order: MaintenanceOnlineOrder): MaintenanceOnlineOrder = jpa.saveAndFlush(order)
    override fun findById(id: Long): MaintenanceOnlineOrder? = jpa.findById(id).orElse(null)
    override fun lockByOrderId(orderId: String): MaintenanceOnlineOrder? = jpa.findLockedByOrderId(orderId)
    override fun findReusable(flatId: Long, createdBy: Long, dues: BigDecimal, fee: BigDecimal, billId: Long?, since: Instant): MaintenanceOnlineOrder? =
        jpa.findByFlatIdAndCreatedByAndStatusAndCreatedAtAfterOrderByIdDesc(flatId, createdBy, OnlineOrderStatus.CREATED, since)
            .firstOrNull { it.duesAmount.compareTo(dues) == 0 && it.convenienceFee.compareTo(fee) == 0 && it.billId == billId }
    override fun findTaken(societyId: Long, from: Instant, to: Instant): List<MaintenanceOnlineOrder> =
        jpa.findBySocietyIdAndStatusInAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByIdDesc(
            societyId, listOf(OnlineOrderStatus.PAID, OnlineOrderStatus.PROBLEM), from, to,
        )
    override fun findByStatus(status: OnlineOrderStatus): List<MaintenanceOnlineOrder> = jpa.findByStatusOrderByIdDesc(status)
    override fun findByIds(ids: Collection<Long>): List<MaintenanceOnlineOrder> = if (ids.isEmpty()) emptyList() else jpa.findAllById(ids)
    override fun findByPaymentId(paymentId: String): MaintenanceOnlineOrder? = jpa.findFirstByPaymentId(paymentId)
}

interface TransferRepository {
    fun save(transfer: PaymentTransfer): PaymentTransfer
    fun findById(id: Long): PaymentTransfer?
    fun findByOrder(onlineOrderId: Long): PaymentTransfer?
    fun findByRazorpayTransferId(transferId: String): PaymentTransfer?
    // PENDING ones due for an attempt, oldest first.
    fun findDue(now: Instant, limit: Int): List<PaymentTransfer>
    // Made, but their charges not booked yet.
    fun findChargesToPost(limit: Int): List<PaymentTransfer>
    fun findByOrders(orderIds: Collection<Long>): List<PaymentTransfer>
    // Newest first.
    fun findByStatuses(statuses: Collection<TransferStatus>): List<PaymentTransfer>
}

interface TransferJpaRepository : JpaRepository<PaymentTransfer, Long> {
    fun findByOnlineOrderId(onlineOrderId: Long): PaymentTransfer?
    fun findByRazorpayTransferId(transferId: String): PaymentTransfer?
    fun findByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(status: TransferStatus, now: Instant): List<PaymentTransfer>
    fun findByStatusInAndChargesPostedFalseOrderByIdAsc(statuses: Collection<TransferStatus>): List<PaymentTransfer>
    fun findByOnlineOrderIdIn(orderIds: Collection<Long>): List<PaymentTransfer>
    fun findByStatusInOrderByIdDesc(statuses: Collection<TransferStatus>): List<PaymentTransfer>
}

@Repository
class TransferRepositoryImpl(private val jpa: TransferJpaRepository) : TransferRepository {
    override fun save(transfer: PaymentTransfer): PaymentTransfer = jpa.saveAndFlush(transfer)
    override fun findById(id: Long): PaymentTransfer? = jpa.findById(id).orElse(null)
    override fun findByOrder(onlineOrderId: Long): PaymentTransfer? = jpa.findByOnlineOrderId(onlineOrderId)
    override fun findByRazorpayTransferId(transferId: String): PaymentTransfer? = jpa.findByRazorpayTransferId(transferId)
    override fun findDue(now: Instant, limit: Int): List<PaymentTransfer> =
        jpa.findByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(TransferStatus.PENDING, now).take(limit)
    override fun findChargesToPost(limit: Int): List<PaymentTransfer> =
        jpa.findByStatusInAndChargesPostedFalseOrderByIdAsc(listOf(TransferStatus.CREATED, TransferStatus.PROCESSED)).take(limit)
    override fun findByOrders(orderIds: Collection<Long>): List<PaymentTransfer> =
        if (orderIds.isEmpty()) emptyList() else jpa.findByOnlineOrderIdIn(orderIds)
    override fun findByStatuses(statuses: Collection<TransferStatus>): List<PaymentTransfer> = jpa.findByStatusInOrderByIdDesc(statuses)
}
