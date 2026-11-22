package org.devvikram.societymanagement.staff.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.storage.DocumentFormat
import org.devvikram.societymanagement.common.storage.ImageFormat
import org.devvikram.societymanagement.common.storage.Photo
import org.devvikram.societymanagement.common.storage.PhotoStorage
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.staff.model.IdType
import org.devvikram.societymanagement.staff.model.StaffBlockEvent
import org.devvikram.societymanagement.staff.model.StaffFlatLink
import org.devvikram.societymanagement.staff.model.StaffKind
import org.devvikram.societymanagement.staff.model.StaffMember
import org.devvikram.societymanagement.staff.model.StaffStatus
import org.devvikram.societymanagement.staff.model.StaffType
import org.devvikram.societymanagement.staff.repository.StaffBlockEventRepository
import org.devvikram.societymanagement.staff.repository.StaffFlatLinkRepository
import org.devvikram.societymanagement.staff.repository.StaffMemberRepository
import org.devvikram.societymanagement.user.repository.UserRepository
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.security.SecureRandom
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// Who is acting in the person's society. The controller checks the permission each endpoint needs
// (flat-scoped ones on the flat); the service applies the rules that depend on the record.
data class StaffActor(
    val userId: Long,
    // STAFF.MEMBER.VERIFY across the society (committee and above).
    val committee: Boolean,
    // STAFF.SOCIETY.MANAGE across the society (secretary and above).
    val manager: Boolean,
)

class Upload(val data: ByteArray, val filename: String?)

// How a person works for one flat. notify null takes the society's default.
data class LinkDetails(
    val work: String? = null,
    val days: List<DayOfWeek> = emptyList(),
    val timeFrom: LocalTime? = null,
    val timeTo: LocalTime? = null,
    val notify: Boolean? = null,
)

data class AddHelpCommand(
    val name: String,
    val phone: String,
    val staffType: StaffType,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val link: LinkDetails = LinkDetails(),
    val photo: Upload? = null,
    val idProof: Upload? = null,
)

// The society's own employment details, replaced together.
data class SocietyDetails(
    val designation: String? = null,
    val shiftStart: LocalTime? = null,
    val shiftEnd: LocalTime? = null,
    val monthlySalary: BigDecimal? = null,
    val joinedOn: LocalDate? = null,
    val leftOn: LocalDate? = null,
    val userId: Long? = null,
)

data class AddSocietyStaffCommand(
    val name: String,
    val phone: String,
    val staffType: StaffType,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val details: SocietyDetails = SocietyDetails(),
)

// null leaves a field unchanged; society replaces the employment details (society staff only).
data class UpdateStaffCommand(
    val name: String? = null,
    val phone: String? = null,
    val staffType: StaffType? = null,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val society: SocietyDetails? = null,
)

data class DirectoryFilter(
    val kind: StaffKind? = null,
    val status: StaffStatus? = null,
    val type: StaffType? = null,
    val blocked: Boolean? = null,
    val query: String? = null,
)

// A person with their work links (oldest first).
data class StaffDetails(val staff: StaffMember, val links: List<StaffFlatLink>)

