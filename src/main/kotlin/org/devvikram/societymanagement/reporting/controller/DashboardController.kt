package org.devvikram.societymanagement.reporting.controller

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.reporting.dto.DashboardResponse
import org.devvikram.societymanagement.reporting.service.DashboardService
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

// The dashboard's numbers for the caller in one society. Anyone with a role in the society (or a
// platform role) may ask; each part is shown only with the permission its module uses for that data.
@RestController
class DashboardController(
    private val accessService: AccessService,
    private val dashboardService: DashboardService,
) {

    @GetMapping("/api/societies/{societyId}/dashboard")
    fun dashboard(@PathVariable societyId: Long): DashboardResponse {
        val access = accessService.current()
        val member = access.platformPermissions.isNotEmpty() || access.grants.any { it.societyId == societyId }
        if (!member) throw AccessDeniedException("You have no role in this society")
        return dashboardService.dashboard(access, societyId)
    }
}
