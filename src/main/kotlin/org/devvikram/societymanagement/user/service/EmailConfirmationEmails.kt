package org.devvikram.societymanagement.user.service

import org.devvikram.societymanagement.notification.MailAction
import org.devvikram.societymanagement.notification.MailLayout
import org.devvikram.societymanagement.notification.Mailer
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

// The "confirm your email" mail sent on Resend and on a change of address. (The first link goes out in
// the welcome mail.) Best-effort: a failure is logged; the person can send it again.
@Component
class EmailConfirmationEmails(
    private val mailer: Mailer,
    @Value("\${app.billing.legal-name:Sahvasa}") private val platformName: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener
    fun on(mail: EmailConfirmationMail) {
        try {
            val lines = listOfNotNull(
                if (mail.change) "You asked to change the email on your $platformName account to ${mail.to}."
                else "Please confirm that ${mail.to} is your email address for $platformName.",
                "The link works once, within 7 days.",
                if (mail.change) "Until you confirm, we keep using your current address." else null,
                "If you didn't ask for this, you can ignore this email.",
            )
            val message = MailLayout.message(
                mail.to, "Confirm your email for $platformName", mail.name, lines,
                listOf(MailAction("Confirm your email", mail.confirmUrl)), platformName,
            )
            val result = mailer.send(message)
            if (!result.sent) log.warn("Confirmation email not sent: {}", result.error)
        } catch (e: Exception) {
            log.warn("Confirmation email failed", e)
        }
    }
}
