package org.devvikram.societymanagement.reporting.dto

import org.devvikram.societymanagement.complaint.model.ComplaintCategory
import org.devvikram.societymanagement.maintenance.model.PaymentMethod
import org.devvikram.societymanagement.parking.model.VehicleType
import java.math.BigDecimal
import java.time.LocalDate

// Stats for charts. Months are "yyyy-MM", days ISO dates, both in the societies' time zone. Every month
// or day in the range is present (zeros when nothing happened), oldest first.

data class MaintenanceStatsResponse(
    val from: String,
    val to: String,
    val months: List<MaintenanceMonthResponse>,
    // Open bills now by days past their due date: not-due, 1-30, 31-60, 61-90, 90+.
    val ageing: List<AgeingResponse>,
)

data class MaintenanceMonthResponse(
    val month: String,
    val billed: BigDecimal,
    val collected: BigDecimal,
    val byMethod: Map<PaymentMethod, BigDecimal>,
)

data class AgeingResponse(val bucket: String, val amount: BigDecimal, val flats: Long)

data class FinanceStatsResponse(
    val from: String,
    val to: String,
    val months: List<FinanceMonthResponse>,
    // Expense accounts over the whole range, largest first: the top ones, then the rest as "Other"
    // (accountId null).
    val expensesByAccount: List<ExpenseResponse>,
)

data class FinanceMonthResponse(val month: String, val income: BigDecimal, val expenditure: BigDecimal) {
    val surplus: BigDecimal get() = income - expenditure
}

data class ExpenseResponse(val accountId: Long?, val name: String, val amount: BigDecimal)

data class ComplaintStatsResponse(
    val from: String,
    val to: String,
    val months: List<ComplaintMonthResponse>,
    // Open and in-progress complaints now.
    val unresolvedByCategory: Map<ComplaintCategory, Long>,
)

data class ComplaintMonthResponse(val month: String, val opened: Long, val resolved: Long)

data class VisitorStatsResponse(val from: LocalDate, val to: LocalDate, val days: List<VisitorDayResponse>)

data class VisitorDayResponse(val date: LocalDate, val logged: Long, val entered: Long, val rejected: Long)

data class StaffStatsResponse(val from: LocalDate, val to: LocalDate, val days: List<StaffDayResponse>)

data class StaffDayResponse(val date: LocalDate, val present: Long)

data class ParkingStatsResponse(
    val resident: List<SlotOccupancyResponse>,
    val visitorSlots: Long,
    val visitorSlotsInUse: Long,
)

data class SlotOccupancyResponse(val vehicleType: VehicleType, val slots: Long, val allotted: Long, val free: Long, val waiting: Long)
