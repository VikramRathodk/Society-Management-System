package org.devvikram.societymanagement.reporting.controller

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.reporting.dto.ComplaintStatsResponse
import org.devvikram.societymanagement.reporting.dto.FinanceStatsResponse
import org.devvikram.societymanagement.reporting.dto.MaintenanceStatsResponse
import org.devvikram.societymanagement.reporting.dto.ParkingStatsResponse
import org.devvikram.societymanagement.reporting.dto.StaffStatsResponse
import org.devvikram.societymanagement.reporting.dto.VisitorStatsResponse
import org.devvikram.societymanagement.reporting.service.StatsService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

// Series for the Stats page's charts, society-wide roles only (see StatsService for who sees what).
@RestController
@RequestMapping("/api/societies/{societyId}/stats")
class StatsController(
    private val accessService: AccessService,
    private val statsService: StatsService,
) {

    @GetMapping("/maintenance")
    fun maintenance(@PathVariable societyId: Long, @RequestParam(defaultValue = "12") months: Int): MaintenanceStatsResponse =
        statsService.maintenance(accessService.current(), societyId, months)

    @GetMapping("/finance")
    fun finance(@PathVariable societyId: Long, @RequestParam(defaultValue = "12") months: Int): FinanceStatsResponse =
        statsService.finance(accessService.current(), societyId, months)

    @GetMapping("/complaints")
    fun complaints(@PathVariable societyId: Long, @RequestParam(defaultValue = "12") months: Int): ComplaintStatsResponse =
        statsService.complaints(accessService.current(), societyId, months)

    @GetMapping("/visitors")
    fun visitors(@PathVariable societyId: Long, @RequestParam(defaultValue = "30") days: Int): VisitorStatsResponse =
        statsService.visitors(accessService.current(), societyId, days)

    @GetMapping("/staff")
    fun staff(@PathVariable societyId: Long, @RequestParam(defaultValue = "30") days: Int): StaffStatsResponse =
        statsService.staff(accessService.current(), societyId, days)

    @GetMapping("/parking")
    fun parking(@PathVariable societyId: Long): ParkingStatsResponse =
        statsService.parking(accessService.current(), societyId)
}
