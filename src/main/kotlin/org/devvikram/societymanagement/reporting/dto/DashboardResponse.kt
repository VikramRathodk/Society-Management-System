package org.devvikram.societymanagement.reporting.dto

import java.math.BigDecimal

// The dashboard's headline numbers for one caller in one society. A null field means the caller may not
// see it, or the society's plan leaves that module out; the web shows only the cards it gets.
data class DashboardResponse(
    val visitors: VisitorCounts?,
    val complaints: ComplaintCounts?,
    val dues: DuesTotals?,
    val users: Long?,
    val wings: Long?,
    val policiesToApprove: Long?,
    val staffToVerify: Long?,
    val staffInside: Long?,
    val vehiclesToApprove: Long?,
    val openParkingReports: Long?,
)

// Same scope as the visitor list: own flat, a guard's view of the gate log, or the whole society.
data class VisitorCounts(val waiting: Long, val inside: Long, val loggedToday: Long)

data class ComplaintCounts(val open: Long, val inProgress: Long)

// Own flat(s) for residents, every flat for society-wide roles.
data class DuesTotals(val outstanding: BigDecimal, val overdue: BigDecimal, val flatsWithDues: Long)
