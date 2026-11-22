package org.devvikram.societymanagement.staff.controller

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.common.export.Csv
import org.devvikram.societymanagement.common.export.ReportRange
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.staff.dto.AttendanceResponse
import org.devvikram.societymanagement.staff.dto.EntryResponse
import org.devvikram.societymanagement.staff.dto.GateResponse
import org.devvikram.societymanagement.staff.dto.StaffResponse
import org.devvikram.societymanagement.staff.dto.StaffView
import org.devvikram.societymanagement.staff.service.GateCard
import org.devvikram.societymanagement.staff.service.StaffGateService
import org.devvikram.societymanagement.staff.service.StaffService
import org.springframework.beans.factory.annotation.Value
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeParseException

// The gate and the log (all within one society):
//  - GUARD and above look people up by code, QR or name and see who is inside (STAFF.ENTRY.VIEW), and
//    check them in and out (STAFF.ENTRY.CREATE); the person is shown in the gate view;
//  - COMMITTEE and above see every entry and everyone's attendance (STAFF.DIRECTORY.VIEW) and export it
//    (STAFF.ATTENDANCE.EXPORT);
//  - residents see the entries and attendance of their own flat's staff (STAFF.MEMBER.VIEW on the flat),
//    only for the time each person worked for them.
@RestController
class StaffGateController(
    private val gateService: StaffGateService,
    private val staffService: StaffService,
    private val flatService: FlatService,
    private val accessService: AccessService,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) {
    // ---- Gate ----

    // code: the 6 digits or the card's QR text; q: part of a name, or 4+ digits of a phone number.
    @GetMapping("/api/societies/{societyId}/staff/gate")
    @RequiresPermission(Permissions.STAFF_ENTRY_VIEW)
    fun lookup(
        @PathVariable societyId: Long,
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) q: String?,
    ): List<GateResponse> {
        requireSocietyWide(Permissions.STAFF_ENTRY_VIEW, societyId)
        return respond(gateService.lookup(societyId, code, q))
    }

    @GetMapping("/api/societies/{societyId}/staff/inside")
    @RequiresPermission(Permissions.STAFF_ENTRY_VIEW)
    fun inside(@PathVariable societyId: Long): List<GateResponse> {
        requireSocietyWide(Permissions.STAFF_ENTRY_VIEW, societyId)
        return respond(gateService.inside(societyId))
    }

    // 409 with the reason when they may not come in, or are already inside.
    @PostMapping("/api/staff/{id}/check-in")
    @RequiresPermission(Permissions.STAFF_ENTRY_CREATE)
    fun checkIn(@PathVariable id: Long): GateResponse {
        val access = requireSocietyWide(Permissions.STAFF_ENTRY_CREATE, staffService.societyOf(id))
        return respond(listOf(gateService.checkIn(id, access.userId))).single()
    }

    @PostMapping("/api/staff/{id}/check-out")
    @RequiresPermission(Permissions.STAFF_ENTRY_CREATE)
    fun checkOut(@PathVariable id: Long): GateResponse {
        val access = requireSocietyWide(Permissions.STAFF_ENTRY_CREATE, staffService.societyOf(id))
        return respond(listOf(gateService.checkOut(id, access.userId))).single()
    }

    // ---- Log ----

    // Entries that began between from and to (local days, inclusive), oldest first. Residents give their
    // flatId; the committee may narrow by flat or person.
    @GetMapping("/api/societies/{societyId}/staff/entries")
    fun entries(
        @PathVariable societyId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate,
        @RequestParam(required = false) staffId: Long?,
        @RequestParam(required = false) flatId: Long?,
    ): List<EntryResponse> {
        requireLogAccess(societyId, flatId)
        val range = ReportRange.of(from, to, zone)
        val entries = gateService.entries(societyId, range.start, range.endExclusive, staffId, flatId)
        ReportRange.requireWithinLimit(entries.size)
        val people = staffService.peopleByIds(entries.map { it.staffId })
        val names = staffService.names(entries.flatMap { listOfNotNull(it.inBy, it.outBy) })
        return entries.map { EntryResponse.from(it, people.getValue(it.staffId), names) }
    }

    // month: 2026-11. Days present and hours per person.
    @GetMapping("/api/societies/{societyId}/staff/attendance")
    fun attendance(
        @PathVariable societyId: Long,
        @RequestParam month: String,
        @RequestParam(required = false) flatId: Long?,
    ): List<AttendanceResponse> {
        requireLogAccess(societyId, flatId)
        return gateService.attendance(societyId, parseMonth(month), flatId).map(AttendanceResponse::from)
    }

    @GetMapping("/api/societies/{societyId}/staff/attendance/export")
    @RequiresPermission(Permissions.STAFF_ATTENDANCE_EXPORT)
    fun exportAttendance(
        @PathVariable societyId: Long,
        @RequestParam month: String,
        @RequestParam(required = false) flatId: Long?,
    ): ResponseEntity<ByteArray> {
        requireSocietyWide(Permissions.STAFF_ATTENDANCE_EXPORT, societyId)
        flatId?.let { requireFlatOf(societyId, it) }
        val parsed = parseMonth(month)
        val rows = gateService.attendance(societyId, parsed, flatId)
        val csv = Csv.write(
            listOf("staff_id", "name", "kind", "type", "days_present", "hours", "visits", "days"),
            rows.map {
                listOf(
                    it.staff.id, it.staff.name, it.staff.kind, it.staff.staffType, it.daysPresent,
                    String.format(java.util.Locale.ROOT, "%.2f", it.minutes / 60.0), it.visits, it.days.joinToString(" ") { d -> d.dayOfMonth.toString() },
                )
            },
        )
        val suffix = flatId?.let { "-flat-$it" }.orEmpty()
        return Csv.download("staff-attendance-$societyId-$parsed$suffix.csv", csv)
    }

    // ---- Helpers ----

    private fun respond(cards: List<GateCard>): List<GateResponse> {
        val labels = staffService.flatLabels(cards.flatMap { c -> c.activeLinks.map { it.flatId } })
        return cards.map { c ->
            GateResponse(
                staff = StaffResponse.from(c.staff, c.activeLinks, StaffView.GATE, labels, emptyMap()),
                allowed = c.refusal == null && c.openEntry == null,
                refusal = c.refusal,
                inside = c.openEntry != null,
                entryId = c.openEntry?.id,
                inAt = c.openEntry?.inAt,
            )
        }
    }

    // The committee for the whole society; a resident for their own flat (flatId required).
    private fun requireLogAccess(societyId: Long, flatId: Long?) {
        val access = accessService.current()
        flatId?.let { requireFlatOf(societyId, it) }
        if (access.canSocietyWide(Permissions.STAFF_DIRECTORY_VIEW, societyId)) return
        if (flatId != null && access.canOnFlat(Permissions.STAFF_MEMBER_VIEW, societyId, flatId)) return
        throw AccessDeniedException(
            if (flatId == null) "Only the committee sees every entry; give your flat" else "You can only see your own flat's staff"
        )
    }

    private fun requireFlatOf(societyId: Long, flatId: Long) {
        if (flatService.societyIdOf(flatId) != societyId) throw NoSuchElementException("Flat $flatId not found")
    }

    private fun requireSocietyWide(permission: String, societyId: Long): Access {
        val access = accessService.current()
        if (!access.canSocietyWide(permission, societyId)) throw AccessDeniedException("Missing permission: $permission for this society")
        return access
    }

    private fun parseMonth(raw: String): YearMonth = try {
        YearMonth.parse(raw.trim())
    } catch (e: DateTimeParseException) {
        throw IllegalArgumentException("month must look like 2026-11")
    }
}
