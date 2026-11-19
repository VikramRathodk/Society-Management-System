package org.devvikram.societymanagement.user.controller

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.authorization.dto.PermissionChangeRequest
import org.devvikram.societymanagement.authorization.service.MemberPermissionsView
import org.devvikram.societymanagement.authorization.service.SocietyPermissionService
import org.devvikram.societymanagement.user.service.UserService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

// What one person may do in a society on top of their roles there. Lives here because the person's
// role assignments belong to this module; the rules are authorization's SocietyPermissionService.
@RestController
class MemberPermissionController(
    private val service: SocietyPermissionService,
    private val userService: UserService,
    private val accessService: AccessService,
) {

    @GetMapping("/api/societies/{societyId}/members/{userId}/permissions")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_VIEW)
    fun get(@PathVariable societyId: Long, @PathVariable userId: Long): MemberPermissionsView {
        val access = accessService.current()
        return service.member(access, societyId, userId, grantsOf(userId))
    }

    @PutMapping("/api/societies/{societyId}/members/{userId}/permissions")
    @RequiresPermission(Permissions.SOCIETY_PERMISSION_UPDATE)
    fun change(
        @PathVariable societyId: Long,
        @PathVariable userId: Long,
        @RequestBody request: PermissionChangeRequest,
    ): MemberPermissionsView {
        val access = accessService.current()
        return service.changeMember(access, societyId, userId, grantsOf(userId), request.toCommand())
    }

    // 404 for an unknown user before any permission answer.
    private fun grantsOf(userId: Long) = userService.getById(userId).run { userService.getRoles(userId).map { it.toGrant() } }
}
