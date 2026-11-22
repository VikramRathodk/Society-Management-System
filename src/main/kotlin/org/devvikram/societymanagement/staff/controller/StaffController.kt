package org.devvikram.societymanagement.staff.controller

import jakarta.validation.Valid
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.staff.dto.AddHelpRequest
import org.devvikram.societymanagement.staff.dto.AddSocietyStaffRequest
import org.devvikram.societymanagement.staff.dto.LinkRequest
import org.devvikram.societymanagement.staff.dto.OptionalReasonRequest
import org.devvikram.societymanagement.staff.dto.ReasonRequest
import org.devvikram.societymanagement.staff.dto.StaffCardResponse
import org.devvikram.societymanagement.staff.dto.StaffLookupResponse
import org.devvikram.societymanagement.staff.dto.StaffResponse
import org.devvikram.societymanagement.staff.dto.StaffView
import org.devvikram.societymanagement.staff.dto.UpdateStaffRequest
import org.devvikram.societymanagement.staff.model.StaffFlatLink
import org.devvikram.societymanagement.staff.model.StaffKind
import org.devvikram.societymanagement.staff.model.StaffMember
import org.devvikram.societymanagement.staff.model.StaffStatus
import org.devvikram.societymanagement.staff.model.StaffType
import org.devvikram.societymanagement.staff.service.AddHelpCommand
import org.devvikram.societymanagement.staff.service.AddSocietyStaffCommand
import org.devvikram.societymanagement.staff.service.DirectoryFilter
import org.devvikram.societymanagement.staff.service.StaffActor
import org.devvikram.societymanagement.staff.service.StaffDetails
import org.devvikram.societymanagement.staff.service.StaffService
import org.devvikram.societymanagement.staff.service.UpdateStaffCommand
import org.devvikram.societymanagement.staff.service.Upload
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

