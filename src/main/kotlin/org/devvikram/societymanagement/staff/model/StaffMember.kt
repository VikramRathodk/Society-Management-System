package org.devvikram.societymanagement.staff.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

// DOMESTIC help works for flats; SOCIETY staff are employed by the society.
enum class StaffKind { DOMESTIC, SOCIETY }

// Only VERIFIED people may check in. REJECTED keeps the reason; fixing the details asks again.
enum class StaffStatus { PENDING, VERIFIED, REJECTED }

enum class StaffType { MAID, COOK, DRIVER, NANNY, CLEANER, GUARD, HOUSEKEEPING, GARDENER, PLUMBER, ELECTRICIAN, MANAGER, OTHER }

enum class IdType { AADHAAR, PAN, DRIVING_LICENCE, VOTER_ID, PASSPORT, OTHER }

// One person who works in the society, whatever flats they work for. Keyed by phone within the society,
// so a maid working for three flats is one record with three links. ID numbers are never stored whole:
// only the last 4 characters and a scan, which only the committee sees.
@Entity
@Table(name = "staff_member")
class StaffMember(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var kind: StaffKind,

    @Column(nullable = false)
    var name: String,

    var phone: String?,

    @Enumerated(EnumType.STRING)
    @Column(name = "staff_type", nullable = false)
    var staffType: StaffType,

    @Column(name = "entry_code", nullable = false)
    var entryCode: String,

    @Column(name = "created_by")
    var createdBy: Long?,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: StaffStatus = StaffStatus.PENDING

    @Column(name = "rejection_reason")
    var rejectionReason: String? = null

    @Column(name = "verified_at")
    var verifiedAt: Instant? = null

    @Column(name = "verified_by")
    var verifiedBy: Long? = null

    @Column(name = "rejected_at")
    var rejectedAt: Instant? = null

    @Column(name = "rejected_by")
    var rejectedBy: Long? = null

    @Column(nullable = false)
    var blocked: Boolean = false

    @Column(name = "block_reason")
    var blockReason: String? = null

    @Column(name = "blocked_at")
    var blockedAt: Instant? = null

    @Column(name = "blocked_by")
    var blockedBy: Long? = null

    @Column(name = "photo_key")
    var photoKey: String? = null

    @Column(name = "photo_type")
    var photoType: String? = null

    @Enumerated(EnumType.STRING)
    @Column(name = "id_type")
    var idType: IdType? = null

    @Column(name = "id_last4")
    var idLast4: String? = null

    @Column(name = "id_proof_key")
    var idProofKey: String? = null

    @Column(name = "id_proof_name")
    var idProofName: String? = null

    @Column(name = "id_proof_type")
    var idProofType: String? = null

    @Column(name = "id_proof_size")
    var idProofSize: Int? = null

    // ---- Society staff only ----

    var designation: String? = null

    @Column(name = "shift_start")
    var shiftStart: LocalTime? = null

    @Column(name = "shift_end")
    var shiftEnd: LocalTime? = null

    @Column(name = "monthly_salary", precision = 12, scale = 2)
    var monthlySalary: BigDecimal? = null

    @Column(name = "joined_on")
    var joinedOn: LocalDate? = null

    // Set when they leave; they can't check in from the day after.
    @Column(name = "left_on")
    var leftOn: LocalDate? = null

    // The app account of someone who also signs in (a guard).
    @Column(name = "user_id")
    var userId: Long? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null

    @Column(name = "updated_by")
    var updatedBy: Long? = null
}

// A person working for a flat. Ending it keeps the row; the flat may link the same person again later.
@Entity
@Table(name = "staff_flat_link")
class StaffFlatLink(
    @Column(name = "staff_id", nullable = false)
    var staffId: Long,

    @Column(name = "flat_id", nullable = false)
    var flatId: Long,

    @Column(name = "started_on", nullable = false)
    var startedOn: LocalDate,

    @Column(name = "added_by", nullable = false)
    var addedBy: Long,

    @Column(name = "added_at", nullable = false)
    var addedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    // What they do for this flat ("cooking", "car wash").
    var work: String? = null

    // Usual days, shown to the guard, never enforced.
    @Column(nullable = false)
    var days: String = ""

    @Column(name = "time_from")
    var timeFrom: LocalTime? = null

    @Column(name = "time_to")
    var timeTo: LocalTime? = null

    // The flat hears when they check in and out.
    @Column(nullable = false)
    var notify: Boolean = true

    @Column(name = "ended_on")
    var endedOn: LocalDate? = null

    @Column(name = "ended_by")
    var endedBy: Long? = null

    val active: Boolean get() = endedOn == null

    var dayList: List<DayOfWeek>
        get() = days.split(',').filter { it.isNotBlank() }.map { code -> DayOfWeek.entries.first { it.name.startsWith(code) } }
        set(value) {
            days = value.distinct().sorted().joinToString(",") { it.name.take(3) }
        }
}

// Every block and unblock of a person, with who and why.
@Entity
@Table(name = "staff_block_event")
class StaffBlockEvent(
    @Column(name = "staff_id", nullable = false)
    var staffId: Long,

    @Column(nullable = false)
    var blocked: Boolean,

    var reason: String?,

    @Column(name = "by_user", nullable = false)
    var byUser: Long,

    @Column(nullable = false)
    var at: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}
