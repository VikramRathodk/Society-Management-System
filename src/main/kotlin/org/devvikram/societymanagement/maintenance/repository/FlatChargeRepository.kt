package org.devvikram.societymanagement.maintenance.repository

import jakarta.persistence.LockModeType
import org.devvikram.societymanagement.maintenance.model.FlatCharge
import org.devvikram.societymanagement.maintenance.model.FlatChargeStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

interface FlatChargeRepository {
    fun save(charge: FlatCharge): FlatCharge
    fun findById(id: Long): FlatCharge?
    fun lock(id: Long): FlatCharge?
    // Newest first.
    fun findBySociety(societyId: Long): List<FlatCharge>
    fun findByFlat(flatId: Long): List<FlatCharge>
    // Oldest first: the order they appear on the bill.
    fun findPending(societyId: Long): List<FlatCharge>
    fun findByBills(billIds: Collection<Long>): List<FlatCharge>
    fun findBySource(source: String, sourceId: Long): FlatCharge?
}

interface FlatChargeJpaRepository : JpaRepository<FlatCharge, Long> {
    fun findBySocietyIdOrderByCreatedAtDescIdDesc(societyId: Long): List<FlatCharge>

    fun findByFlatIdOrderByCreatedAtDescIdDesc(flatId: Long): List<FlatCharge>

    fun findBySocietyIdAndStatusOrderByCreatedAtAscIdAsc(societyId: Long, status: FlatChargeStatus): List<FlatCharge>

    fun findByBillIdIn(billIds: Collection<Long>): List<FlatCharge>

    @Query("SELECT c FROM FlatCharge c WHERE c.source = :source AND c.sourceId = :sourceId AND c.status <> 'CANCELLED'")
    fun findLiveBySource(source: String, sourceId: Long): FlatCharge?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM FlatCharge c WHERE c.id = :id")
    fun findLocked(id: Long): FlatCharge?
}

@Repository
class FlatChargeRepositoryImpl(private val jpa: FlatChargeJpaRepository) : FlatChargeRepository {
    override fun save(charge: FlatCharge): FlatCharge = jpa.saveAndFlush(charge)

    override fun findById(id: Long): FlatCharge? = jpa.findById(id).orElse(null)

    override fun lock(id: Long): FlatCharge? = jpa.findLocked(id)

    override fun findBySociety(societyId: Long): List<FlatCharge> = jpa.findBySocietyIdOrderByCreatedAtDescIdDesc(societyId)

    override fun findByFlat(flatId: Long): List<FlatCharge> = jpa.findByFlatIdOrderByCreatedAtDescIdDesc(flatId)

    override fun findPending(societyId: Long): List<FlatCharge> =
        jpa.findBySocietyIdAndStatusOrderByCreatedAtAscIdAsc(societyId, FlatChargeStatus.PENDING)

    override fun findByBills(billIds: Collection<Long>): List<FlatCharge> = if (billIds.isEmpty()) emptyList() else jpa.findByBillIdIn(billIds)

    override fun findBySource(source: String, sourceId: Long): FlatCharge? = jpa.findLiveBySource(source, sourceId)
}