// Who may do what with staff (all within the person's society):
//  - residents (flat-tied roles) see their flat's help, add new help, link a registered person and
//    change or end their flat's links (STAFF.MEMBER.VIEW/CREATE/UPDATE on the flat); they edit the
//    details of help they added until it is verified;
//  - COMMITTEE and above see the whole registry (STAFF.DIRECTORY.VIEW), verify, reject, regenerate
//    codes and see ID proofs (STAFF.MEMBER.VERIFY), block and unblock (STAFF.MEMBER.BLOCK), and act for
//    any flat (they inherit the residents' permissions society-wide);
//  - SECRETARY and above add and edit society staff with shift and salary (STAFF.SOCIETY.MANAGE);
//  - GUARD and above look people up for the gate (STAFF.ENTRY.VIEW), without phone, ID, code or salary.
@RestController
class StaffController(
    private val staffService: StaffService,
    private val flatService: FlatService,
    private val accessService: AccessService,
) {
    // ---- Registry ----

    @GetMapping("/api/societies/{societyId}/staff")
    @RequiresPermission(Permissions.STAFF_DIRECTORY_VIEW)
    fun directory(
        @PathVariable societyId: Long,
        @RequestParam(required = false) kind: StaffKind?,
        @RequestParam(required = false) status: StaffStatus?,
        @RequestParam(required = false) type: StaffType?,
        @RequestParam(required = false) blocked: Boolean?,
        @RequestParam(required = false) q: String?,
    ): List<StaffResponse> {
        val access = accessService.current()
        requireSocietyWide(access, Permissions.STAFF_DIRECTORY_VIEW, societyId)
        val people = staffService.directory(societyId, DirectoryFilter(kind, status, type, blocked, q))
        return respond(access, people)
    }

    // The flat's staff: who works for it now, and with includeEnded also who did.
    @GetMapping("/api/flats/{flatId}/staff")
    @RequiresPermission(Permissions.STAFF_MEMBER_VIEW)
    fun ofFlat(@PathVariable flatId: Long, @RequestParam(defaultValue = "false") includeEnded: Boolean): List<StaffResponse> {
        val access = accessService.current()
        requireOnFlat(access, Permissions.STAFF_MEMBER_VIEW, flatId)
        val people = staffService.ofFlat(flatId, includeEnded)
        // On a flat's page only that flat's links are shown, whoever looks.
        return respond(access, people) { links -> links.filter { it.flatId == flatId && (includeEnded || it.active) } }
    }

    // Before adding help: is this phone already registered in the society?
    @GetMapping("/api/societies/{societyId}/staff/lookup")
    @RequiresPermission(Permissions.STAFF_MEMBER_CREATE)
    fun lookup(
        @PathVariable societyId: Long,
        @RequestParam phone: String,
        @RequestParam(required = false) flatId: Long?,
    ): StaffLookupResponse {
        accessService.current().requireIn(Permissions.STAFF_MEMBER_CREATE, societyId)
        val staff = staffService.lookup(societyId, phone) ?: throw NoSuchElementException("Nobody is registered with this phone number")
        val linked = flatId != null && staffService.details(staff.id!!).links.any { it.active && it.flatId == flatId }
        return StaffLookupResponse(
            id = staff.id!!,
            name = staff.name,
            staffType = staff.staffType,
            photoUrl = staff.photoKey?.let { "/api/staff/${staff.id}/photo" },
            verified = staff.status == StaffStatus.VERIFIED,
            blocked = staff.blocked,
            linkedToFlat = linked,
        )
    }

    // ---- Domestic help ----

    @PostMapping("/api/flats/{flatId}/staff", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.STAFF_MEMBER_CREATE)
    fun addHelp(
        @PathVariable flatId: Long,
        @Valid @ModelAttribute request: AddHelpRequest,
        @RequestPart("photo", required = false) photo: MultipartFile?,
        @RequestPart("idProof", required = false) idProof: MultipartFile?,
    ): StaffResponse {
        val access = accessService.current()
        val societyId = requireOnFlat(access, Permissions.STAFF_MEMBER_CREATE, flatId)
        val details = staffService.addHelp(
            flatId,
            AddHelpCommand(
                name = request.name!!,
                phone = request.phone!!,
                staffType = request.staffType!!,
                idType = request.idType,
                idNumber = request.idNumber?.ifBlank { null },
                link = request.link(),
                photo = photo?.upload(),
                idProof = idProof?.upload(),
            ),
            actor(access, societyId),
        )
        return single(access, details.staff.id!!)
    }

    @PostMapping("/api/flats/{flatId}/staff/{staffId}/link")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.STAFF_MEMBER_CREATE)
    fun link(@PathVariable flatId: Long, @PathVariable staffId: Long, @RequestBody(required = false) request: LinkRequest?): StaffResponse {
        val access = accessService.current()
        val societyId = requireOnFlat(access, Permissions.STAFF_MEMBER_CREATE, flatId)
        staffService.link(flatId, staffId, (request ?: LinkRequest()).details(), actor(access, societyId))
        return single(access, staffId)
    }

    @PutMapping("/api/flats/{flatId}/staff/{staffId}/link")
    @RequiresPermission(Permissions.STAFF_MEMBER_UPDATE)
    fun updateLink(@PathVariable flatId: Long, @PathVariable staffId: Long, @RequestBody request: LinkRequest): StaffResponse {
        val access = accessService.current()
        requireOnFlat(access, Permissions.STAFF_MEMBER_UPDATE, flatId)
        requireSameSociety(staffId, flatId)
        staffService.updateLink(flatId, staffId, request.details())
        return single(access, staffId)
    }

    @PostMapping("/api/flats/{flatId}/staff/{staffId}/link/end")
    @RequiresPermission(Permissions.STAFF_MEMBER_UPDATE)
    fun endLink(@PathVariable flatId: Long, @PathVariable staffId: Long): StaffResponse {
        val access = accessService.current()
        val societyId = requireOnFlat(access, Permissions.STAFF_MEMBER_UPDATE, flatId)
        requireSameSociety(staffId, flatId)
        staffService.endLink(flatId, staffId, actor(access, societyId))
        return single(access, staffId)
    }

    // ---- Society staff ----

    @PostMapping("/api/societies/{societyId}/staff/society")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.STAFF_SOCIETY_MANAGE)
    fun addSocietyStaff(@PathVariable societyId: Long, @Valid @RequestBody request: AddSocietyStaffRequest): StaffResponse {
        val access = accessService.current()
        requireSocietyWide(access, Permissions.STAFF_SOCIETY_MANAGE, societyId)
        val details = staffService.addSocietyStaff(
            societyId,
            AddSocietyStaffCommand(
                name = request.name!!,
                phone = request.phone!!,
                staffType = request.staffType!!,
                idType = request.idType,
                idNumber = request.idNumber?.ifBlank { null },
                details = request.details(),
            ),
            actor(access, societyId),
        )
        return single(access, details.staff.id!!)
    }

    // ---- One person ----

    @GetMapping("/api/staff/{id}")
    fun get(@PathVariable id: Long): StaffResponse = single(accessService.current(), id)

    // Name, type, phone and ID; employment details for society staff (secretary). A resident changes
    // only help they added that isn't verified yet; a rejected person goes back for verification.
    @PutMapping("/api/staff/{id}")
    @RequiresPermission(Permissions.STAFF_MEMBER_UPDATE)
    fun update(@PathVariable id: Long, @RequestBody request: UpdateStaffRequest): StaffResponse {
        val access = accessService.current()
        val actor = editor(access, id)
        staffService.update(
            id,
            UpdateStaffCommand(
                name = request.name,
                phone = request.phone,
                staffType = request.staffType,
                idType = request.idType,
                idNumber = request.idNumber?.ifBlank { null },
                society = request.society?.details(),
            ),
            actor,
        )
        return single(access, id)
    }

    @PutMapping("/api/staff/{id}/photo", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @RequiresPermission(Permissions.STAFF_MEMBER_UPDATE)
    fun setPhoto(@PathVariable id: Long, @RequestPart("file") file: MultipartFile): StaffResponse {
        val access = accessService.current()
        staffService.setPhoto(id, file.required(), editor(access, id))
        return single(access, id)
    }

    @PutMapping("/api/staff/{id}/id-proof", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @RequiresPermission(Permissions.STAFF_MEMBER_UPDATE)
    fun setIdProof(@PathVariable id: Long, @RequestPart("file") file: MultipartFile): StaffResponse {
        val access = accessService.current()
        staffService.setIdProof(id, file.required(), editor(access, id))
        return single(access, id)
    }

    // Anyone who may see the person, plus residents recognising them from a phone lookup.
    @GetMapping("/api/staff/{id}/photo")
    fun photo(@PathVariable id: Long): ResponseEntity<ByteArray> {
        val access = accessService.current()
        val staff = staffService.get(id)
        if (viewOf(access, staff) == null && !access.can(Permissions.STAFF_MEMBER_CREATE, staff.societyId)) {
            throw AccessDeniedException("You cannot see this person")
        }
        val photo = staffService.photo(id)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(photo.contentType))
            .cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .body(photo.data)
    }

    // The committee only.
    @GetMapping("/api/staff/{id}/id-proof")
    @RequiresPermission(Permissions.STAFF_MEMBER_VERIFY)
    fun idProof(@PathVariable id: Long): ResponseEntity<ByteArray> {
        requireSocietyWide(accessService.current(), Permissions.STAFF_MEMBER_VERIFY, staffService.societyOf(id))
        val (staff, file) = staffService.idProof(id)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(file.contentType))
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.inline().filename(staff.idProofName ?: "id-proof-$id", Charsets.UTF_8).build().toString(),
            )
            .cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .body(file.data)
    }

    // For printing the ID card: the committee, the secretary (society staff) and the flats they work for.
    @GetMapping("/api/staff/{id}/card")
    fun card(@PathVariable id: Long): StaffCardResponse {
        val access = accessService.current()
        val staff = staffService.get(id)
        val view = viewOf(access, staff)
        if (view == null || view == StaffView.GATE) throw AccessDeniedException("You cannot print this person's card")
        val active = staffService.details(id).links.filter { it.active }
        return StaffCardResponse(
            id = id,
            name = staff.name,
            staffType = staff.staffType,
            kind = staff.kind,
            designation = staff.designation,
            societyName = staffService.societyName(staff.societyId),
            entryCode = staff.entryCode,
            qrPayload = "STAFF:${staff.societyId}:${staff.entryCode}",
            photoUrl = staff.photoKey?.let { "/api/staff/$id/photo" },
            status = staff.status,
            blocked = staff.blocked,
            flats = staffService.flatLabels(active.map { it.flatId }).values.sorted(),
        )
    }

    // ---- Committee ----

    @PostMapping("/api/staff/{id}/verify")
    @RequiresPermission(Permissions.STAFF_MEMBER_VERIFY)
    fun verify(@PathVariable id: Long): StaffResponse = committeeAction(id, Permissions.STAFF_MEMBER_VERIFY) { actor ->
        staffService.verify(id, actor)
    }

    @PostMapping("/api/staff/{id}/reject")
    @RequiresPermission(Permissions.STAFF_MEMBER_VERIFY)
    fun reject(@PathVariable id: Long, @Valid @RequestBody request: ReasonRequest): StaffResponse =
        committeeAction(id, Permissions.STAFF_MEMBER_VERIFY) { actor -> staffService.reject(id, request.reason!!, actor) }

    @PostMapping("/api/staff/{id}/block")
    @RequiresPermission(Permissions.STAFF_MEMBER_BLOCK)
    fun block(@PathVariable id: Long, @Valid @RequestBody request: ReasonRequest): StaffResponse =
        committeeAction(id, Permissions.STAFF_MEMBER_BLOCK) { actor -> staffService.block(id, request.reason!!, actor) }

    @PostMapping("/api/staff/{id}/unblock")
    @RequiresPermission(Permissions.STAFF_MEMBER_BLOCK)
    fun unblock(@PathVariable id: Long, @RequestBody(required = false) request: OptionalReasonRequest?): StaffResponse =
        committeeAction(id, Permissions.STAFF_MEMBER_BLOCK) { actor -> staffService.unblock(id, request?.reason, actor) }

    @PostMapping("/api/staff/{id}/regenerate-code")
    @RequiresPermission(Permissions.STAFF_MEMBER_VERIFY)
    fun regenerateCode(@PathVariable id: Long): StaffResponse =
        committeeAction(id, Permissions.STAFF_MEMBER_VERIFY) { actor -> staffService.regenerateCode(id, actor) }

    // ---- Helpers ----

    private fun committeeAction(id: Long, permission: String, action: (StaffActor) -> Unit): StaffResponse {
        val access = accessService.current()
        val societyId = staffService.societyOf(id)
        requireSocietyWide(access, permission, societyId)
        action(actor(access, societyId))
        return single(access, id)
    }

    // A person as the caller may see them, with the block history for the committee.
    private fun single(access: Access, id: Long): StaffResponse {
        val details = staffService.details(id)
        val staff = details.staff
        val view = viewOf(access, staff, details.links) ?: throw AccessDeniedException("You cannot see this person")
        val links = visibleLinks(access, view, details.links)
        val history = if (view == StaffView.FULL) staffService.blockHistory(id) else null
        val people = listOfNotNull(staff.createdBy, staff.verifiedBy, staff.blockedBy) + links.map { it.addedBy } + history.orEmpty().map { it.byUser }
        return StaffResponse.from(
            staff, links, view,
            staffService.flatLabels(links.map { it.flatId }),
            staffService.names(people),
            seesSalary = seesSalary(access, staff.societyId),
            history = history,
        )
    }

    private fun respond(
        access: Access,
        people: List<StaffDetails>,
        narrow: (List<StaffFlatLink>) -> List<StaffFlatLink> = { it },
    ): List<StaffResponse> {
        val shown = people.mapNotNull { d ->
            val view = viewOf(access, d.staff, d.links) ?: return@mapNotNull null
            Triple(d.staff, view, narrow(visibleLinks(access, view, d.links)))
        }
        val labels = staffService.flatLabels(shown.flatMap { (_, _, links) -> links.map { it.flatId } })
        val names = staffService.names(
            shown.flatMap { (s, _, links) -> listOfNotNull(s.createdBy, s.verifiedBy, s.blockedBy) + links.map { it.addedBy } }
        )
        val salary = people.firstOrNull()?.let { seesSalary(access, it.staff.societyId) } ?: false
        return shown.map { (staff, view, links) -> StaffResponse.from(staff, links, view, labels, names, seesSalary = salary) }
    }

    private fun viewOf(access: Access, staff: StaffMember, links: List<StaffFlatLink>? = null): StaffView? {
        val societyId = staff.societyId
        if (access.canSocietyWide(Permissions.STAFF_DIRECTORY_VIEW, societyId)) return StaffView.FULL
        if (staff.kind == StaffKind.SOCIETY && access.canSocietyWide(Permissions.STAFF_SOCIETY_MANAGE, societyId)) return StaffView.FULL
        val own = access.flatsWith(Permissions.STAFF_MEMBER_VIEW)
        val all = links ?: staffService.details(staff.id!!).links
        if (own.isNotEmpty() && all.any { it.flatId in own } && access.can(Permissions.STAFF_MEMBER_VIEW, societyId)) return StaffView.FLAT
        if (access.canSocietyWide(Permissions.STAFF_ENTRY_VIEW, societyId)) return StaffView.GATE
        return null
    }

    private fun visibleLinks(access: Access, view: StaffView, links: List<StaffFlatLink>): List<StaffFlatLink> = when (view) {
        StaffView.FULL -> links
        StaffView.FLAT -> access.flatsWith(Permissions.STAFF_MEMBER_VIEW).let { own -> links.filter { it.flatId in own } }
        StaffView.GATE -> links.filter { it.active }
    }

    private fun seesSalary(access: Access, societyId: Long) = access.canSocietyWide(Permissions.STAFF_SOCIETY_MANAGE, societyId)

    // The caller must hold STAFF.MEMBER.UPDATE in the person's society (on any flat); the service decides
    // whether this person is theirs to change.
    private fun editor(access: Access, staffId: Long): StaffActor {
        val societyId = staffService.societyOf(staffId)
        access.requireIn(Permissions.STAFF_MEMBER_UPDATE, societyId)
        return actor(access, societyId)
    }

    private fun actor(access: Access, societyId: Long) = StaffActor(
        userId = access.userId,
        committee = access.canSocietyWide(Permissions.STAFF_MEMBER_VERIFY, societyId),
        manager = access.canSocietyWide(Permissions.STAFF_SOCIETY_MANAGE, societyId),
    )

    // Returns the flat's society.
    private fun requireOnFlat(access: Access, permission: String, flatId: Long): Long {
        val societyId = flatService.societyIdOf(flatId)
        if (!access.canOnFlat(permission, societyId, flatId)) throw AccessDeniedException("You can only manage staff of your own flat")
        return societyId
    }

    private fun requireSocietyWide(access: Access, permission: String, societyId: Long) {
        if (!access.canSocietyWide(permission, societyId)) throw AccessDeniedException("Missing permission: $permission for this society")
    }

    private fun requireSameSociety(staffId: Long, flatId: Long) {
        if (staffService.societyOf(staffId) != flatService.societyIdOf(flatId)) throw NoSuchElementException("Staff member $staffId not found")
    }

    private fun MultipartFile.upload(): Upload? = takeUnless { it.isEmpty }?.let { Upload(it.bytes, it.originalFilename) }

    private fun MultipartFile.required(): Upload = upload() ?: throw IllegalArgumentException("The file is empty")
}
