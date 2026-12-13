package org.devvikram.societymanagement.onboarding.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.common.csv.CsvReader
import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.invitation.repository.InvitationRepository
import org.devvikram.societymanagement.invitation.service.CreateInvitationCommand
import org.devvikram.societymanagement.invitation.service.InvitationEmails
import org.devvikram.societymanagement.invitation.service.InvitationService
import org.devvikram.societymanagement.onboarding.model.NewFlat
import org.devvikram.societymanagement.onboarding.model.ResidentImport
import org.devvikram.societymanagement.onboarding.model.ResidentImportRow
import org.devvikram.societymanagement.onboarding.model.ResidentImportStatus
import org.devvikram.societymanagement.onboarding.repository.ResidentImportRepository
import org.devvikram.societymanagement.society.model.Flat
import org.devvikram.societymanagement.society.repository.FlatRepository
import org.devvikram.societymanagement.society.repository.WingRepository
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.user.model.ResidentType
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.devvikram.societymanagement.user.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

data class ImportRowView(
    val id: Long,
    val row: Int,
    val wingText: String?,
    val flatText: String?,
    val name: String?,
    val phoneText: String?,
    val typeText: String?,
    val emailText: String?,
    val email: String?,
    val flatId: Long?,
    val flatLabel: String?,
    val phone: String?,
    val residentType: ResidentType?,
    val error: String?,
    val invitationId: Long?,
    // "A-101" when the row names a flat the society doesn't have yet and the sheet can create it.
    val newFlat: String?,
    // CHAIRMAN or COMMITTEE when this person is also invited to the committee at go-live.
    val committeeRole: String?,
)

// Flats the sheet names that don't exist yet, by wing. `wingExists`: the wing is there, only flats are new.
data class NewFlatsInWing(val wing: String, val wingExists: Boolean, val flats: List<String>)

data class ImportView(
    val id: Long,
    val fileName: String?,
    val status: ResidentImportStatus,
    val uploadedAt: Instant,
    val uploadedByName: String,
    val sentAt: Instant?,
    val rows: List<ImportRowView>,
    val newFlats: List<NewFlatsInWing>,
) {
    val newFlatCount get() = newFlats.sumOf { it.flats.size }
    val ready get() = rows.count { it.error == null && it.invitationId == null }
    val withErrors get() = rows.count { it.error != null && it.invitationId == null }
    val sent get() = rows.count { it.invitationId != null }
}

data class UploadedSheet(val import: ImportView, val header: List<String>, val columns: SheetColumns)

// A row that went out: the link exists only now (only the token's hash is kept), so this is the moment to
// share it (links CSV, QR cards). A lost link is replaced with the invitation's resend. A row picked for the
// committee gives two: the flat (role RESIDENT) and the committee role.
data class SentInvitation(
    val row: Int,
    val flatLabel: String,
    val name: String,
    val phone: String,
    val invitationId: Long,
    val token: String,
    val role: String = ResidentImportService.RESIDENT_ROLE_NAME,
)

data class SendResult(val sent: List<SentInvitation>, val skipped: List<ImportRowView>)

