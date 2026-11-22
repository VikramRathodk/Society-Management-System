package org.devvikram.societymanagement.parking.repository

import jakarta.persistence.LockModeType
import org.devvikram.societymanagement.parking.model.ParkingAllotment
import org.devvikram.societymanagement.parking.model.ParkingRequest
import org.devvikram.societymanagement.parking.model.ParkingSlot
import org.devvikram.societymanagement.parking.model.RequestStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

interface ParkingSlotRepository {
    fun save(slot: ParkingSlot): ParkingSlot
    fun saveAll(slots: List<ParkingSlot>): List<ParkingSlot>
    fun findById(id: Long): ParkingSlot?
    // For allotting and releasing: one change at a time per slot.
    fun lock(id: Long): ParkingSlot?
    fun findBySociety(societyId: Long): List<ParkingSlot>
    fun findByIds(ids: Collection<Long>): List<ParkingSlot>
    fun numbersIn(societyId: Long, numbers: Collection<String>): Set<String>
    fun delete(slot: ParkingSlot)
}

interface ParkingSlotJpaRepository : JpaRepository<ParkingSlot, Long> {
    fun findBySocietyIdOrderBySlotNumberAsc(societyId: Long): List<ParkingSlot>

    @Query("SELECT lower(s.slotNumber) FROM ParkingSlot s WHERE s.societyId = :societyId AND lower(s.slotNumber) IN :numbers")
    fun existingNumbers(societyId: Long, numbers: Collection<String>): List<String>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ParkingSlot s WHERE s.id = :id")
    fun findLocked(id: Long): ParkingSlot?
}

@Repository
class ParkingSlotRepositoryImpl(private val jpa: ParkingSlotJpaRepository) : ParkingSlotRepository {
    override fun save(slot: ParkingSlot): ParkingSlot = jpa.saveAndFlush(slot)

    override fun saveAll(slots: List<ParkingSlot>): List<ParkingSlot> = jpa.saveAllAndFlush(slots)

    override fun findById(id: Long): ParkingSlot? = jpa.findById(id).orElse(null)

    override fun lock(id: Long): ParkingSlot? = jpa.findLocked(id)

    override fun findBySociety(societyId: Long): List<ParkingSlot> = jpa.findBySocietyIdOrderBySlotNumberAsc(societyId)

    override fun findByIds(ids: Collection<Long>): List<ParkingSlot> = if (ids.isEmpty()) emptyList() else jpa.findAllById(ids)

    override fun numbersIn(societyId: Long, numbers: Collection<String>): Set<String> =
        if (numbers.isEmpty()) emptySet() else jpa.existingNumbers(societyId, numbers.map { it.lowercase() }).toSet()

    override fun delete(slot: ParkingSlot) = jpa.delete(slot)
}

interface ParkingAllotmentRepository {
    fun save(allotment: ParkingAllotment): ParkingAllotment
    fun findCurrent(slotId: Long): ParkingAllotment?
    // Oldest first.
    fun findBySlot(slotId: Long): List<ParkingAllotment>
    fun findByFlat(flatId: Long): List<ParkingAllotment>
    fun findCurrentBySlots(slotIds: Collection<Long>): List<ParkingAllotment>
    // Every allotment of these slots, current and past.
    fun findBySlots(slotIds: Collection<Long>): List<ParkingAllotment>
    fun existsForSlot(slotId: Long): Boolean
}

interface ParkingAllotmentJpaRepository : JpaRepository<ParkingAllotment, Long> {
    fun findBySlotIdAndToDateIsNull(slotId: Long): ParkingAllotment?

    fun findBySlotIdOrderByFromDateAscIdAsc(slotId: Long): List<ParkingAllotment>

    fun findByFlatIdOrderByFromDateAscIdAsc(flatId: Long): List<ParkingAllotment>

    fun findBySlotIdInAndToDateIsNull(slotIds: Collection<Long>): List<ParkingAllotment>

    fun findBySlotIdIn(slotIds: Collection<Long>): List<ParkingAllotment>

    fun existsBySlotId(slotId: Long): Boolean
}

@Repository
class ParkingAllotmentRepositoryImpl(private val jpa: ParkingAllotmentJpaRepository) : ParkingAllotmentRepository {
    override fun save(allotment: ParkingAllotment): ParkingAllotment = jpa.saveAndFlush(allotment)

    override fun findCurrent(slotId: Long): ParkingAllotment? = jpa.findBySlotIdAndToDateIsNull(slotId)

    override fun findBySlot(slotId: Long): List<ParkingAllotment> = jpa.findBySlotIdOrderByFromDateAscIdAsc(slotId)

    override fun findByFlat(flatId: Long): List<ParkingAllotment> = jpa.findByFlatIdOrderByFromDateAscIdAsc(flatId)

    override fun findCurrentBySlots(slotIds: Collection<Long>): List<ParkingAllotment> =
        if (slotIds.isEmpty()) emptyList() else jpa.findBySlotIdInAndToDateIsNull(slotIds)

    override fun findBySlots(slotIds: Collection<Long>): List<ParkingAllotment> =
        if (slotIds.isEmpty()) emptyList() else jpa.findBySlotIdIn(slotIds)

    override fun existsForSlot(slotId: Long): Boolean = jpa.existsBySlotId(slotId)
}

interface ParkingRequestRepository {
    fun save(request: ParkingRequest): ParkingRequest
    fun findById(id: Long): ParkingRequest?
    fun lock(id: Long): ParkingRequest?
    // Newest first.
    fun findByFlat(flatId: Long): List<ParkingRequest>
    // The society's waiting requests, first come first.
    fun findWaiting(societyId: Long): List<ParkingRequest>
}

interface ParkingRequestJpaRepository : JpaRepository<ParkingRequest, Long> {
    fun findByFlatIdOrderByRequestedAtDescIdDesc(flatId: Long): List<ParkingRequest>

    fun findBySocietyIdAndStatusOrderByRequestedAtAscIdAsc(societyId: Long, status: RequestStatus): List<ParkingRequest>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ParkingRequest r WHERE r.id = :id")
    fun findLocked(id: Long): ParkingRequest?
}

@Repository
class ParkingRequestRepositoryImpl(private val jpa: ParkingRequestJpaRepository) : ParkingRequestRepository {
    override fun save(request: ParkingRequest): ParkingRequest = jpa.saveAndFlush(request)

    override fun findById(id: Long): ParkingRequest? = jpa.findById(id).orElse(null)

    override fun lock(id: Long): ParkingRequest? = jpa.findLocked(id)

    override fun findByFlat(flatId: Long): List<ParkingRequest> = jpa.findByFlatIdOrderByRequestedAtDescIdDesc(flatId)

    override fun findWaiting(societyId: Long): List<ParkingRequest> =
        jpa.findBySocietyIdAndStatusOrderByRequestedAtAscIdAsc(societyId, RequestStatus.WAITING)
}
