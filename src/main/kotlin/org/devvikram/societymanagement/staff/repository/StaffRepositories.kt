package org.devvikram.societymanagement.staff.repository

import jakarta.persistence.LockModeType
import org.devvikram.societymanagement.staff.model.StaffBlockEvent
import org.devvikram.societymanagement.staff.model.StaffFlatLink
import org.devvikram.societymanagement.staff.model.StaffMember
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

interface StaffMemberRepository {
    fun save(staff: StaffMember): StaffMember
    fun findById(id: Long): StaffMember?
    // For a change to the person or their links: one change at a time per person.
    fun lock(id: Long): StaffMember?
    fun findBySociety(societyId: Long): List<StaffMember>
    fun findByIds(ids: Collection<Long>): List<StaffMember>
    fun findByPhone(societyId: Long, phone: String): StaffMember?
    fun existsByCode(societyId: Long, code: String): Boolean
    fun findByCode(societyId: Long, code: String): StaffMember?
}

interface StaffMemberJpaRepository : JpaRepository<StaffMember, Long> {
    fun findBySocietyIdOrderByNameAsc(societyId: Long): List<StaffMember>

    fun findBySocietyIdAndPhone(societyId: Long, phone: String): StaffMember?

    fun existsBySocietyIdAndEntryCode(societyId: Long, entryCode: String): Boolean

    fun findBySocietyIdAndEntryCode(societyId: Long, entryCode: String): StaffMember?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM StaffMember s WHERE s.id = :id")
    fun findLocked(id: Long): StaffMember?
}

@Repository
class StaffMemberRepositoryImpl(private val jpa: StaffMemberJpaRepository) : StaffMemberRepository {
    override fun save(staff: StaffMember): StaffMember = jpa.saveAndFlush(staff)

    override fun findById(id: Long): StaffMember? = jpa.findById(id).orElse(null)

    override fun lock(id: Long): StaffMember? = jpa.findLocked(id)

    override fun findBySociety(societyId: Long): List<StaffMember> = jpa.findBySocietyIdOrderByNameAsc(societyId)

    override fun findByIds(ids: Collection<Long>): List<StaffMember> = if (ids.isEmpty()) emptyList() else jpa.findAllById(ids)

    override fun findByPhone(societyId: Long, phone: String): StaffMember? = jpa.findBySocietyIdAndPhone(societyId, phone)

    override fun existsByCode(societyId: Long, code: String): Boolean = jpa.existsBySocietyIdAndEntryCode(societyId, code)

    override fun findByCode(societyId: Long, code: String): StaffMember? = jpa.findBySocietyIdAndEntryCode(societyId, code)
}

interface StaffFlatLinkRepository {
    fun save(link: StaffFlatLink): StaffFlatLink
    // Oldest first, ended ones included.
    fun findByStaff(staffId: Long): List<StaffFlatLink>
    fun findByStaffIds(staffIds: Collection<Long>): List<StaffFlatLink>
    fun findByFlat(flatId: Long): List<StaffFlatLink>
    fun findActive(staffId: Long, flatId: Long): StaffFlatLink?
    fun countActiveByFlat(flatId: Long): Long
}

interface StaffFlatLinkJpaRepository : JpaRepository<StaffFlatLink, Long> {
    fun findByStaffIdOrderByIdAsc(staffId: Long): List<StaffFlatLink>

    fun findByStaffIdInOrderByIdAsc(staffIds: Collection<Long>): List<StaffFlatLink>

    fun findByFlatIdOrderByIdAsc(flatId: Long): List<StaffFlatLink>

    fun findByStaffIdAndFlatIdAndEndedOnIsNull(staffId: Long, flatId: Long): StaffFlatLink?

    fun countByFlatIdAndEndedOnIsNull(flatId: Long): Long
}

@Repository
class StaffFlatLinkRepositoryImpl(private val jpa: StaffFlatLinkJpaRepository) : StaffFlatLinkRepository {
    override fun save(link: StaffFlatLink): StaffFlatLink = jpa.saveAndFlush(link)

    override fun findByStaff(staffId: Long): List<StaffFlatLink> = jpa.findByStaffIdOrderByIdAsc(staffId)

    override fun findByStaffIds(staffIds: Collection<Long>): List<StaffFlatLink> =
        if (staffIds.isEmpty()) emptyList() else jpa.findByStaffIdInOrderByIdAsc(staffIds)

    override fun findByFlat(flatId: Long): List<StaffFlatLink> = jpa.findByFlatIdOrderByIdAsc(flatId)

    override fun findActive(staffId: Long, flatId: Long): StaffFlatLink? = jpa.findByStaffIdAndFlatIdAndEndedOnIsNull(staffId, flatId)

    override fun countActiveByFlat(flatId: Long): Long = jpa.countByFlatIdAndEndedOnIsNull(flatId)
}

interface StaffBlockEventRepository {
    fun save(event: StaffBlockEvent): StaffBlockEvent
    // Oldest first.
    fun findByStaff(staffId: Long): List<StaffBlockEvent>
}

interface StaffBlockEventJpaRepository : JpaRepository<StaffBlockEvent, Long> {
    fun findByStaffIdOrderByAtAscIdAsc(staffId: Long): List<StaffBlockEvent>
}

@Repository
class StaffBlockEventRepositoryImpl(private val jpa: StaffBlockEventJpaRepository) : StaffBlockEventRepository {
    override fun save(event: StaffBlockEvent): StaffBlockEvent = jpa.save(event)

    override fun findByStaff(staffId: Long): List<StaffBlockEvent> = jpa.findByStaffIdOrderByAtAscIdAsc(staffId)
}
