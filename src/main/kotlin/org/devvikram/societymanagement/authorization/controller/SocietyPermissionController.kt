package org.devvikram.societymanagement.authorization.controller

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.authorization.dto.PermissionChangeRequest
import org.devvikram.societymanagement.authorization.service.CatalogEntry
import org.devvikram.societymanagement.authorization.service.RolePermissionsView
import org.devvikram.societymanagement.authorization.service.SocietyPermissionService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

// What roles may do in one society (on top of the platform default). People: user module's
// MemberPermissionController. The ceiling rules live in SocietyPermissionService.
@RestController
class SocietyPermissionController(
    private val service: SocietyPermissionService,
    private val accessService: AccessService,
) {

    @GetMapping("/api/societies/{societyId}/permissions/catalog")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun catalog(@PathVariable societyId: Long): List<CatalogEntry> = service.catalog(accessService.current(), societyId)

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
}
