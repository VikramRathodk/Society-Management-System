package org.devvikram.societymanagement.invitation.service

import org.devvikram.societymanagement.notification.MailAction
import org.devvikram.societymanagement.notification.MailLayout
import org.devvikram.societymanagement.notification.Mailer
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Emails the invitation link to the address given with the invitation (the form or the residents sheet), as
// the link is made. After commit and best-effort like every mail: a failure is logged and never undoes the
// invitation, which can still be shared by WhatsApp or QR code. No address, or no fresh link: nothing is sent.
@Component
class InvitationEmails(
    private val mailer: Mailer,
    @Value("\${app.web-base-url}") private val webBaseUrl: String,
    @Value("\${app.billing.legal-name:Sahvasa}") private val platformName: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener
    fun onSent(event: InvitationSent) {
        try {
            val to = event.email ?: return
            val token = event.token ?: return
            val url = "${webBaseUrl.trimEnd('/')}/invite/$token"
            val result = mailer.send(MailLayout.message(to, subject(event), event.personName, lines(event), listOf(MailAction("Accept the invitation", url)), platformName))
            if (!result.sent) log.warn("Invitation email for invitation {} not sent: {}", event.invitationId, result.error)
        } catch (e: Exception) {
            log.warn("Invitation email failed for invitation {}", event.invitationId, e)
        }
    }

    private fun subject(event: InvitationSent) = "You're invited to join ${event.societyName} on $platformName"

    private fun lines(event: InvitationSent): List<String> = listOfNotNull(
        "${event.inviterName} invited you to join ${event.societyName} as ${event.roleName}" +
            (event.flatLabel?.let { " for flat $it" } ?: "") + ".",
        "Open the link to accept. You'll sign in with your mobile number ${event.phone}; the invitation works only with that number.",
        event.expiresAt?.let { "The link is valid until ${DATE.format(it)}." },
        "If you weren't expecting this, you can ignore this email.",
    )

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneId.of("Asia/Kolkata"))
        private val EMAIL = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")

        // Blank means none; trimmed and lower-cased otherwise. Refuses what isn't an address.
        fun normalize(text: String?): String? {
            val trimmed = text?.trim()?.ifEmpty { null } ?: return null
            require(isAddress(trimmed)) { "$trimmed isn't an email address" }
            return trimmed.lowercase()
        }

        fun isAddress(text: String): Boolean = text.length <= 255 && EMAIL.matches(text.trim())
    }
}
