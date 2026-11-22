package org.devvikram.societymanagement.staff.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.devvikram.societymanagement.staff.model.IdType
import org.devvikram.societymanagement.staff.model.StaffBlockEvent
import org.devvikram.societymanagement.staff.model.StaffFlatLink
import org.devvikram.societymanagement.staff.model.StaffKind
import org.devvikram.societymanagement.staff.model.StaffMember
import org.devvikram.societymanagement.staff.model.StaffStatus
import org.devvikram.societymanagement.staff.model.StaffType
import org.devvikram.societymanagement.staff.service.LinkDetails
import org.devvikram.societymanagement.staff.service.SocietyDetails
import org.springframework.format.annotation.DateTimeFormat
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

// ---- Requests ----

// Multipart form fields for adding help to a flat ("photo" and "idProof" travel as separate parts).
// days: MONDAY,TUESDAY…; times as HH:mm. Nullable so a missing field is a validation error.
data class AddHelpRequest(
    @field:NotBlank val name: String?,
    @field:NotBlank val phone: String?,
    @field:NotNull val staffType: StaffType?,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val work: String? = null,
    val days: List<DayOfWeek>? = null,
    @field:DateTimeFormat(pattern = "HH:mm") val timeFrom: LocalTime? = null,
    @field:DateTimeFormat(pattern = "HH:mm") val timeTo: LocalTime? = null,
    val notify: Boolean? = null,
) {
    fun link() = LinkDetails(work, days.orEmpty(), timeFrom, timeTo, notify)
}

// Linking a registered person, or changing how they work for the flat.
data class LinkRequest(
    val work: String? = null,
    val days: List<DayOfWeek>? = null,
    val timeFrom: LocalTime? = null,
    val timeTo: LocalTime? = null,
    val notify: Boolean? = null,
) {
    fun details() = LinkDetails(work, days.orEmpty(), timeFrom, timeTo, notify)
}

data class SocietyDetailsRequest(
    val designation: String? = null,
    val shiftStart: LocalTime? = null,
    val shiftEnd: LocalTime? = null,
    val monthlySalary: BigDecimal? = null,
    val joinedOn: LocalDate? = null,
    val leftOn: LocalDate? = null,
    val userId: Long? = null,
) {
    fun details() = SocietyDetails(designation, shiftStart, shiftEnd, monthlySalary, joinedOn, leftOn, userId)
}

data class AddSocietyStaffRequest(
    @field:NotBlank val name: String?,
    @field:NotBlank val phone: String?,
    @field:NotNull val staffType: StaffType?,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val designation: String? = null,
    val shiftStart: LocalTime? = null,
    val shiftEnd: LocalTime? = null,
    val monthlySalary: BigDecimal? = null,
    val joinedOn: LocalDate? = null,
    val leftOn: LocalDate? = null,
    val userId: Long? = null,
) {
    fun details() = SocietyDetails(designation, shiftStart, shiftEnd, monthlySalary, joinedOn, leftOn, userId)
}

// null leaves a field unchanged; society replaces all employment details (society staff, secretary).
data class UpdateStaffRequest(
    val name: String? = null,
    val phone: String? = null,
    val staffType: StaffType? = null,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val society: SocietyDetailsRequest? = null,
)

data class ReasonRequest(@field:NotBlank val reason: String?)

data class OptionalReasonRequest(val reason: String? = null)

// ---- Responses ----

// What the caller may see of a person:
//  FULL — the committee (and the secretary for society staff): everything except the salary, which only
//         the secretary and above see;
//  FLAT — a resident of a flat they work or worked for: phone and entry code, only that flat's links;
//  GATE — guards: name, type, status and the flats they serve; never phone, ID, code or salary.
enum class StaffView { FULL, FLAT, GATE }

data class PersonRef(val id: Long, val name: String)

data class LinkResponse(
    val id: Long,
    val flatId: Long,
    val flat: String,
    val work: String?,
    val days: List<DayOfWeek>,
    val timeFrom: LocalTime?,
    val timeTo: LocalTime?,
    val active: Boolean,
    // Not shown at the gate.
    val notify: Boolean?,
    val startedOn: LocalDate?,
    val endedOn: LocalDate?,
    val addedBy: PersonRef?,
) {
    companion object {
        fun from(link: StaffFlatLink, labels: Map<Long, String>, names: Map<Long, String>, gate: Boolean) = LinkResponse(
            id = link.id!!,
            flatId = link.flatId,
            flat = labels[link.flatId] ?: "",
            work = link.work,
            days = link.dayList,
            timeFrom = link.timeFrom,
            timeTo = link.timeTo,
            active = link.active,
            notify = link.notify.takeUnless { gate },
            startedOn = link.startedOn.takeUnless { gate },
            endedOn = link.endedOn.takeUnless { gate },
            addedBy = if (gate) null else PersonRef(link.addedBy, names[link.addedBy] ?: "Someone"),
        )
    }
}

