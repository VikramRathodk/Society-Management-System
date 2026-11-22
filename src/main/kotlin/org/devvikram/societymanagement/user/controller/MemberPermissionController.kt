package org.devvikram.societymanagement.user.controller

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.authorization.dto.PermissionChangeRequest
import org.devvikram.societymanagement.authorization.dto.ReasonRequest
import org.devvikram.societymanagement.authorization.model.PermissionChangeLog
import org.devvikram.societymanagement.authorization.service.HistoryFilter
import org.devvikram.societymanagement.authorization.service.MemberPermissionsView
import org.devvikram.societymanagement.authorization.service.SocietyPermissionService
import org.devvikram.societymanagement.common.export.Csv
import org.devvikram.societymanagement.common.export.ReportRange
import org.devvikram.societymanagement.user.service.UserService
import org.springframework.beans.factory.annotation.Value
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class PermissionHistoryEntry(
    val id: Long,
    val targetType: String,
    val role: String?,
    val userId: Long?,
    val userName: String?,
    // Null for a reset.
    val permission: String?,
    val change: String,
    val reason: String?,
    // Null when the system did it (the person left the society).
    val changedById: Long?,
    val changedByName: String?,
    val changedAt: Instant,
)

// What one person may do in a society on top of their roles there, and the society's permission history.
// Lives here because role assignments and names belong to this module; the rules are authorization's
// SocietyPermissionService.
@RestController
class MemberPermissionController(
    private val service: SocietyPermissionService,
    private val userService: UserService,
    private val accessService: AccessService,
    @Value("\${app.report.zone}") private val reportZone: ZoneId,
) {

    @GetMapping("/api/societies/{societyId}/members/{userId}/permissions")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun get(@PathVariable societyId: Long, @PathVariable userId: Long): MemberPermissionsView =
        service.member(accessService.current(), societyId, userId, grantsOf(userId))

    @PutMapping("/api/societies/{societyId}/members/{userId}/permissions")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun change(
        @PathVariable societyId: Long,
        @PathVariable userId: Long,
        @RequestBody request: PermissionChangeRequest,
    ): MemberPermissionsView =
        service.changeMember(accessService.current(), societyId, userId, grantsOf(userId), request.toCommand())

    @PostMapping("/api/societies/{societyId}/members/{userId}/permissions/reset")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun reset(
        @PathVariable societyId: Long,
        @PathVariable userId: Long,
        @RequestBody(required = false) request: ReasonRequest?,
    ): MemberPermissionsView =
        service.resetMember(accessService.current(), societyId, userId, grantsOf(userId), request?.reason)

    // Makes this person's adjustments here the same as the other person's.
    @PostMapping("/api/societies/{societyId}/members/{userId}/permissions/copy-from/{otherUserId}")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun copyFrom(
        @PathVariable societyId: Long,
        @PathVariable userId: Long,
        @PathVariable otherUserId: Long,
        @RequestBody(required = false) request: ReasonRequest?,
    ): MemberPermissionsView {
        val source = userService.getById(otherUserId)
        val sourceGrants = userService.getRoles(otherUserId).map { it.toGrant() }
        return service.copyMember(
            accessService.current(), societyId, userId, grantsOf(userId), otherUserId, sourceGrants,
            request?.reason ?: "Copied from ${source.name}",
        )
    }

    @PostMapping("/api/societies/{societyId}/members/{userId}/permissions/apply-preset/{presetId}")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun applyPreset(
        @PathVariable societyId: Long,
        @PathVariable userId: Long,
        @PathVariable presetId: Long,
        @RequestBody(required = false) request: ReasonRequest?,
    ): MemberPermissionsView =
        service.applyPreset(accessService.current(), societyId, userId, grantsOf(userId), presetId, request?.reason)

    // Newest first; from/to are local days (inclusive). At most 500 lines; the export allows more.
    @GetMapping("/api/societies/{societyId}/permissions/history")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun history(
        @PathVariable societyId: Long,
        @RequestParam(required = false) userId: Long?,
        @RequestParam(required = false) role: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ): List<PermissionHistoryEntry> =
        entries(service.history(accessService.current(), societyId, filter(userId, role, from, to), HISTORY_LIMIT))

    @GetMapping("/api/societies/{societyId}/permissions/history/export")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun export(
        @PathVariable societyId: Long,
        @RequestParam(required = false) userId: Long?,
        @RequestParam(required = false) role: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ): ResponseEntity<ByteArray> {
        val rows = service.history(accessService.current(), societyId, filter(userId, role, from, to), ReportRange.MAX_ROWS + 1)
        ReportRange.requireWithinLimit(rows.size)
        val entries = entries(rows)
        val csv = Csv.write(
            listOf("changed_at", "target", "role", "person", "permission", "change", "reason", "changed_by"),
            entries.map {
                listOf(TIMESTAMP.format(it.changedAt.atZone(reportZone)), it.targetType, it.role, it.userName, it.permission, it.change, it.reason, it.changedByName)
            },
        )
        return Csv.download("permission-history-$societyId.csv", csv)
    }

    private fun filter(userId: Long?, role: String?, from: LocalDate?, to: LocalDate?): HistoryFilter {
        if (from != null && to != null) require(!to.isBefore(from)) { "'to' must not be before 'from'" }
        return HistoryFilter(
            userId = userId,
            role = role?.ifBlank { null },
            from = from?.atStartOfDay(reportZone)?.toInstant(),
            to = to?.plusDays(1)?.atStartOfDay(reportZone)?.toInstant(),
        )
    }

    private fun entries(rows: List<PermissionChangeLog>): List<PermissionHistoryEntry> {
        val names = userService.namesOf(rows.flatMap { listOfNotNull(it.userId, it.changedBy) }.toSet())
        return rows.map {
            PermissionHistoryEntry(
                id = it.id!!,
                targetType = it.targetType.name,
                role = it.roleCode,
                userId = it.userId,
                userName = it.userId?.let(names::get),
                permission = it.permissionCode,
                change = it.change.name,
                reason = it.reason,
                changedById = it.changedBy,
                changedByName = it.changedBy?.let(names::get),
                changedAt = it.changedAt,
            )
        }
    }

    // 404 for an unknown user before any permission answer.
    private fun grantsOf(userId: Long) = userService.getById(userId).run { userService.getRoles(userId).map { it.toGrant() } }

    private companion object {
        const val HISTORY_LIMIT = 500
        val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
