package org.devvikram.societymanagement.complaint.service

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.complaint.model.ComplaintCategory
import org.devvikram.societymanagement.complaint.model.ComplaintStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// Series for the Stats page (reporting), society-wide; the caller checks COMPLAINT.TICKET.VIEW society-wide.
// Days are local days in `zone`; [from, to) bounds the instants.
@Service
@Transactional(readOnly = true)
class ComplaintStats(private val entityManager: EntityManager) {

    // Complaints raised per day.
    fun openedByDay(societyId: Long, from: Instant, to: Instant, zone: ZoneId): Map<LocalDate, Long> =
        entityManager.createQuery(
            "select c.createdAt from Complaint c where c.society.id = :s and c.createdAt >= :from and c.createdAt < :to",
            Instant::class.java,
        )
            .setParameter("s", societyId).setParameter("from", from).setParameter("to", to)
            .resultList.byDay(zone)

    // Complaints resolved per day: the first time each one moved to RESOLVED (a reopened and re-resolved
    // complaint counts once, on its first resolution).
    fun resolvedByDay(societyId: Long, from: Instant, to: Instant, zone: ZoneId): Map<LocalDate, Long> =
        entityManager.createQuery(
            "select min(a.createdAt) from ComplaintActivity a where a.complaint.society.id = :s and a.toStatus = :resolved " +
                "group by a.complaint.id having min(a.createdAt) >= :from and min(a.createdAt) < :to",
            Instant::class.java,
        )
            .setParameter("s", societyId).setParameter("resolved", ComplaintStatus.RESOLVED)
            .setParameter("from", from).setParameter("to", to)
            .resultList.byDay(zone)

    // Open and in-progress complaints now, per category (every category, zeros included).
    fun unresolvedByCategory(societyId: Long): Map<ComplaintCategory, Long> {
        val counts = entityManager.createQuery(
            "select c.category, count(c) from Complaint c where c.society.id = :s and c.status in :statuses group by c.category",
            Array<Any>::class.java,
        )
            .setParameter("s", societyId)
            .setParameter("statuses", listOf(ComplaintStatus.OPEN, ComplaintStatus.IN_PROGRESS))
            .resultList.associate { it[0] as ComplaintCategory to it[1] as Long }
        return ComplaintCategory.entries.associateWith { counts[it] ?: 0L }
    }

    private fun List<Instant>.byDay(zone: ZoneId): Map<LocalDate, Long> =
        groupingBy { it.atZone(zone).toLocalDate() }.eachCount().mapValues { it.value.toLong() }
}
