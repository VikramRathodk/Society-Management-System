package org.devvikram.societymanagement.reporting.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.complaint.service.ComplaintStats
import org.devvikram.societymanagement.finance.service.FinanceStats
import org.devvikram.societymanagement.maintenance.service.MaintenanceStats
import org.devvikram.societymanagement.parking.service.ParkingStats
import org.devvikram.societymanagement.reporting.dto.AgeingResponse
import org.devvikram.societymanagement.reporting.dto.ComplaintMonthResponse
import org.devvikram.societymanagement.reporting.dto.ComplaintStatsResponse
import org.devvikram.societymanagement.reporting.dto.ExpenseResponse
import org.devvikram.societymanagement.reporting.dto.FinanceMonthResponse
import org.devvikram.societymanagement.reporting.dto.FinanceStatsResponse
import org.devvikram.societymanagement.reporting.dto.MaintenanceMonthResponse
import org.devvikram.societymanagement.reporting.dto.MaintenanceStatsResponse
import org.devvikram.societymanagement.reporting.dto.ParkingStatsResponse
import org.devvikram.societymanagement.reporting.dto.SlotOccupancyResponse
import org.devvikram.societymanagement.reporting.dto.StaffDayResponse
import org.devvikram.societymanagement.reporting.dto.StaffStatsResponse
import org.devvikram.societymanagement.reporting.dto.VisitorDayResponse
import org.devvikram.societymanagement.reporting.dto.VisitorStatsResponse
import org.devvikram.societymanagement.staff.service.StaffStats
import org.devvikram.societymanagement.visitor.service.VisitorStats
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

