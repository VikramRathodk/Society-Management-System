package org.devvikram.societymanagement.staff.service

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.notification.PushNotifier
import org.devvikram.societymanagement.user.repository.UserRepository
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

// Events carry everything the message needs, so listeners never touch the database for the person.
data class StaffVerificationPending(val staffId: Long, val societyId: Long, val name: String, val flatLabel: String?)

data class StaffReviewed(val staffId: Long, val name: String, val addedBy: Long, val verified: Boolean, val reason: String?)

data class StaffBlocked(val staffId: Long, val name: String, val flatIds: Set<Long>, val reason: String)

// flatIds: the active links that want arrival pushes. time: local HH:mm.
data class StaffMoved(val staffId: Long, val name: String, val flatIds: Set<Long>, val arrived: Boolean, val time: String)

// After commit, best-effort: a failed push is logged, never surfaced to whoever acted.
@Component
class StaffNotificationListener(
    private val userRepository: UserRepository,
    private val userRoleRepository: UserRoleRepository,
    private val accessService: AccessService,
    private val pushNotifier: PushNotifier,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // To everyone who verifies staff in the society.
    @TransactionalEventListener
    fun onPending(event: StaffVerificationPending) = safely("verification pending", event.staffId) {
        val roles = userRoleRepository.findByUserIds(userRoleRepository.findUserIdsBySocietyIds(listOf(event.societyId)))
        val verifiers = roles.groupBy { it.user.id!! }
            .filter { (userId, userRoles) ->
                accessService.accessFor(userId, userRoles.map { it.toGrant() })
                    .canSocietyWide(Permissions.STAFF_MEMBER_VERIFY, event.societyId)
            }
            .keys
        send(
            verifiers,
            title = "Staff to verify",
            body = event.flatLabel?.let { "${event.name} for flat $it" } ?: event.name,
            data = mapOf("type" to "STAFF_VERIFICATION_PENDING", "staffId" to event.staffId.toString()),
        )
    }

    // To the resident who added them.
    @TransactionalEventListener
    fun onReviewed(event: StaffReviewed) = safely("reviewed", event.staffId) {
        send(
            listOf(event.addedBy),
            title = if (event.verified) "Staff verified" else "Staff not verified",
            body = if (event.verified) "${event.name} can now check in at the gate" else "${event.name}: ${event.reason}",
            data = mapOf("type" to if (event.verified) "STAFF_VERIFIED" else "STAFF_REJECTED", "staffId" to event.staffId.toString()),
        )
    }

    // To every resident of the flats they work for.
    @TransactionalEventListener
    fun onBlocked(event: StaffBlocked) = safely("blocked", event.staffId) {
        val residents = event.flatIds.flatMap { userRoleRepository.findByFlatId(it) }.map { it.user.id!! }.toSet()
        send(
            residents,
            title = "Staff blocked",
            body = "The committee blocked ${event.name}: ${event.reason}",
            data = mapOf("type" to "STAFF_BLOCKED", "staffId" to event.staffId.toString()),
        )
    }

    // To the residents of the flats that want to know when their help comes and goes.
    @TransactionalEventListener
    fun onMoved(event: StaffMoved) = safely(if (event.arrived) "arrived" else "left", event.staffId) {
        val residents = event.flatIds.flatMap { userRoleRepository.findByFlatId(it) }.map { it.user.id!! }.toSet()
        send(
            residents,
            title = if (event.arrived) "${event.name} arrived" else "${event.name} left",
            body = if (event.arrived) "Checked in at the gate at ${event.time}" else "Checked out at the gate at ${event.time}",
            data = mapOf("type" to if (event.arrived) "STAFF_ARRIVED" else "STAFF_LEFT", "staffId" to event.staffId.toString()),
        )
    }

    private fun send(userIds: Collection<Long>, title: String, body: String, data: Map<String, String>) {
        if (userIds.isEmpty()) return
        val tokens = userRepository.findAllById(userIds).filter { it.isActive }.mapNotNull { it.fcmToken }.distinct()
        if (tokens.isNotEmpty()) pushNotifier.send(tokens, title = title, body = body, data = data)
    }

    private fun safely(what: String, staffId: Long, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            log.warn("Push notification failed for staff {} {}", staffId, what, e)
        }
    }
}
