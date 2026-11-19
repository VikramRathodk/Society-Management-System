package org.devvikram.societymanagement.user.service

import org.devvikram.societymanagement.authorization.service.MemberPermissionsChanged
import org.devvikram.societymanagement.notification.PushNotifier
import org.devvikram.societymanagement.user.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

// Tells a person their permissions in a society changed, after commit and best-effort. The client
// reloads its permission set when it sees PERMISSIONS_CHANGED. Role changes notify nobody individually.
@Component
class PermissionNotificationListener(
    private val userRepository: UserRepository,
    private val pushNotifier: PushNotifier,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener
    fun onChanged(event: MemberPermissionsChanged) {
        try {
            val user = userRepository.findById(event.userId)?.takeIf { it.isActive } ?: return
            val token = user.fcmToken ?: return
            pushNotifier.send(
                listOf(token),
                title = "Your permissions changed",
                body = summary(event),
                data = mapOf("type" to "PERMISSIONS_CHANGED", "societyId" to event.societyId.toString()),
            )
        } catch (e: Exception) {
            log.warn("Push notification failed for permissions of user {}", event.userId, e)
        }
    }

    companion object {
        // "Added: Finance voucher create. Removed: Visitor entry export." — at most three each, then "and n more".
        fun summary(event: MemberPermissionsChanged): String = listOfNotNull(
            part("Added", event.granted),
            part("Removed", event.revoked),
        ).joinToString(" ")

        private fun part(label: String, codes: Set<String>): String? {
            if (codes.isEmpty()) return null
            val names = codes.sorted().map(::readable)
            val shown = names.take(3).joinToString(", ")
            val more = if (names.size > 3) " and ${names.size - 3} more" else ""
            return "$label: $shown$more."
        }

        fun readable(code: String): String =
            code.split('.').joinToString(" ") { it.lowercase().replace('_', ' ') }.replaceFirstChar { it.uppercase() }
    }
}
