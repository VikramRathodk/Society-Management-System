package org.devvikram.societymanagement.parking.repository

import jakarta.persistence.LockModeType
import org.devvikram.societymanagement.parking.model.ParkingViolation
import org.devvikram.societymanagement.parking.model.VisitorParking
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

interface VisitorParkingRepository {
    fun save(parking: VisitorParking): VisitorParking
    fun findById(id: Long): VisitorParking?
    fun lock(id: Long): VisitorParking?
    fun findOpenBySlot(slotId: Long): VisitorParking?
    fun findOpenByVisitor(visitorEntryId: Long): VisitorParking?
    fun findOpenBySociety(societyId: Long): List<VisitorParking>
    // Every society's open visitor parkings not flagged as overstaying yet.
    fun findAllOpenUnflagged(): List<VisitorParking>
}

interface VisitorParkingJpaRepository : JpaRepository<VisitorParking, Long> {
    fun findBySlotIdAndToAtIsNull(slotId: Long): VisitorParking?

    fun findByVisitorEntryIdAndToAtIsNull(visitorEntryId: Long): VisitorParking?

    fun findBySocietyIdAndToAtIsNullOrderByFromAtAsc(societyId: Long): List<VisitorParking>

    fun findByToAtIsNullAndOverstayNotifiedAtIsNull(): List<VisitorParking>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM VisitorParking p WHERE p.id = :id")
    fun findLocked(id: Long): VisitorParking?
}

@Repository
class VisitorParkingRepositoryImpl(private val jpa: VisitorParkingJpaRepository) : VisitorParkingRepository {
    override fun save(parking: VisitorParking): VisitorParking = jpa.saveAndFlush(parking)

    override fun findById(id: Long): VisitorParking? = jpa.findById(id).orElse(null)

    override fun lock(id: Long): VisitorParking? = jpa.findLocked(id)

    override fun findOpenBySlot(slotId: Long): VisitorParking? = jpa.findBySlotIdAndToAtIsNull(slotId)

    override fun findOpenByVisitor(visitorEntryId: Long): VisitorParking? = jpa.findByVisitorEntryIdAndToAtIsNull(visitorEntryId)

    override fun findOpenBySociety(societyId: Long): List<VisitorParking> = jpa.findBySocietyIdAndToAtIsNullOrderByFromAtAsc(societyId)

    override fun findAllOpenUnflagged(): List<VisitorParking> = jpa.findByToAtIsNullAndOverstayNotifiedAtIsNull()
}

interface ParkingViolationRepository {
    fun save(violation: ParkingViolation): ParkingViolation
    fun findById(id: Long): ParkingViolation?
    fun lock(id: Long): ParkingViolation?
    // Newest first.
    fun findBySociety(societyId: Long): List<ParkingViolation>
    fun findByFlat(flatId: Long): List<ParkingViolation>
}

interface ParkingViolationJpaRepository : JpaRepository<ParkingViolation, Long> {
    fun findBySocietyIdOrderByReportedAtDescIdDesc(societyId: Long): List<ParkingViolation>

    fun findByFlatIdOrderByReportedAtDescIdDesc(flatId: Long): List<ParkingViolation>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM ParkingViolation v WHERE v.id = :id")
    fun findLocked(id: Long): ParkingViolation?
}

@Repository
class ParkingViolationRepositoryImpl(private val jpa: ParkingViolationJpaRepository) : ParkingViolationRepository {
    override fun save(violation: ParkingViolation): ParkingViolation = jpa.saveAndFlush(violation)

    override fun findById(id: Long): ParkingViolation? = jpa.findById(id).orElse(null)

    override fun lock(id: Long): ParkingViolation? = jpa.findLocked(id)

    override fun findBySociety(societyId: Long): List<ParkingViolation> = jpa.findBySocietyIdOrderByReportedAtDescIdDesc(societyId)

    override fun findByFlat(flatId: Long): List<ParkingViolation> = jpa.findByFlatIdOrderByReportedAtDescIdDesc(flatId)
}