// The staff registry: residents add their help and link it to their flat, the committee verifies,
// rejects and blocks, the secretary keeps the society's own staff. Each person has an entry code that is
// unique within the society, for the gate.
@Service
class StaffService(
    private val staffRepository: StaffMemberRepository,
    private val linkRepository: StaffFlatLinkRepository,
    private val blockRepository: StaffBlockEventRepository,
    private val societyService: SocietyService,
    private val flatService: FlatService,
    private val settings: SocietySettingsService,
    private val userRepository: UserRepository,
    private val userRoleRepository: UserRoleRepository,
    private val storage: PhotoStorage,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) {
    private val random = SecureRandom()

    fun today(): LocalDate = LocalDate.now(clock.withZone(zone))

    // ---- Domestic help ----

    // A new person working for the flat. A phone already in the society's registry is linked instead
    // (409 says so); the caller looks it up first.
    @Transactional
    fun addHelp(flatId: Long, command: AddHelpCommand, actor: StaffActor): StaffDetails {
        val societyId = flatService.societyIdOf(flatId)
        val phone = StaffRules.phone(command.phone)
        staffRepository.findByPhone(societyId, phone)?.let {
            throw ConflictException("${it.name} is already registered with this phone number; link them to the flat instead")
        }
        checkRoom(societyId, flatId)
        val staff = StaffMember(
            societyId = societyId,
            kind = StaffKind.DOMESTIC,
            name = StaffRules.name(command.name),
            phone = phone,
            staffType = command.staffType,
            entryCode = newCode(societyId),
            createdBy = actor.userId,
        )
        setId(staff, command.idType, command.idNumber)
        val verifiedNow = actor.committee || !settings.boolean(societyId, SocietySettingKeys.STAFF_VERIFICATION_REQUIRED)
        if (verifiedNow) markVerified(staff, actor.userId)
        command.photo?.let { putPhoto(staff, it) }
        command.idProof?.let { putIdProof(staff, it) }
        staffRepository.save(staff)
        val link = newLink(staff, flatId, command.link, actor)
        if (!verifiedNow) {
            events.publishEvent(StaffVerificationPending(staff.id!!, societyId, staff.name, flatService.labelOf(flatId)))
        }
        return StaffDetails(staff, listOf(link))
    }

    // The registered person with this phone in the society, if any.
    fun lookup(societyId: Long, phone: String): StaffMember? = staffRepository.findByPhone(societyId, StaffRules.phone(phone))

    // Someone already registered starts working for the flat. A verified person needs no new verification.
    @Transactional
    fun link(flatId: Long, staffId: Long, details: LinkDetails, actor: StaffActor): StaffDetails {
        val staff = lock(staffId)
        requireSameSociety(staff, flatId)
        if (staff.blocked) throw ConflictException("${staff.name} is blocked by the committee and can't be linked")
        if (staff.status == StaffStatus.REJECTED) {
            throw ConflictException("The committee rejected ${staff.name}: ${staff.rejectionReason}")
        }
        if (staff.leftOn != null) throw ConflictException("${staff.name} no longer works in the society")
        if (linkRepository.findActive(staffId, flatId) != null) throw ConflictException("${staff.name} already works for this flat")
        checkRoom(staff.societyId, flatId)
        newLink(staff, flatId, details, actor)
        return details(staffId)
    }

    @Transactional
    fun updateLink(flatId: Long, staffId: Long, details: LinkDetails): StaffDetails {
        lock(staffId)
        val link = activeLink(staffId, flatId)
        applyLink(link, details, link.notify)
        linkRepository.save(link)
        return details(staffId)
    }

    // "No longer works for us": the link stays as history.
    @Transactional
    fun endLink(flatId: Long, staffId: Long, actor: StaffActor): StaffDetails {
        lock(staffId)
        val link = activeLink(staffId, flatId)
        link.endedOn = today()
        link.endedBy = actor.userId
        linkRepository.save(link)
        return details(staffId)
    }

    // ---- Society staff ----

    @Transactional
    fun addSocietyStaff(societyId: Long, command: AddSocietyStaffCommand, actor: StaffActor): StaffDetails {
        societyService.getById(societyId)
        val phone = StaffRules.phone(command.phone)
        staffRepository.findByPhone(societyId, phone)?.let {
            throw ConflictException("${it.name} is already registered with this phone number")
        }
        val staff = StaffMember(
            societyId = societyId,
            kind = StaffKind.SOCIETY,
            name = StaffRules.name(command.name),
            phone = phone,
            staffType = command.staffType,
            entryCode = newCode(societyId),
            createdBy = actor.userId,
        )
        setId(staff, command.idType, command.idNumber)
        applySociety(staff, command.details)
        markVerified(staff, actor.userId)
        staffRepository.save(staff)
        return StaffDetails(staff, emptyList())
    }

    // ---- Changing a person ----

    @Transactional
    fun update(staffId: Long, command: UpdateStaffCommand, actor: StaffActor): StaffDetails {
        val staff = lock(staffId)
        val resubmitted = requireEditable(staff, actor)
        command.name?.let { staff.name = StaffRules.name(it) }
        command.phone?.let { raw ->
            val phone = StaffRules.phone(raw)
            if (phone != staff.phone) {
                staffRepository.findByPhone(staff.societyId, phone)?.let {
                    throw ConflictException("${it.name} is already registered with this phone number")
                }
                staff.phone = phone
            }
        }
        command.staffType?.let { staff.staffType = it }
        if (command.idType != null || command.idNumber != null) {
            setId(staff, command.idType ?: staff.idType, command.idNumber)
        }
        command.society?.let {
            if (staff.kind != StaffKind.SOCIETY) throw IllegalArgumentException("Only society staff have employment details")
            if (!actor.manager) throw AccessDeniedException("Only the secretary changes society staff's employment details")
            applySociety(staff, it)
        }
        touched(staff, actor, resubmitted)
        return details(staffId)
    }

    @Transactional
    fun setPhoto(staffId: Long, upload: Upload, actor: StaffActor) {
        val staff = lock(staffId)
        val resubmitted = requireEditable(staff, actor)
        val old = staff.photoKey
        putPhoto(staff, upload)
        touched(staff, actor, resubmitted)
        old?.let(storage::delete)
    }

    @Transactional
    fun setIdProof(staffId: Long, upload: Upload, actor: StaffActor) {
        val staff = lock(staffId)
        val resubmitted = requireEditable(staff, actor)
        val old = staff.idProofKey
        putIdProof(staff, upload)
        touched(staff, actor, resubmitted)
        old?.let(storage::delete)
    }

    // ---- Verification and blocking (committee) ----

    @Transactional
    fun verify(staffId: Long, actor: StaffActor): StaffDetails {
        requireCommittee(actor)
        val staff = lock(staffId)
        if (staff.status == StaffStatus.VERIFIED) throw ConflictException("${staff.name} is already verified")
        markVerified(staff, actor.userId)
        staff.rejectionReason = null
        staffRepository.save(staff)
        staff.createdBy?.takeIf { it != actor.userId }?.let {
            events.publishEvent(StaffReviewed(staff.id!!, staff.name, it, verified = true, reason = null))
        }
        return details(staffId)
    }

    // A verified person is blocked instead.
    @Transactional
    fun reject(staffId: Long, reason: String, actor: StaffActor): StaffDetails {
        requireCommittee(actor)
        val clean = StaffRules.reason(reason, "Say why they are rejected")
        val staff = lock(staffId)
        when (staff.status) {
            StaffStatus.REJECTED -> throw ConflictException("${staff.name} is already rejected")
            StaffStatus.VERIFIED -> throw ConflictException("${staff.name} is verified; block them instead")
            StaffStatus.PENDING -> Unit
        }
        staff.status = StaffStatus.REJECTED
        staff.rejectionReason = clean
        staff.rejectedAt = Instant.now()
        staff.rejectedBy = actor.userId
        staffRepository.save(staff)
        staff.createdBy?.takeIf { it != actor.userId }?.let {
            events.publishEvent(StaffReviewed(staff.id!!, staff.name, it, verified = false, reason = clean))
        }
        return details(staffId)
    }

    @Transactional
    fun block(staffId: Long, reason: String, actor: StaffActor): StaffDetails {
        val clean = StaffRules.reason(reason, "Say why they are blocked")
        val staff = lock(staffId)
        if (staff.blocked) throw ConflictException("${staff.name} is already blocked")
        staff.blocked = true
        staff.blockReason = clean
        staff.blockedAt = Instant.now()
        staff.blockedBy = actor.userId
        staffRepository.save(staff)
        blockRepository.save(StaffBlockEvent(staffId, true, clean, actor.userId))
        val flats = linkRepository.findByStaff(staffId).filter { it.active }.map { it.flatId }.toSet()
        events.publishEvent(StaffBlocked(staffId, staff.name, flats, clean))
        return details(staffId)
    }

    @Transactional
    fun unblock(staffId: Long, reason: String?, actor: StaffActor): StaffDetails {
        val clean = reason?.trim()?.ifEmpty { null }?.let { StaffRules.reason(it, "") }
        val staff = lock(staffId)
        if (!staff.blocked) throw ConflictException("${staff.name} is not blocked")
        staff.blocked = false
        staff.blockReason = null
        staff.blockedAt = null
        staff.blockedBy = null
        staffRepository.save(staff)
        blockRepository.save(StaffBlockEvent(staffId, false, clean, actor.userId))
        return details(staffId)
    }

    // A new code when the old one leaked; the old one stops working at once.
    @Transactional
    fun regenerateCode(staffId: Long, actor: StaffActor): StaffDetails {
        requireCommittee(actor)
        val staff = lock(staffId)
        val old = staff.entryCode
        var code: String
        do {
            code = newCode(staff.societyId)
        } while (code == old)
        staff.entryCode = code
        staff.updatedAt = Instant.now()
        staff.updatedBy = actor.userId
        staffRepository.save(staff)
        return details(staffId)
    }

    // ---- Reads ----

    fun get(staffId: Long): StaffMember = staffRepository.findById(staffId) ?: throw NoSuchElementException("Staff member $staffId not found")

    fun details(staffId: Long): StaffDetails = StaffDetails(get(staffId), linkRepository.findByStaff(staffId))

    // The registry, by name.
    fun directory(societyId: Long, filter: DirectoryFilter): List<StaffDetails> {
        societyService.getById(societyId)
        val words = filter.query?.trim()?.lowercase()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
        val people = staffRepository.findBySociety(societyId)
            .filter { filter.kind == null || it.kind == filter.kind }
            .filter { filter.status == null || it.status == filter.status }
            .filter { filter.type == null || it.staffType == filter.type }
            .filter { filter.blocked == null || it.blocked == filter.blocked }
            .filter { s -> words.all { w -> s.name.lowercase().contains(w) || s.phone.orEmpty().contains(w) || s.entryCode == w } }
        val links = linkRepository.findByStaffIds(people.map { it.id!! }).groupBy { it.staffId }
        return people.map { StaffDetails(it, links[it.id].orEmpty()) }
    }

    // Everyone who works or worked for the flat, with all their links (the caller shows only this flat's).
    fun ofFlat(flatId: Long, includeEnded: Boolean): List<StaffDetails> {
        val flatLinks = linkRepository.findByFlat(flatId).filter { includeEnded || it.active }
        val people = staffRepository.findByIds(flatLinks.map { it.staffId }.toSet()).sortedBy { it.name.lowercase() }
        val links = linkRepository.findByStaffIds(people.map { it.id!! }).groupBy { it.staffId }
        return people.map { StaffDetails(it, links[it.id].orEmpty()) }
    }

    fun peopleByIds(ids: Collection<Long>): Map<Long, StaffMember> = staffRepository.findByIds(ids.toSet()).associateBy { it.id!! }

    fun blockHistory(staffId: Long): List<StaffBlockEvent> = blockRepository.findByStaff(staffId)

    fun photo(staffId: Long): Photo {
        val key = get(staffId).photoKey ?: throw NoSuchElementException("No photo")
        return storage.load(key) ?: throw NoSuchElementException("The photo is missing")
    }

    fun idProof(staffId: Long): Pair<StaffMember, Photo> {
        val staff = get(staffId)
        val key = staff.idProofKey ?: throw NoSuchElementException("No ID proof")
        return staff to (storage.load(key) ?: throw NoSuchElementException("The ID proof is missing"))
    }

    fun societyOf(staffId: Long): Long = get(staffId).societyId

    fun societyName(societyId: Long): String = societyService.getById(societyId).name

    fun names(userIds: Collection<Long>): Map<Long, String> =
        if (userIds.isEmpty()) emptyMap() else userRepository.findAllById(userIds.toSet()).associate { it.id!! to it.name }

    fun flatLabels(flatIds: Collection<Long>): Map<Long, String> = flatIds.toSet().associateWith { flatService.labelOf(it) }

    // ---- Helpers ----

    private fun lock(staffId: Long): StaffMember = staffRepository.lock(staffId) ?: throw NoSuchElementException("Staff member $staffId not found")

    private fun requireCommittee(actor: StaffActor) {
        if (!actor.committee) throw AccessDeniedException("Only the committee may do this")
    }

    // The committee edits anyone; the secretary the society's staff; a resident only help they added
    // that isn't verified yet. Returns true when the change sends a rejected person back for verification.
    private fun requireEditable(staff: StaffMember, actor: StaffActor): Boolean {
        if (actor.committee || (staff.kind == StaffKind.SOCIETY && actor.manager)) return false
        val own = staff.kind == StaffKind.DOMESTIC && staff.createdBy == actor.userId
        if (!own) throw AccessDeniedException("Ask the committee to change ${staff.name}'s details")
        if (staff.status == StaffStatus.VERIFIED) throw ConflictException("${staff.name} is verified; ask the committee to change their details")
        return staff.status == StaffStatus.REJECTED
    }

    private fun touched(staff: StaffMember, actor: StaffActor, resubmitted: Boolean) {
        staff.updatedAt = Instant.now()
        staff.updatedBy = actor.userId
        if (resubmitted) {
            staff.status = StaffStatus.PENDING
            staff.rejectedAt = null
            staff.rejectedBy = null
        }
        staffRepository.save(staff)
        if (resubmitted) {
            val flat = linkRepository.findByStaff(staff.id!!).lastOrNull { it.active }?.flatId
            events.publishEvent(StaffVerificationPending(staff.id!!, staff.societyId, staff.name, flat?.let(flatService::labelOf)))
        }
    }

    private fun markVerified(staff: StaffMember, userId: Long) {
        staff.status = StaffStatus.VERIFIED
        staff.verifiedAt = Instant.now()
        staff.verifiedBy = userId
    }

    private fun requireSameSociety(staff: StaffMember, flatId: Long) {
        if (flatService.societyIdOf(flatId) != staff.societyId) throw NoSuchElementException("Staff member ${staff.id} not found")
    }

    private fun activeLink(staffId: Long, flatId: Long): StaffFlatLink =
        linkRepository.findActive(staffId, flatId) ?: throw NoSuchElementException("They don't work for this flat")

    private fun checkRoom(societyId: Long, flatId: Long) {
        val max = settings.integer(societyId, SocietySettingKeys.MAX_STAFF_PER_FLAT)
        if (max > 0 && linkRepository.countActiveByFlat(flatId) >= max) {
            throw ConflictException("A flat can have at most $max staff; end someone's link first")
        }
    }

    private fun newLink(staff: StaffMember, flatId: Long, details: LinkDetails, actor: StaffActor): StaffFlatLink {
        val link = StaffFlatLink(staffId = staff.id!!, flatId = flatId, startedOn = today(), addedBy = actor.userId)
        applyLink(link, details, settings.boolean(staff.societyId, SocietySettingKeys.STAFF_ARRIVAL_PUSH_DEFAULT))
        return linkRepository.save(link)
    }

    private fun applyLink(link: StaffFlatLink, details: LinkDetails, defaultNotify: Boolean) {
        link.work = StaffRules.optional(details.work, 100, "The work")
        link.dayList = details.days
        link.timeFrom = details.timeFrom
        link.timeTo = details.timeTo
        link.notify = details.notify ?: defaultNotify
    }

    private fun applySociety(staff: StaffMember, details: SocietyDetails) {
        details.monthlySalary?.let { require(it.signum() >= 0 && it.scale() <= 2) { "The salary must be a positive amount in rupees and paise" } }
        if (details.joinedOn != null && details.leftOn != null) {
            require(!details.leftOn.isBefore(details.joinedOn)) { "They can't leave before they joined" }
        }
        details.userId?.let { userId ->
            val member = userRoleRepository.findByUserId(userId).any { it.society?.id == staff.societyId }
            require(member) { "The linked account must hold a role in this society" }
        }
        staff.designation = StaffRules.optional(details.designation, 100, "The designation")
        staff.shiftStart = details.shiftStart
        staff.shiftEnd = details.shiftEnd
        staff.monthlySalary = details.monthlySalary
        staff.joinedOn = details.joinedOn
        staff.leftOn = details.leftOn
        staff.userId = details.userId
    }

    private fun setId(staff: StaffMember, type: IdType?, number: String?) {
        if (number != null) {
            require(type != null) { "Say which ID the number is from" }
            staff.idLast4 = StaffRules.idLast4(number)
        }
        staff.idType = type
    }

    private fun putPhoto(staff: StaffMember, upload: Upload) {
        val type = checkedType(upload, ImageFormat.detect(upload.data), "The photo must be a JPEG, PNG or WebP image")
        staff.photoKey = storage.save(upload.data, type)
        staff.photoType = type
    }

    private fun putIdProof(staff: StaffMember, upload: Upload) {
        val type = checkedType(upload, DocumentFormat.detect(upload.data), "The ID proof must be a PDF, JPEG, PNG or WebP file")
        staff.idProofKey = storage.save(upload.data, type)
        staff.idProofName = upload.filename?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.take(255)?.ifEmpty { null }
        staff.idProofType = type
        staff.idProofSize = upload.data.size
    }

    private fun checkedType(upload: Upload, detected: String?, message: String): String {
        require(upload.data.isNotEmpty()) { "The file is empty" }
        require(upload.data.size <= ImageFormat.MAX_BYTES) { "Files can be at most 5 MB" }
        return detected ?: throw IllegalArgumentException(message)
    }

    // Six digits, never starting with 0, unique within the society (the unique index is the backstop).
    private fun newCode(societyId: Long): String {
        repeat(50) {
            val code = (100_000 + random.nextInt(900_000)).toString()
            if (!staffRepository.existsByCode(societyId, code)) return code
        }
        throw IllegalStateException("Could not find a free entry code")
    }
}

