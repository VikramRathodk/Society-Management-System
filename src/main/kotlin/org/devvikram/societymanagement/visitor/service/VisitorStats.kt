package org.devvikram.societymanagement.visitor.service

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.visitor.model.VisitorStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class VisitorDayCounts(val logged: Map<LocalDate, Long>, val entered: Map<LocalDate, Long>, val rejected: Map<LocalDate, Long>)

// Series for the Stats page (reporting), the whole society; the caller checks VISITOR.HISTORY.VIEW
// society-wide. Days are local days in `zone`; [from, to) bounds the instants.
@Service
@Transactional(readOnly = true)
class VisitorStats(private val entityManager: EntityManager) {

    fun byDay(societyId: Long, from: Instant, to: Instant, zone: ZoneId): VisitorDayCounts = VisitorDayCounts(
        logged = instants("e.loggedAt", societyId, from, to).byDay(zone),
        entered = instants("e.enteredAt", societyId, from, to).byDay(zone),
        rejected = instants("e.respondedAt", societyId, from, to, VisitorStatus.REJECTED).byDay(zone),
    )

    private fun instants(field: String, societyId: Long, from: Instant, to: Instant, status: VisitorStatus? = null): List<Instant> {
        val statusFilter = if (status != null) " and e.status = :status" else ""
        val query = entityManager.createQuery(
            "select $field from VisitorEntry e where e.society.id = :s and $field >= :from and $field < :to$statusFilter",
            Instant::class.java,
        )
            .setParameter("s", societyId).setParameter("from", from).setParameter("to", to)
        status?.let { query.setParameter("status", it) }
        return query.resultList
    }

    private fun List<Instant>.byDay(zone: ZoneId): Map<LocalDate, Long> =
        groupingBy { it.atZone(zone).toLocalDate() }.eachCount().mapValues { it.value.toLong() }
}
