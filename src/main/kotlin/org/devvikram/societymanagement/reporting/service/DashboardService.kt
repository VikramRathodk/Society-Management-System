package org.devvikram.societymanagement.reporting.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.common.exception.PaymentRequiredException
import org.devvikram.societymanagement.complaint.model.ComplaintStatus
import org.devvikram.societymanagement.complaint.service.ComplaintService
import org.devvikram.societymanagement.complaint.service.complaintSearchFor
import org.devvikram.societymanagement.maintenance.service.MaintenanceAudience
import org.devvikram.societymanagement.maintenance.service.MaintenanceReportService
import org.devvikram.societymanagement.parking.model.VehicleStatus
import org.devvikram.societymanagement.parking.model.ViolationStatus
import org.devvikram.societymanagement.parking.service.VehicleService
import org.devvikram.societymanagement.parking.service.ViolationService
import org.devvikram.societymanagement.policy.service.PolicyActor
import org.devvikram.societymanagement.policy.service.PolicyFilter
import org.devvikram.societymanagement.policy.service.PolicyService
import org.devvikram.societymanagement.reporting.dto.ComplaintCounts
import org.devvikram.societymanagement.reporting.dto.DashboardResponse
import org.devvikram.societymanagement.reporting.dto.DuesTotals
import org.devvikram.societymanagement.reporting.dto.VisitorCounts
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.staff.model.StaffStatus
import org.devvikram.societymanagement.staff.service.DirectoryFilter
import org.devvikram.societymanagement.staff.service.StaffGateService
import org.devvikram.societymanagement.staff.service.StaffService
import org.devvikram.societymanagement.user.service.UserService
import org.devvikram.societymanagement.visitor.model.VisitorStatus
import org.devvikram.societymanagement.visitor.service.VisitorService
import org.devvikram.societymanagement.visitor.service.visitorSearchFor
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