// Input rules shared by the service's commands.
object StaffRules {
    private val mobile = Regex("[6-9][0-9]{9}")

    // Indian mobile numbers, stored as the 10 digits (spaces, dashes, +91 and a leading 0 are dropped).
    fun phone(raw: String): String {
        var digits = raw.filter { it.isDigit() }
        if (digits.length == 12 && digits.startsWith("91")) digits = digits.drop(2)
        if (digits.length == 11 && digits.startsWith("0")) digits = digits.drop(1)
        require(mobile.matches(digits)) { "Enter a 10-digit mobile number" }
        return digits
    }

    fun name(raw: String): String {
        val clean = raw.trim().replace(Regex("\\s+"), " ")
        require(clean.isNotEmpty()) { "Name must not be blank" }
        require(clean.length <= 100) { "Name can be at most 100 characters" }
        return clean
    }

    // Only the last 4 characters are kept.
    fun idLast4(raw: String): String {
        val clean = raw.filter { it.isLetterOrDigit() }.uppercase()
        require(clean.length in 4..20) { "The ID number must have 4 to 20 letters or digits" }
        return clean.takeLast(4)
    }

    fun reason(raw: String, blankMessage: String): String {
        val clean = raw.trim()
        require(clean.isNotEmpty()) { blankMessage }
        require(clean.length <= 500) { "The reason can be at most 500 characters" }
        return clean
    }

    fun optional(raw: String?, max: Int, what: String): String? {
        val clean = raw?.trim()?.ifEmpty { null } ?: return null
        require(clean.length <= max) { "$what can be at most $max characters" }
        return clean
    }
}
