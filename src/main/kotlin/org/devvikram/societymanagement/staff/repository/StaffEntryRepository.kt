package org.devvikram.societymanagement.staff.repository

import org.devvikram.societymanagement.staff.model.StaffEntry
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import java.time.Instant

interface StaffEntryRepository {
    fun save(entry: StaffEntry): StaffEntry
    fun findOpen(staffId: Long): StaffEntry?
    // Oldest first.
    fun findOpenBySociety(societyId: Long): List<StaffEntry>
    // Every society's open entries, for the end-of-day job.
    fun findAllOpen(): List<StaffEntry>
    // Entries that began in [from, to), oldest first; staffIds null means everyone.
    fun findInRange(societyId: Long, from: Instant, to: Instant, staffIds: Collection<Long>?): List<StaffEntry>
}

interface StaffEntryJpaRepository : JpaRepository<StaffEntry, Long> {
    fun findByStaffIdAndOutAtIsNull(staffId: Long): StaffEntry?

    fun findBySocietyIdAndOutAtIsNullOrderByInAtAsc(societyId: Long): List<StaffEntry>

    fun findByOutAtIsNullOrderByInAtAsc(): List<StaffEntry>

    @Query(
        "SELECT e FROM StaffEntry e WHERE e.societyId = :societyId AND e.inAt >= :from AND e.inAt < :to " +
            "ORDER BY e.inAt, e.id"
    )
    fun findInRange(societyId: Long, from: Instant, to: Instant): List<StaffEntry>

    @Query(
        "SELECT e FROM StaffEntry e WHERE e.societyId = :societyId AND e.inAt >= :from AND e.inAt < :to " +
            "AND e.staffId IN :staffIds ORDER BY e.inAt, e.id"
    )
    fun findInRangeFor(societyId: Long, from: Instant, to: Instant, staffIds: Collection<Long>): List<StaffEntry>
}

@Repository
class StaffEntryRepositoryImpl(private val jpa: StaffEntryJpaRepository) : StaffEntryRepository {
    override fun save(entry: StaffEntry): StaffEntry = jpa.saveAndFlush(entry)

    override fun findOpen(staffId: Long): StaffEntry? = jpa.findByStaffIdAndOutAtIsNull(staffId)

    override fun findOpenBySociety(societyId: Long): List<StaffEntry> = jpa.findBySocietyIdAndOutAtIsNullOrderByInAtAsc(societyId)

    override fun findAllOpen(): List<StaffEntry> = jpa.findByOutAtIsNullOrderByInAtAsc()

    override fun findInRange(societyId: Long, from: Instant, to: Instant, staffIds: Collection<Long>?): List<StaffEntry> = when {
        staffIds == null -> jpa.findInRange(societyId, from, to)
        staffIds.isEmpty() -> emptyList()
        else -> jpa.findInRangeFor(societyId, from, to, staffIds)
    }
}