// Residents from a sheet (setup wizard step 3). Rows are staged and checked again whenever they are read or
// sent, since flats, residents and settings change meanwhile. Sending runs each good row through the
// invitation module (rank rules, per-flat limit, expiry); every check that could refuse an invitation is
// made here first, so one bad row is skipped instead of failing the batch.
@Service
class ResidentImportService(
    private val repository: ResidentImportRepository,
    private val societyService: SocietyService,
    private val flatRepository: FlatRepository,
    private val wingRepository: WingRepository,
    private val userService: UserService,
    private val userRoleRepository: UserRoleRepository,
    private val invitationRepository: InvitationRepository,
    private val invitationService: InvitationService,
    private val settings: SocietySettingsService,
    private val structureService: StructureService,
    private val clock: Clock,
) {
    @Transactional
    fun upload(societyId: Long, fileName: String?, data: ByteArray, given: SheetColumns?, userId: Long): UploadedSheet {
        val society = societyService.getById(societyId)
        require(data.isNotEmpty()) { "The file is empty" }
        require(data.size <= MAX_BYTES) { "A residents sheet can be at most 1 MB" }
        val text = CsvReader.decode(data)
        val records = CsvReader.records(text, CsvReader.detectDelimiter(text))
        val header = records.firstOrNull()?.map { it.trim() }.orEmpty()
        val columns = given?.also { it.validate() } ?: ResidentSheet.guess(header)
            ?: throw IllegalArgumentException("Couldn't tell which columns hold the flat, name and phone number. Choose them and upload again.")
        val sheetRows = ResidentSheet.rows(records, columns)

        // A new upload replaces the sheet that hasn't been sent.
        repository.findOpen(societyId)?.let { repository.delete(it); repository.flush() }
        val staged = ResidentImport(
            society = society,
            fileName = fileName?.take(255),
            uploadedBy = userService.getById(userId),
            uploadedAt = clock.instant(),
        )
        sheetRows.forEach {
            staged.rows += ResidentImportRow(
                residentImport = staged,
                rowNumber = it.row,
                wingText = it.wing?.take(100),
                flatText = it.flat?.take(100),
                name = it.name?.take(255),
                phoneText = it.phone?.take(50),
                typeText = it.type?.take(50),
                emailText = it.email?.take(255),
            )
        }
        check(societyId, staged)
        return UploadedSheet(view(repository.save(staged)), header, columns)
    }

    @Transactional
    fun current(societyId: Long): ImportView? {
        societyService.getById(societyId)
        val staged = repository.findOpen(societyId) ?: return null
        check(societyId, staged)
        return view(staged)
    }

    @Transactional
    fun removeRow(societyId: Long, rowId: Long): ImportView {
        val staged = repository.findOpen(societyId) ?: throw NoSuchElementException("There is no residents sheet waiting to be sent")
        val row = staged.rows.firstOrNull { it.id == rowId } ?: throw NoSuchElementException("Row $rowId not found in this sheet")
        staged.rows.remove(row)
        check(societyId, staged)
        return view(repository.save(staged))
    }

    // Creates the wings and flats the open sheet names that don't exist yet, then checks the rows again.
    @Transactional
    fun createFlats(societyId: Long): ImportView {
        val staged = repository.findOpen(societyId) ?: throw NoSuchElementException("There is no residents sheet waiting to be sent")
        check(societyId, staged)
        val plan = newFlatsOf(staged)
        if (plan.isEmpty()) throw ConflictException("Every flat in the sheet already exists")
        structureService.create(societyId, plan.associate { it.wing to it.flats })
        check(societyId, staged)
        return view(repository.save(staged))
    }

    // Picks (or, with null, unpicks) the row's person for the committee. One chairman: picking another
    // moves the role to them.
    @Transactional
    fun setCommitteeRole(societyId: Long, rowId: Long, role: String?): ImportView {
        require(role == null || role in COMMITTEE_ROLES) { "The committee role is Chairman or Committee member" }
        val staged = repository.findOpen(societyId) ?: throw NoSuchElementException("There is no residents sheet waiting to be sent")
        val row = staged.rows.firstOrNull { it.id == rowId } ?: throw NoSuchElementException("Row $rowId not found in this sheet")
        if (row.invitationId != null) throw ConflictException("Row ${row.rowNumber} was already sent")
        if (role == CHAIRMAN) staged.rows.filter { it.committeeRole == CHAIRMAN }.forEach { it.committeeRole = null }
        row.committeeRole = role
        check(societyId, staged)
        return view(repository.save(staged))
    }

    // People picked for the committee in the open sheet whose rows are ready (for the checklist).
    @Transactional(readOnly = true)
    fun committeeCount(societyId: Long): Int =
        repository.findOpen(societyId)?.rows?.count { it.committeeRole != null && it.error == null && it.invitationId == null } ?: 0

    @Transactional
    fun discard(societyId: Long) {
        val staged = repository.findOpen(societyId) ?: throw NoSuchElementException("There is no residents sheet waiting to be sent")
        repository.delete(staged)
    }

    // Rows ready to send in the open sheet (for the checklist); as last checked.
    @Transactional(readOnly = true)
    fun readyCount(societyId: Long): Int =
        repository.findOpen(societyId)?.rows?.count { it.error == null && it.invitationId == null } ?: 0

    // Sending is for a live society; while it is being set up the sheet goes out when it goes live.
    @Transactional
    fun send(societyId: Long, actor: Access): SendResult {
        val society = societyService.getById(societyId)
        if (society.isSetup) {
            throw ConflictException("${society.name} is still being set up; the residents sheet is sent when it goes live")
        }
        return sendOpen(societyId, actor)
            ?: throw NoSuchElementException("There is no residents sheet waiting to be sent")
    }

    // At go-live (the society is already live by then). Null when nothing is staged.
    @Transactional
    fun sendOpen(societyId: Long, actor: Access): SendResult? {
        val staged = repository.findOpen(societyId) ?: return null
        check(societyId, staged)
        val now = clock.instant()
        val sent = staged.rows.filter { it.error == null && it.invitationId == null }.map { row ->
            val flat = row.flat!!
            // One email per person: someone picked for the committee gets that link (accepting it brings the
            // flat too), everyone else the flat's.
            val committee = row.committeeRole != null && canInviteToCommittee(societyId, row, actor)
            val issued = invitationService.create(
                CreateInvitationCommand(
                    societyId, row.phone!!, row.name!!, RESIDENT_ROLE, flat.id, row.residentType,
                    email = if (committee) null else row.email,
                ),
                actor,
            )
            row.invitationId = issued.invitation.id
            val resident = SentInvitation(row.rowNumber, label(flat), row.name!!, row.phone!!, issued.invitation.id, issued.token)
            listOfNotNull(resident, committeeInvitation(societyId, row, label(flat), actor))
        }.flatten()
        staged.status = ResidentImportStatus.SENT
        staged.sentAt = now
        staged.sentBy = userService.getById(actor.userId)
        repository.save(staged)
        return SendResult(sent, view(staged).rows.filter { it.invitationId == null })
    }

    // The committee invitation of a row picked for it, unless the person already holds that role here or the
    // actor can't give it (checked first: a refused invitation would fail the whole go-live).
    private fun committeeInvitation(societyId: Long, row: ResidentImportRow, flatLabel: String, actor: Access): SentInvitation? {
        val role = row.committeeRole ?: return null
        if (!canInviteToCommittee(societyId, row, actor)) return null
        val issued = invitationService.create(
            CreateInvitationCommand(societyId, row.phone!!, row.name!!, role, email = row.email), actor,
        )
        return SentInvitation(row.rowNumber, flatLabel, row.name!!, row.phone!!, issued.invitation.id, issued.token, COMMITTEE_ROLES.getValue(role))
    }

    private fun canInviteToCommittee(societyId: Long, row: ResidentImportRow, actor: Access): Boolean {
        val role = row.committeeRole ?: return false
        if (!actor.canGrant(Permissions.USER_INVITE_CREATE, role, societyId)) return false
        val holds = userService.getByPhone(row.phone!!)?.let { user ->
            userService.getRoles(user.id!!).any { it.role.code == role && it.society?.id == societyId }
        } ?: false
        return !holds
    }

    // Works out each unsent row's flat, phone and type and why it can't be sent, if it can't.
    private fun check(societyId: Long, staged: ResidentImport) {
        val now = clock.instant()
        val flats = flatRepository.findBySocietyId(societyId)
        val byWingAndNumber = flats.associateBy { it.wing.name.trim().lowercase() to it.flatNumber.trim().lowercase() }
        val byNumber = flats.groupBy { it.flatNumber.trim().lowercase() }
        val max = settings.integer(societyId, SocietySettingKeys.MAX_RESIDENTS_PER_FLAT)
        // Per flat: the phones of its active residents, and people already counted against its limit.
        val residentPhones = mutableMapOf<Long, Set<String>>()
        val taken = mutableMapOf<Long, Long>()
        fun phonesOf(flat: Flat) = residentPhones.getOrPut(flat.id!!) {
            userRoleRepository.findByFlatId(flat.id!!).filter { it.user.isActive }.map { it.user.phone }.toSet()
        }
        fun takenIn(flat: Flat) = taken.getOrPut(flat.id!!) {
            phonesOf(flat).size + invitationRepository.countOpenForFlat(flat.id!!, now)
        }
        val seen = mutableMapOf<Pair<Long, String>, Int>()

        // Wing names by lower case, wings without flats included: a new flat in one of them isn't a new wing.
        val wingNames = wingRepository.findBySocietyId(societyId).associate { it.name.trim().lowercase() to it.name }
        // A new wing is spelled as its first row has it ("A" then "a" is one wing A).
        val newWings = mutableMapOf<String, String>()

        staged.rows.sortedBy { it.rowNumber }.filter { it.invitationId == null }.forEach { row ->
            val (flat, flatError) = resolveFlat(row, byWingAndNumber, byNumber)
            row.flat = flat
            row.newFlat = if (flat == null) {
                creatable(row, byNumber, wingNames)?.let {
                    if (it.wingExists) it else it.copy(wing = newWings.getOrPut(it.wing.lowercase()) { it.wing })
                }
            } else {
                null
            }
            row.phone = ResidentSheet.phone(row.phoneText)
            row.residentType = ResidentSheet.residentType(row.typeText)
            val emailOk = row.emailText?.let(InvitationEmails::isAddress) ?: true
            row.email = if (emailOk) InvitationEmails.normalize(row.emailText) else null
            row.error = when {
                row.name.isNullOrBlank() && row.phoneText == null -> "Only a flat: no one to invite"
                row.name.isNullOrBlank() -> "Name is missing"
                row.phoneText == null -> "Phone number is missing"
                row.phone == null -> "${row.phoneText} isn't a phone number"
                row.residentType == null -> "Type \"${row.typeText}\" should be owner, tenant or family"
                !emailOk -> "${row.emailText} isn't an email address"
                flat == null -> row.newFlat?.let { "${it.label} doesn't exist yet" } ?: flatError
                else -> null
            }
            if (row.error != null || flat == null) return@forEach
            val phone = row.phone!!
            val key = flat.id!! to phone
            row.error = when {
                key in seen -> "Same person and flat as row ${seen[key]}"
                phone in phonesOf(flat) -> "Already lives in ${label(flat)}"
                userService.getByPhone(phone)?.isActive == false -> "The account for this phone number is deactivated"
                max > 0 && takenIn(flat) >= max -> "${label(flat)} is full ($max people allowed per flat)"
                else -> null
            }
            if (row.error == null) {
                seen[key] = row.rowNumber
                taken[flat.id!!] = takenIn(flat) + 1
            }
        }
    }

    private fun resolveFlat(
        row: ResidentImportRow,
        byWingAndNumber: Map<Pair<String, String>, Flat>,
        byNumber: Map<String, List<Flat>>,
    ): Pair<Flat?, String?> {
        val text = row.flatText ?: return null to "Flat is missing"
        row.wingText?.let { wing ->
            val flat = byWingAndNumber[wing.trim().lowercase() to text.trim().lowercase()]
            return flat to (if (flat == null) "No flat $wing-$text in this society" else null)
        }
        val matches = byNumber[text.trim().lowercase()].orEmpty()
        if (matches.size == 1) return matches.single() to null
        val (wing, number) = ResidentSheet.splitFlat(text)
        if (wing != null) {
            byWingAndNumber[wing.lowercase() to number.lowercase()]?.let { return it to null }
        }
        return null to if (matches.size > 1) "Flat $text is in more than one wing; add the wing" else "No flat $text in this society"
    }

    // The wing and flat a row names when they can be created: a wing is known (its own column or "A-101"),
    // the flat number isn't ambiguous, and both fit (wing 50, flat 20 characters).
    private fun creatable(row: ResidentImportRow, byNumber: Map<String, List<Flat>>, wingNames: Map<String, String>): NewFlat? {
        val text = row.flatText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val givenWing = row.wingText?.trim()?.takeIf { it.isNotEmpty() }
        if (givenWing == null && (byNumber[text.lowercase()]?.size ?: 0) > 1) return null
        val (wing, number) = if (givenWing != null) {
            givenWing to text
        } else {
            val (w, n) = ResidentSheet.splitFlat(text)
            (w ?: return null) to n
        }
        if (wing.length > 50 || number.length > 20) return null
        val existing = wingNames[wing.lowercase()]
        return NewFlat(existing ?: wing, number, existing != null)
    }

    private fun newFlatsOf(staged: ResidentImport): List<NewFlatsInWing> =
        staged.rows.filter { it.invitationId == null }.mapNotNull { it.newFlat }
            .groupBy { it.wing.lowercase() }
            .map { (_, inWing) ->
                // The first spelling of the wing wins; each flat once, in sheet order.
                NewFlatsInWing(inWing.first().wing, inWing.first().wingExists, inWing.map { it.number }.distinctBy { it.lowercase() })
            }

    private fun view(staged: ResidentImport) = ImportView(
        id = staged.id!!,
        fileName = staged.fileName,
        status = staged.status,
        uploadedAt = staged.uploadedAt,
        uploadedByName = staged.uploadedBy.name,
        sentAt = staged.sentAt,
        rows = staged.rows.sortedBy { it.rowNumber }.map {
            ImportRowView(
                id = it.id!!, row = it.rowNumber, wingText = it.wingText, flatText = it.flatText, name = it.name,
                phoneText = it.phoneText, typeText = it.typeText, emailText = it.emailText, email = it.email, flatId = it.flat?.id, flatLabel = it.flat?.let(::label),
                phone = it.phone, residentType = it.residentType, error = it.error, invitationId = it.invitationId,
                newFlat = it.newFlat?.label, committeeRole = it.committeeRole,
            )
        },
        newFlats = newFlatsOf(staged),
    )

    private fun label(flat: Flat) = "${flat.wing.name}-${flat.flatNumber}"

    companion object {
        const val RESIDENT_ROLE = "RESIDENT"
        const val RESIDENT_ROLE_NAME = "Resident"
        const val CHAIRMAN = "CHAIRMAN"
        // Roles a sheet row can be picked for, with their names; the secretary ranks above both.
        val COMMITTEE_ROLES = mapOf(CHAIRMAN to "Chairman", "COMMITTEE" to "Committee member")
        const val MAX_BYTES = 1_048_576
    }
}
