package org.devvikram.societymanagement.staff.service

import jakarta.persistence.EntityManager
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// Series for the Stats page (reporting); the caller checks STAFF.DIRECTORY.VIEW society-wide.
@Service
@Transactional(readOnly = true)
class StaffStats(private val entityManager: EntityManager) {

    // People who checked in per local day (someone checking in twice in a day counts once).
    fun presentByDay(societyId: Long, from: Instant, to: Instant, zone: ZoneId): Map<LocalDate, Long> =
        entityManager.createQuery(
            "select e.staffId, e.inAt from StaffEntry e where e.societyId = :s and e.inAt >= :from and e.inAt < :to",
            Array<Any>::class.java,
        )
            .setParameter("s", societyId).setParameter("from", from).setParameter("to", to)
            .resultList
            .groupBy({ (it[1] as Instant).atZone(zone).toLocalDate() }, { it[0] as Long })
            .mapValues { (_, staff) -> staff.distinct().size.toLong() }
}
