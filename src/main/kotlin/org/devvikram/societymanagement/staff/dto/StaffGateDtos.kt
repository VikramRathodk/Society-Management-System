package org.devvikram.societymanagement.staff.dto

import org.devvikram.societymanagement.staff.model.StaffEntry
import org.devvikram.societymanagement.staff.model.StaffKind
import org.devvikram.societymanagement.staff.model.StaffMember
import org.devvikram.societymanagement.staff.model.StaffType
import org.devvikram.societymanagement.staff.service.AttendanceRow
import java.time.Instant
import java.time.LocalDate

// What the guard's screen shows for a person: the gate view of them, whether they may come in (and why
// not), and whether they are inside.
data class GateResponse(
    val staff: StaffResponse,
    val allowed: Boolean,
    val refusal: String?,
    val inside: Boolean,
    val entryId: Long?,
    val inAt: Instant?,
)

data class StaffRef(val id: Long, val name: String, val staffType: StaffType, val kind: StaffKind)

data class EntryResponse(
    val id: Long,
    val staff: StaffRef,
    val inAt: Instant,
    val inBy: PersonRef,
    val outAt: Instant?,
    // Null for an automatic check-out.
    val outBy: PersonRef?,
    val autoCheckout: Boolean,
    val minutes: Long?,
) {
    companion object {
        fun from(entry: StaffEntry, staff: StaffMember, names: Map<Long, String>) = EntryResponse(
            id = entry.id!!,
            staff = StaffRef(staff.id!!, staff.name, staff.staffType, staff.kind),
            inAt = entry.inAt,
            inBy = PersonRef(entry.inBy, names[entry.inBy] ?: "Someone"),
            outAt = entry.outAt,
            outBy = entry.outBy?.let { PersonRef(it, names[it] ?: "Someone") },
            autoCheckout = entry.autoCheckout,
            minutes = entry.outAt?.let { java.time.Duration.between(entry.inAt, it).toMinutes() },
        )
    }
}

data class AttendanceResponse(
    val staff: StaffRef,
    val daysPresent: Int,
    val minutes: Long,
    val visits: Int,
    val days: List<LocalDate>,
) {
    companion object {
        fun from(row: AttendanceRow) = AttendanceResponse(
            StaffRef(row.staff.id!!, row.staff.name, row.staff.staffType, row.staff.kind),
            row.daysPresent, row.minutes, row.visits, row.days,
        )
    }
}
