package org.devvikram.societymanagement.maintenance.service

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.maintenance.model.BillStatus
import org.devvikram.societymanagement.maintenance.model.CycleKind
import org.devvikram.societymanagement.maintenance.model.CycleStatus
import org.devvikram.societymanagement.maintenance.model.PaymentMethod
import org.devvikram.societymanagement.maintenance.model.PaymentStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class MaintenanceMonth(
    val month: YearMonth,
    // Bills of regular cycles whose period starts in the month (cancelled cycles and bills left out).
    val billed: BigDecimal,
    // Recorded (not voided) payments by the date they were paid.
    val collected: BigDecimal,
    val byMethod: Map<PaymentMethod, BigDecimal>,
)

// Unpaid amounts by how long they have been past their due date, as of `today`.
data class AgeingBucket(val bucket: String, val amount: BigDecimal, val flats: Long)

// Series for the Stats page (reporting), society-wide; the caller checks MAINTENANCE.BILL.VIEW.
@Service
@Transactional(readOnly = true)
class MaintenanceStats(private val entityManager: EntityManager) {

    fun byMonth(societyId: Long, from: YearMonth, to: YearMonth): List<MaintenanceMonth> {
        val billed = entityManager.createQuery(
            "select c.periodStart, sum(b.total) from MaintenanceBill b join b.cycle c " +
                "where b.society.id = :s and c.kind = :kind and c.status = :issued and b.status <> :cancelled " +
                "and c.periodStart between :from and :to group by c.periodStart",
            Array<Any>::class.java,
        )
            .setParameter("s", societyId)
            .setParameter("kind", CycleKind.REGULAR)
            .setParameter("issued", CycleStatus.ISSUED)
            .setParameter("cancelled", BillStatus.CANCELLED)
            .setParameter("from", from.atDay(1))
            .setParameter("to", to.atEndOfMonth())
            .resultList
            .groupBy({ YearMonth.from(it[0] as LocalDate) }, { it[1] as BigDecimal })
            .mapValues { (_, amounts) -> amounts.sum() }

        val paid = entityManager.createQuery(
            "select p.paidOn, p.method, sum(p.amount) from MaintenancePayment p " +
                "where p.society.id = :s and p.status = :recorded and p.paidOn between :from and :to " +
                "group by p.paidOn, p.method",
            Array<Any>::class.java,
        )
            .setParameter("s", societyId)
            .setParameter("recorded", PaymentStatus.RECORDED)
            .setParameter("from", from.atDay(1))
            .setParameter("to", to.atEndOfMonth())
            .resultList
            .groupBy { YearMonth.from(it[0] as LocalDate) }

        return generateSequence(from) { it.plusMonths(1) }.takeWhile { !it.isAfter(to) }.map { month ->
            val rows = paid[month].orEmpty()
            val byMethod = rows.groupBy({ it[1] as PaymentMethod }, { it[2] as BigDecimal }).mapValues { (_, a) -> a.sum() }
            MaintenanceMonth(
                month = month,
                billed = (billed[month] ?: ZERO).setScale(2),
                collected = byMethod.values.sum().setScale(2),
                byMethod = byMethod,
            )
        }.toList()
    }

    // Open (unpaid or part-paid) bills of issued cycles, opening balances included. A flat counts once in
    // each bucket it has a bill in.
    fun ageing(societyId: Long, today: LocalDate): List<AgeingBucket> {
        val rows = entityManager.createQuery(
            "select b.flat.id, c.dueDate, b.total - b.amountPaid from MaintenanceBill b join b.cycle c " +
                "where b.society.id = :s and c.status = :issued and b.status in :open",
            Array<Any>::class.java,
        )
            .setParameter("s", societyId)
            .setParameter("issued", CycleStatus.ISSUED)
            .setParameter("open", BillStatus.OPEN)
            .resultList
        val byBucket = rows.groupBy { bucketOf(ChronoUnit.DAYS.between(it[1] as LocalDate, today)) }
        return BUCKETS.map { name ->
            val inBucket = byBucket[name].orEmpty()
            AgeingBucket(
                bucket = name,
                amount = inBucket.map { it[2] as BigDecimal }.sum().setScale(2),
                flats = inBucket.map { it[0] as Long }.distinct().size.toLong(),
            )
        }
    }

    private fun bucketOf(daysPastDue: Long): String = when {
        daysPastDue <= 0 -> NOT_DUE
        daysPastDue <= 30 -> "1-30"
        daysPastDue <= 60 -> "31-60"
        daysPastDue <= 90 -> "61-90"
        else -> "90+"
    }

    private fun Iterable<BigDecimal>.sum(): BigDecimal = fold(ZERO) { total, amount -> total + amount }

    private companion object {
        val ZERO: BigDecimal = BigDecimal.ZERO.setScale(2)
        const val NOT_DUE = "not-due"
        val BUCKETS = listOf(NOT_DUE, "1-30", "31-60", "61-90", "90+")
    }
}