// The Stats page's series (docs/modules/dashboard.md). Society-wide roles only: each endpoint needs its
// module's permission across the whole society, and a paid module outside the plan answers 402 through
// the subscription gate. Ranges end today (or this month) in the societies' time zone.
@Service
class StatsService(
    private val maintenanceStats: MaintenanceStats,
    private val financeStats: FinanceStats,
    private val complaintStats: ComplaintStats,
    private val visitorStats: VisitorStats,
    private val staffStats: StaffStats,
    private val parkingStats: ParkingStats,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) {

    fun maintenance(access: Access, societyId: Long, months: Int): MaintenanceStatsResponse {
        requireSocietyWide(access, Permissions.MAINTENANCE_BILL_VIEW, societyId)
        val (from, to) = monthRange(months)
        return MaintenanceStatsResponse(
            from = from.toString(),
            to = to.toString(),
            months = maintenanceStats.byMonth(societyId, from, to).map {
                MaintenanceMonthResponse(it.month.toString(), it.billed, it.collected, it.byMethod)
            },
            ageing = maintenanceStats.ageing(societyId, today()).map { AgeingResponse(it.bucket, it.amount, it.flats) },
        )
    }

    fun finance(access: Access, societyId: Long, months: Int): FinanceStatsResponse {
        requireSocietyWide(access, Permissions.FINANCE_REPORT_VIEW, societyId)
        val (from, to) = monthRange(months)
        val expenses = financeStats.expensesByAccount(societyId, from.atDay(1), to.atEndOfMonth())
        val top = expenses.take(TOP_EXPENSES).map { ExpenseResponse(it.accountId, it.name, it.amount) }
        val rest = expenses.drop(TOP_EXPENSES).fold(BigDecimal.ZERO.setScale(2)) { sum, it -> sum + it.amount }
        return FinanceStatsResponse(
            from = from.toString(),
            to = to.toString(),
            months = financeStats.incomeExpenditureByMonth(societyId, from, to).map {
                FinanceMonthResponse(it.month.toString(), it.income, it.expenditure)
            },
            expensesByAccount = if (rest.signum() == 0) top else top + ExpenseResponse(null, "Other", rest),
        )
    }

    fun complaints(access: Access, societyId: Long, months: Int): ComplaintStatsResponse {
        requireSocietyWide(access, Permissions.COMPLAINT_TICKET_VIEW, societyId)
        val (from, to) = monthRange(months)
        val start = startOf(from.atDay(1))
        val end = startOf(to.plusMonths(1).atDay(1))
        val opened = complaintStats.openedByDay(societyId, start, end, zone).byMonth()
        val resolved = complaintStats.resolvedByDay(societyId, start, end, zone).byMonth()
        return ComplaintStatsResponse(
            from = from.toString(),
            to = to.toString(),
            months = monthsBetween(from, to).map { ComplaintMonthResponse(it.toString(), opened[it] ?: 0, resolved[it] ?: 0) },
            unresolvedByCategory = complaintStats.unresolvedByCategory(societyId),
        )
    }

    fun visitors(access: Access, societyId: Long, days: Int): VisitorStatsResponse {
        requireSocietyWide(access, Permissions.VISITOR_HISTORY_VIEW, societyId)
        val (from, to) = dayRange(days)
        val counts = visitorStats.byDay(societyId, startOf(from), startOf(to.plusDays(1)), zone)
        return VisitorStatsResponse(
            from = from,
            to = to,
            days = daysBetween(from, to).map {
                VisitorDayResponse(it, counts.logged[it] ?: 0, counts.entered[it] ?: 0, counts.rejected[it] ?: 0)
            },
        )
    }

    fun staff(access: Access, societyId: Long, days: Int): StaffStatsResponse {
        requireSocietyWide(access, Permissions.STAFF_DIRECTORY_VIEW, societyId)
        val (from, to) = dayRange(days)
        val present = staffStats.presentByDay(societyId, startOf(from), startOf(to.plusDays(1)), zone)
        return StaffStatsResponse(from, to, daysBetween(from, to).map { StaffDayResponse(it, present[it] ?: 0) })
    }

    fun parking(access: Access, societyId: Long): ParkingStatsResponse {
        requireSocietyWide(access, Permissions.PARKING_ADMIN_VIEW, societyId)
        val occupancy = parkingStats.occupancy(societyId)
        return ParkingStatsResponse(
            resident = occupancy.resident.map { SlotOccupancyResponse(it.vehicleType, it.slots, it.allotted, it.free, it.waiting) },
            visitorSlots = occupancy.visitorSlots,
            visitorSlotsInUse = occupancy.visitorSlotsInUse,
        )
    }

    // canSocietyWide goes through the subscription gate, so a module outside the plan throws 402 here.
    private fun requireSocietyWide(access: Access, permission: String, societyId: Long) {
        if (!access.canSocietyWide(permission, societyId)) {
            throw AccessDeniedException("Stats need $permission across the whole society")
        }
    }

    private fun today(): LocalDate = LocalDate.now(clock.withZone(zone))

    private fun monthRange(months: Int): Pair<YearMonth, YearMonth> {
        require(months in 1..MAX_MONTHS) { "months must be between 1 and $MAX_MONTHS" }
        val to = YearMonth.from(today())
        return to.minusMonths(months - 1L) to to
    }

    private fun dayRange(days: Int): Pair<LocalDate, LocalDate> {
        require(days in MIN_DAYS..MAX_DAYS) { "days must be between $MIN_DAYS and $MAX_DAYS" }
        val to = today()
        return to.minusDays(days - 1L) to to
    }

    private fun startOf(day: LocalDate): Instant = day.atStartOfDay(zone).toInstant()

    private fun monthsBetween(from: YearMonth, to: YearMonth) =
        generateSequence(from) { it.plusMonths(1) }.takeWhile { !it.isAfter(to) }.toList()

    private fun daysBetween(from: LocalDate, to: LocalDate) =
        generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toList()

    private fun Map<LocalDate, Long>.byMonth(): Map<YearMonth, Long> =
        entries.groupBy({ YearMonth.from(it.key) }, { it.value }).mapValues { (_, counts) -> counts.sum() }

    private companion object {
        const val MAX_MONTHS = 24
        const val MIN_DAYS = 7
        const val MAX_DAYS = 90
        const val TOP_EXPENSES = 8
    }
}