// The dashboard's numbers, each computed by the module that owns the data with the same scoping as
// its list endpoint (see docs/modules/dashboard.md). Every part checks the permission its module uses
// and is left out (null) when the caller lacks it or the society's plan doesn't include the module.
// Not transactional on purpose: each module's service runs its own read, so a part that is refused
// can't mark a shared transaction rollback-only and fail the rest.
@Service
class DashboardService(
    private val visitorService: VisitorService,
    private val complaintService: ComplaintService,
    private val maintenanceReports: MaintenanceReportService,
    private val maintenanceAudience: MaintenanceAudience,
    private val userService: UserService,
    private val wingService: WingService,
    private val flatService: FlatService,
    private val policyService: PolicyService,
    private val staffService: StaffService,
    private val staffGateService: StaffGateService,
    private val vehicleService: VehicleService,
    private val violationService: ViolationService,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
) {

    fun dashboard(access: Access, societyId: Long): DashboardResponse = DashboardResponse(
        visitors = part { visitors(access, societyId) },
        complaints = part { complaints(access, societyId) },
        dues = part { dues(access, societyId) },
        users = part { users(access, societyId) },
        wings = part { wings(access, societyId) },
        policiesToApprove = part { policiesToApprove(access, societyId) },
        staffToVerify = part { staffToVerify(access, societyId) },
        staffInside = part { staffInside(access, societyId) },
        vehiclesToApprove = part { vehiclesToApprove(access, societyId) },
        openParkingReports = part { openParkingReports(access, societyId) },
    )

    private fun visitors(access: Access, societyId: Long): VisitorCounts? {
        if (!access.can(Permissions.VISITOR_ENTRY_VIEW, societyId)) return null
        val today = today()
        val loggedToday = visitorSearchFor(
            access, societyId,
            loggedFrom = startOf(today),
            loggedTo = startOf(today.plusDays(1)),
        )
        return VisitorCounts(
            waiting = visitorService.count(visitorSearchFor(access, societyId, VisitorStatus.PENDING)),
            inside = visitorService.count(visitorSearchFor(access, societyId, VisitorStatus.ENTERED)),
            loggedToday = visitorService.count(loggedToday),
        )
    }

    private fun complaints(access: Access, societyId: Long): ComplaintCounts? {
        if (!access.can(Permissions.COMPLAINT_TICKET_VIEW, societyId)) return null
        fun count(status: ComplaintStatus) = complaintService.count(complaintSearchFor(access, societyId, status))
        return ComplaintCounts(open = count(ComplaintStatus.OPEN), inProgress = count(ComplaintStatus.IN_PROGRESS))
    }

    private fun dues(access: Access, societyId: Long): DuesTotals? {
        val permission = Permissions.MAINTENANCE_BILL_VIEW
        if (!access.can(permission, societyId)) return null
        val flatIds = if (access.canSocietyWide(permission, societyId)) null else maintenanceAudience.ownFlats(access, permission, societyId)
        val dues = maintenanceReports.dues(societyId, today(), flatIds)
        return DuesTotals(
            outstanding = dues.fold(BigDecimal.ZERO.setScale(2)) { sum, flat -> sum + flat.outstanding },
            overdue = dues.fold(BigDecimal.ZERO.setScale(2)) { sum, flat -> sum + flat.overdue },
            flatsWithDues = dues.count { it.outstanding.signum() > 0 }.toLong(),
        )
    }

    private fun users(access: Access, societyId: Long): Long? {
        if (!access.can(Permissions.USER_ACCOUNT_VIEW, societyId)) return null
        return userService.getAllInSocieties(listOf(societyId)).size.toLong()
    }

    private fun wings(access: Access, societyId: Long): Long? {
        val permission = Permissions.FLAT_DIRECTORY_VIEW
        if (!access.can(permission, societyId)) return null
        val wings = wingService.listBySociety(societyId)
        if (access.canSocietyWide(permission, societyId)) return wings.size.toLong()
        val own = access.flatsWith(permission).map { flatService.getById(it).wing.id!! }.toSet()
        return wings.count { it.id in own }.toLong()
    }

    private fun policiesToApprove(access: Access, societyId: Long): Long? {
        if (!access.can(Permissions.POLICY_RULE_APPROVE, societyId) || !access.can(Permissions.POLICY_RULE_VIEW, societyId)) return null
        val viewer = PolicyActor(
            userId = access.userId,
            canDraft = access.canSocietyWide(Permissions.POLICY_RULE_CREATE, societyId),
            canApprove = access.canSocietyWide(Permissions.POLICY_RULE_APPROVE, societyId),
            canSelfApprove = access.canSocietyWide(Permissions.POLICY_RULE_SELF_APPROVE, societyId),
        )
        return policyService.list(societyId, PolicyFilter.AWAITING_APPROVAL, null, null, viewer).size.toLong()
    }

    private fun staffToVerify(access: Access, societyId: Long): Long? {
        if (!access.canSocietyWide(Permissions.STAFF_DIRECTORY_VIEW, societyId)) return null
        return staffService.directory(societyId, DirectoryFilter(status = StaffStatus.PENDING)).size.toLong()
    }

    private fun staffInside(access: Access, societyId: Long): Long? {
        if (!access.canSocietyWide(Permissions.STAFF_ENTRY_VIEW, societyId)) return null
        return staffGateService.inside(societyId).size.toLong()
    }

    private fun vehiclesToApprove(access: Access, societyId: Long): Long? {
        if (!access.canSocietyWide(Permissions.PARKING_ADMIN_VIEW, societyId) ||
            !access.canSocietyWide(Permissions.PARKING_VEHICLE_APPROVE, societyId)
        ) return null
        return vehicleService.list(societyId, VehicleStatus.PENDING, null).size.toLong()
    }

    private fun openParkingReports(access: Access, societyId: Long): Long? {
        if (!access.canSocietyWide(Permissions.PARKING_VIOLATION_DECIDE, societyId)) return null
        return violationService.list(societyId, ViolationStatus.OPEN).size.toLong()
    }

    private fun today(): LocalDate = LocalDate.now(clock.withZone(zone))

    private fun startOf(day: LocalDate) = day.atStartOfDay(zone).toInstant()

    // A module outside the plan (402) or a refusal deeper down (403) hides that part instead of failing
    // the whole dashboard.
    private fun <T> part(compute: () -> T?): T? = try {
        compute()
    } catch (_: PaymentRequiredException) {
        null
    } catch (_: AccessDeniedException) {
        null
    }
}