data class SocietyStaffResponse(
    val designation: String?,
    val shiftStart: LocalTime?,
    val shiftEnd: LocalTime?,
    val joinedOn: LocalDate?,
    val leftOn: LocalDate?,
    val userId: Long?,
    // The secretary and above only.
    val monthlySalary: BigDecimal?,
)

data class BlockEventResponse(val blocked: Boolean, val reason: String?, val by: PersonRef, val at: Instant)

data class StaffResponse(
    val id: Long,
    val societyId: Long,
    val kind: StaffKind,
    val name: String,
    val staffType: StaffType,
    val status: StaffStatus,
    val blocked: Boolean,
    val blockReason: String?,
    // Relative path to GET the photo, or null.
    val photoUrl: String?,
    val links: List<LinkResponse>,
    val view: StaffView,
    // FULL and FLAT.
    val phone: String?,
    val entryCode: String?,
    val rejectionReason: String?,
    // FULL only.
    val idType: IdType?,
    val idLast4: String?,
    val idProofUrl: String?,
    val society: SocietyStaffResponse?,
    val createdBy: PersonRef?,
    val createdAt: Instant?,
    val verifiedBy: PersonRef?,
    val verifiedAt: Instant?,
    val blockedBy: PersonRef?,
    val blockedAt: Instant?,
    // FULL, on a single person's page.
    val blockHistory: List<BlockEventResponse>?,
) {
    companion object {
        // links: already narrowed to what the view may see.
        fun from(
            staff: StaffMember,
            links: List<StaffFlatLink>,
            view: StaffView,
            labels: Map<Long, String>,
            names: Map<Long, String>,
            seesSalary: Boolean = false,
            history: List<StaffBlockEvent>? = null,
        ): StaffResponse {
            val full = view == StaffView.FULL
            val personal = view != StaffView.GATE
            fun ref(id: Long?) = id?.let { PersonRef(it, names[it] ?: "Someone") }
            return StaffResponse(
                id = staff.id!!,
                societyId = staff.societyId,
                kind = staff.kind,
                name = staff.name,
                staffType = staff.staffType,
                status = staff.status,
                blocked = staff.blocked,
                blockReason = staff.blockReason,
                photoUrl = staff.photoKey?.let { "/api/staff/${staff.id}/photo" },
                links = links.map { LinkResponse.from(it, labels, names, gate = view == StaffView.GATE) },
                view = view,
                phone = staff.phone.takeIf { personal },
                entryCode = staff.entryCode.takeIf { personal },
                rejectionReason = staff.rejectionReason.takeIf { personal },
                idType = staff.idType.takeIf { full },
                idLast4 = staff.idLast4.takeIf { full },
                idProofUrl = staff.idProofKey?.takeIf { full }?.let { "/api/staff/${staff.id}/id-proof" },
                society = if (staff.kind == StaffKind.SOCIETY && full) {
                    SocietyStaffResponse(
                        staff.designation, staff.shiftStart, staff.shiftEnd, staff.joinedOn, staff.leftOn, staff.userId,
                        staff.monthlySalary.takeIf { seesSalary },
                    )
                } else null,
                createdBy = ref(staff.createdBy).takeIf { full },
                createdAt = staff.createdAt.takeIf { full },
                verifiedBy = ref(staff.verifiedBy).takeIf { full },
                verifiedAt = staff.verifiedAt.takeIf { full },
                blockedBy = ref(staff.blockedBy).takeIf { full },
                blockedAt = staff.blockedAt.takeIf { full },
                blockHistory = history?.takeIf { full }?.map { BlockEventResponse(it.blocked, it.reason, PersonRef(it.byUser, names[it.byUser] ?: "Someone"), it.at) },
            )
        }
    }
}

// What a resident sees when the phone they type is already registered: enough to recognise the person,
// never the other flats.
data class StaffLookupResponse(
    val id: Long,
    val name: String,
    val staffType: StaffType,
    val photoUrl: String?,
    val verified: Boolean,
    val blocked: Boolean,
    // Already works for the flat asked about.
    val linkedToFlat: Boolean,
)

// The printable ID card. qrPayload is what the gate scans: "STAFF:<societyId>:<entry code>".
data class StaffCardResponse(
    val id: Long,
    val name: String,
    val staffType: StaffType,
    val kind: StaffKind,
    val designation: String?,
    val societyName: String,
    val entryCode: String,
    val qrPayload: String,
    val photoUrl: String?,
    val status: StaffStatus,
    val blocked: Boolean,
    val flats: List<String>,
)
