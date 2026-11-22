package org.devvikram.societymanagement.authorization.controller

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.authorization.dto.PermissionChangeRequest
import org.devvikram.societymanagement.authorization.dto.PresetRequest
import org.devvikram.societymanagement.authorization.dto.ReasonRequest
import org.devvikram.societymanagement.authorization.service.CatalogEntry
import org.devvikram.societymanagement.authorization.service.PermissionPresetService
import org.devvikram.societymanagement.authorization.service.PresetView
import org.devvikram.societymanagement.authorization.service.RolePermissionsView
import org.devvikram.societymanagement.authorization.service.SocietyPermissionService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// What roles may do in one society (on top of the platform default), and the society's presets. People
// and the history: user module's MemberPermissionController. The rules live in SocietyPermissionService.
@RestController
class SocietyPermissionController(
    private val service: SocietyPermissionService,
    private val presetService: PermissionPresetService,
    private val accessService: AccessService,
) {

    @GetMapping("/api/societies/{societyId}/permissions/catalog")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun catalog(@PathVariable societyId: Long): List<CatalogEntry> = service.catalog(accessService.current(), societyId)

    // ---- Roles ----

    @GetMapping("/api/societies/{societyId}/roles/permissions")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun roles(@PathVariable societyId: Long): List<RolePermissionsView> = service.roles(accessService.current(), societyId)

    @GetMapping("/api/societies/{societyId}/roles/{code}/permissions")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun role(@PathVariable societyId: Long, @PathVariable code: String): RolePermissionsView =
        service.role(accessService.current(), societyId, code)

    @PutMapping("/api/societies/{societyId}/roles/{code}/permissions")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun changeRole(
        @PathVariable societyId: Long,
        @PathVariable code: String,
        @RequestBody request: PermissionChangeRequest,
    ): RolePermissionsView = service.changeRole(accessService.current(), societyId, code, request.toCommand())

    @PostMapping("/api/societies/{societyId}/roles/{code}/permissions/reset")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun resetRole(
        @PathVariable societyId: Long,
        @PathVariable code: String,
        @RequestBody(required = false) request: ReasonRequest?,
    ): RolePermissionsView = service.resetRole(accessService.current(), societyId, code, request?.reason)

    // ---- Presets ----

    @GetMapping("/api/societies/{societyId}/permission-presets")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun presets(@PathVariable societyId: Long): List<PresetView> = presetService.list(accessService.current(), societyId)

    @PostMapping("/api/societies/{societyId}/permission-presets")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun createPreset(@PathVariable societyId: Long, @RequestBody request: PresetRequest): PresetView =
        presetService.create(accessService.current(), societyId, request.toInput())

    @PutMapping("/api/permission-presets/{id}")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun updatePreset(@PathVariable id: Long, @RequestBody request: PresetRequest): PresetView =
        presetService.update(accessService.current(), id, request.toInput())

    @DeleteMapping("/api/permission-presets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun deletePreset(@PathVariable id: Long) = presetService.delete(accessService.current(), id)
}
