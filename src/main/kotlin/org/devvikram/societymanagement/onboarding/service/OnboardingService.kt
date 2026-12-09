package org.devvikram.societymanagement.onboarding.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.invitation.repository.InvitationRepository
import org.devvikram.societymanagement.invitation.service.CreateInvitationCommand
import org.devvikram.societymanagement.invitation.service.InvitationService
import org.devvikram.societymanagement.invitation.service.IssuedInvitation
import org.devvikram.societymanagement.society.model.SocietyStatus
import org.devvikram.societymanagement.society.model.Society
import org.devvikram.societymanagement.society.model.SocietySource
import org.devvikram.societymanagement.society.repository.FlatRepository
import org.devvikram.societymanagement.society.repository.SocietySettingRepository
import org.devvikram.societymanagement.society.repository.WingRepository
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.subscription.service.InvoiceService
import org.devvikram.societymanagement.subscription.service.SubscriptionService
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.devvikram.societymanagement.user.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

// Where a society is in its setup: the required profile and the optional steps, each with what it has
// so far. Optional steps never block going live.
data class Checklist(
    val society: Society,
    val missingProfile: List<String>,
    val wings: Int,
    val flats: Int,
    val residents: Long,
    val residentInvitations: Int,
    val stagedResidents: Int,
    // Picked for the committee in the residents sheet (invited at go-live).
    val stagedCommittee: Int = 0,
    val members: Long,
    val memberInvitations: Int,
    val customizedSettings: Int,
    // Societies are billed: going live starts a plan, chosen in the wizard.
    val billingEnabled: Boolean = false,
) {
    val profileDone get() = missingProfile.isEmpty()
    val structureDone get() = flats > 0
    val residentsDone get() = residents > 0 || residentInvitations > 0 || stagedResidents > 0
    // The secretary alone isn't a committee: someone else holds or has been invited to a society-wide role.
    val committeeDone get() = members + memberInvitations + stagedCommittee >= 2
    val settingsDone get() = customizedSettings > 0
    val stepsDone get() = listOf(profileDone, structureDone, residentsDone, committeeDone, settingsDone).count { it }
    val canGoLive get() = society.isSetup && profileDone
}

data class NewSocietyCommand(
    val name: String,
    val address: String?,
    val complexId: Long?,
    val status: SocietyStatus,
    val secretaryName: String,
    val secretaryPhone: String,
)

data class NewSociety(val society: Society, val invitation: IssuedInvitation)

data class WentLive(val checklist: Checklist, val residentInvitations: SendResult?)

// The plan picked at go-live (billing on), monthly or yearly.
data class PlanChoice(val planId: Long, val yearly: Boolean = false)

@Service
class OnboardingService(
    private val societyService: SocietyService,
    private val wingRepository: WingRepository,
    private val flatRepository: FlatRepository,
    private val settingRepository: SocietySettingRepository,
    private val userRoleRepository: UserRoleRepository,
    private val invitationRepository: InvitationRepository,
    private val invitationService: InvitationService,
    private val residentImportService: ResidentImportService,
    private val userService: UserService,
    private val subscriptionService: SubscriptionService,
    private val invoiceService: InvoiceService,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun checklist(societyId: Long): Checklist {
        val society = societyService.getById(societyId)
        val open = invitationRepository.findOpenBySociety(societyId, clock.instant())
        return Checklist(
            society = society,
            missingProfile = society.missingProfile(),
            wings = wingRepository.findBySocietyId(societyId).size,
            flats = flatRepository.findBySocietyId(societyId).size,
            residents = userRoleRepository.countMembers(societyId, onFlats = true),
            residentInvitations = open.count { it.flat != null },
            stagedResidents = residentImportService.readyCount(societyId),
            stagedCommittee = residentImportService.committeeCount(societyId),
            members = userRoleRepository.countMembers(societyId, onFlats = false),
            memberInvitations = open.count { it.flat == null },
            customizedSettings = settingRepository.findBySociety(societyId).size,
            billingEnabled = subscriptionService.enabled,
        )
    }

    // Platform-led: the super admin creates the society and invites its secretary in one go. If the
    // invitation is refused (e.g. that phone already holds the role) the society isn't created either.
    @Transactional
    fun createWithSecretary(command: NewSocietyCommand, actor: Access): NewSociety {
        val society = societyService.createSociety(command.name, command.address, command.complexId, command.status)
        val invitation = invitationService.create(
            CreateInvitationCommand(society.id!!, command.secretaryPhone, command.secretaryName, "SECRETARY"),
            actor,
        )
        return NewSociety(society, invitation)
    }

    // Going live sends the staged residents sheet (its links are in the result, the only time they exist),
    // and starts the plan chosen for it (checked first, so a plan that doesn't fit stops nothing half-way).
    @Transactional
    fun goLive(societyId: Long, actor: Access, plan: PlanChoice? = null): WentLive {
        requireConfirmedEmail(societyId, actor)
        plan?.let { subscriptionService.checkChoice(societyId, it.planId) }
        societyService.goLive(societyId, actor.userId, clock.instant(), plan?.planId, plan?.yearly ?: false)
        // A paid plan's first period is due today: invoice it now, so it's on the Subscription page at once
        // rather than after the next billing run.
        if (subscriptionService.view(societyId) != null) {
            invoiceService.issueDue(societyId, actor.userId, subscriptionService.today())
        }
        val sent = residentImportService.sendOpen(societyId, actor)
        return WentLive(checklist(societyId), sent)
    }

    // A society registered from the public site goes live only once the person taking it live has confirmed
    // their email: residents will see that person as the contact. The platform (setting a society up on
    // someone's behalf) is not asked.
    private fun requireConfirmedEmail(societyId: Long, actor: Access) {
        val society = societyService.getById(societyId)
        if (!society.isSetup || society.source != SocietySource.SELF_SIGNUP) return
        if (actor.grants.any { it.societyId == null }) return
        val user = userService.getById(actor.userId)
        if (user.emailVerifiedAt != null) return
        throw ConflictException(
            if (user.email == null) "Add and confirm your email before going live."
            else "Confirm your email before going live. Open the link we sent to ${user.email}, or send a new one."
        )
    }
}
