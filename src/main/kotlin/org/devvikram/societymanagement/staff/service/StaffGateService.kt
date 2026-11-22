package org.devvikram.societymanagement.staff.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.staff.model.StaffEntry
import org.devvikram.societymanagement.staff.model.StaffFlatLink
import org.devvikram.societymanagement.staff.model.StaffKind
import org.devvikram.societymanagement.staff.model.StaffMember
import org.devvikram.societymanagement.staff.model.StaffStatus
import org.devvikram.societymanagement.staff.repository.StaffEntryRepository
import org.devvikram.societymanagement.staff.repository.StaffFlatLinkRepository
import org.devvikram.societymanagement.staff.repository.StaffMemberRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// A person as the gate sees them: their active links, whether they are inside, and why they may not
// come in (null = they may).
data class GateCard(
    val staff: StaffMember,
    val activeLinks: List<StaffFlatLink>,
    val openEntry: StaffEntry?,
    val refusal: String?,
)

// One person's month: days with at least one check-in, and hours from completed visits.
data class AttendanceRow(
    val staff: StaffMember,
    val daysPresent: Int,
    val minutes: Long,
    val visits: Int,
    val days: List<LocalDate>,
)

// The gate: lookup by code, QR or name, check-in and out with pushes to the flats that want them, who is
// inside, the log, monthly attendance and the end-of-day check-out.
@Service
class StaffGateService(
    private val staffRepository: StaffMemberRepository,
    private val linkRepository: StaffFlatLinkRepository,
    private val entryRepository: StaffEntryRepository,
    private val settings: SocietySettingsService,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) {
    private val code = Regex("[0-9]{6}")
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    fun today(): LocalDate = LocalDate.now(clock.withZone(zone))

    // ---- Lookup ----

    // By the 6-digit code or the card's QR text ("STAFF:<societyId>:<code>"), or by name or phone (at
    // least 2 characters, at most 20 people).
    fun lookup(societyId: Long, codeOrQr: String?, query: String?): List<GateCard> {
        val raw = codeOrQr?.trim()?.ifEmpty { null }
        val people = when {
            raw != null -> listOfNotNull(byCode(societyId, raw))
            query != null -> search(societyId, query)
            else -> throw IllegalArgumentException("Give a code or a name to search for")
        }
        val links = linkRepository.findByStaffIds(people.map { it.id!! }).filter { it.active }.groupBy { it.staffId }
        val today = today()
        return people.map { s ->
            val active = links[s.id].orEmpty()
            GateCard(s, active, entryRepository.findOpen(s.id!!), refusal(s, active, today))
        }
    }

    // Why the person may not come in today, or null.
    fun refusal(staff: StaffMember, activeLinks: List<StaffFlatLink>, today: LocalDate = today()): String? = when {
        staff.blocked -> "Blocked by the committee, do not allow: ${staff.blockReason}"
        staff.status == StaffStatus.REJECTED -> "Not verified: the committee rejected them (${staff.rejectionReason})"
        staff.status == StaffStatus.PENDING -> "Not verified yet: the committee has to check their ID first"
        staff.leftOn != null && staff.leftOn!!.isBefore(today) -> "No longer works in the society (left on ${staff.leftOn})"
        staff.kind == StaffKind.DOMESTIC && activeLinks.isEmpty() -> "Doesn't work for any flat at the moment"
        else -> null
    }

    // ---- In and out ----

    @Transactional
    fun checkIn(staffId: Long, guardId: Long): GateCard {
        val staff = lock(staffId)
        val active = linkRepository.findByStaff(staffId).filter { it.active }
        refusal(staff, active)?.let { throw ConflictException(it) }
        entryRepository.findOpen(staffId)?.let {
            throw ConflictException("${staff.name} is already inside since ${timeOf(it.inAt)}")
        }
        val now = clock.instant()
        val entry = entryRepository.save(StaffEntry(staffId, staff.societyId, now, guardId))
        events.publishEvent(StaffMoved(staffId, staff.name, notified(active), arrived = true, time = timeOf(now)))
        return GateCard(staff, active, entry, null)
    }

    // Always allowed for someone inside, blocked or not.
    @Transactional
    fun checkOut(staffId: Long, guardId: Long): GateCard {
        val staff = lock(staffId)
        val active = linkRepository.findByStaff(staffId).filter { it.active }
        val entry = entryRepository.findOpen(staffId) ?: throw ConflictException("${staff.name} is not checked in")
        val now = clock.instant()
        entry.outAt = now
        entry.outBy = guardId
        entryRepository.save(entry)
        events.publishEvent(StaffMoved(staffId, staff.name, notified(active), arrived = false, time = timeOf(now)))
        return GateCard(staff, active, null, refusal(staff, active))
    }

    // Who is inside now, longest first.
    fun inside(societyId: Long): List<GateCard> {
        val entries = entryRepository.findOpenBySociety(societyId)
        val people = staffRepository.findByIds(entries.map { it.staffId }).associateBy { it.id!! }
        val links = linkRepository.findByStaffIds(people.keys).filter { it.active }.groupBy { it.staffId }
        val today = today()
        return entries.map { e ->
            val s = people.getValue(e.staffId)
            GateCard(s, links[s.id].orEmpty(), e, refusal(s, links[s.id].orEmpty(), today))
        }
    }

    // ---- End of day ----

    // Closes open entries whose society's check-out time has passed since they began, at that time, and
    // marks them. Societies with the time empty keep theirs open. Returns how many were closed.
    @Transactional
    fun autoCheckout(now: Instant): Int {
        val bySociety = entryRepository.findAllOpen().groupBy { it.societyId }
        var closed = 0
        for ((societyId, entries) in bySociety) {
            val time = settings.text(societyId, SocietySettingKeys.STAFF_AUTO_CHECKOUT_TIME).ifEmpty { null }
                ?.let { LocalTime.parse(it) } ?: continue
            for (entry in entries) {
                val cutoff = cutoffFor(entry.inAt, time)
                if (now.isBefore(cutoff)) continue
                entry.outAt = cutoff
                entry.autoCheckout = true
                entryRepository.save(entry)
                closed++
            }
        }
        return closed
    }

    // The first check-out time after the check-in: that day's, or the next day's when they came later.
    private fun cutoffFor(inAt: Instant, time: LocalTime): Instant {
        val local = inAt.atZone(zone)
        val sameDay = local.toLocalDate().atTime(time).atZone(zone).toInstant()
        return if (sameDay.isAfter(inAt)) sameDay else local.toLocalDate().plusDays(1).atTime(time).atZone(zone).toInstant()
    }

    // ---- Log and attendance ----

    // Entries that began in [from, to). A flat sees its staff's visits only while they worked for it.
    fun entries(societyId: Long, from: Instant, to: Instant, staffId: Long?, flatId: Long?): List<StaffEntry> {
        if (flatId == null) return entryRepository.findInRange(societyId, from, to, staffId?.let { setOf(it) })
        val links = linkRepository.findByFlat(flatId).filter { staffId == null || it.staffId == staffId }
        val entries = entryRepository.findInRange(societyId, from, to, links.map { it.staffId }.toSet())
        return entries.filter { e ->
            val day = e.inAt.atZone(zone).toLocalDate()
            links.any { it.staffId == e.staffId && !day.isBefore(it.startedOn) && (it.endedOn == null || !day.isAfter(it.endedOn)) }
        }
    }

    // A month per person, by name. For a flat: everyone who worked for it during the month, with zeros
    // for those who never came. For the society: everyone verified, plus anyone with a visit.
    fun attendance(societyId: Long, month: YearMonth, flatId: Long?): List<AttendanceRow> {
        val from = month.atDay(1).atStartOfDay(zone).toInstant()
        val to = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
        val entries = entries(societyId, from, to, null, flatId)
        val people = if (flatId != null) {
            val ids = linkRepository.findByFlat(flatId)
                .filter { !it.startedOn.isAfter(month.atEndOfMonth()) && (it.endedOn == null || !it.endedOn!!.isBefore(month.atDay(1))) }
                .map { it.staffId } + entries.map { it.staffId }
            staffRepository.findByIds(ids.toSet())
        } else {
            val visited = entries.map { it.staffId }.toSet()
            staffRepository.findBySociety(societyId).filter { it.status == StaffStatus.VERIFIED || it.id in visited }
        }
        val now = clock.instant()
        val byStaff = entries.groupBy { it.staffId }
        return people.sortedBy { it.name.lowercase() }.map { s ->
            val visits = byStaff[s.id].orEmpty()
            val days = visits.map { it.inAt.atZone(zone).toLocalDate() }.distinct().sorted()
            // An open visit counts up to now.
            val minutes = visits.sumOf { Duration.between(it.inAt, it.outAt ?: now).toMinutes().coerceAtLeast(0) }
            AttendanceRow(s, days.size, minutes, visits.size, days)
        }
    }

    fun format(instant: Instant): String = timeOf(instant)

    // ---- Helpers ----

    private fun byCode(societyId: Long, raw: String): StaffMember? {
        val parts = raw.split(':')
        val value = when {
            parts.size == 3 && parts[0].equals("STAFF", ignoreCase = true) -> {
                if (parts[1].toLongOrNull() != societyId) return null
                parts[2]
            }
            else -> raw
        }
        require(code.matches(value)) { "An entry code has 6 digits" }
        return staffRepository.findByCode(societyId, value)
    }

    private fun search(societyId: Long, query: String): List<StaffMember> {
        val clean = query.trim().lowercase()
        require(clean.length >= 2) { "Type at least 2 characters" }
        val digits = clean.filter { it.isDigit() }
        return staffRepository.findBySociety(societyId)
            .filter { s ->
                s.name.lowercase().contains(clean) || (digits.length >= 4 && digits == clean && s.phone.orEmpty().contains(digits))
            }
            .take(20)
    }

    private fun notified(active: List<StaffFlatLink>) = active.filter { it.notify }.map { it.flatId }.toSet()

    private fun timeOf(instant: Instant): String = instant.atZone(zone).format(timeFormat)

    private fun lock(staffId: Long): StaffMember = staffRepository.lock(staffId) ?: throw NoSuchElementException("Staff member $staffId not found")
}
