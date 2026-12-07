package org.devvikram.societymanagement.user.service

import org.devvikram.societymanagement.notification.MailAction
import org.devvikram.societymanagement.notification.MailLayout
import org.devvikram.societymanagement.notification.Mailer
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

// "Reset your password" and "Your password was changed" (so a reset nobody asked for is noticed).
// Best-effort like every mail: a failure is logged.
@Component
class PasswordResetEmails(
    private val mailer: Mailer,
    @Value("\${app.web-base-url}") private val webBaseUrl: String,
    @Value("\${app.billing.legal-name:Sahvasa}") private val platformName: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener
    fun on(mail: PasswordMail) {
        try {
            val message = when (mail) {
                is PasswordResetMail -> MailLayout.message(
                    mail.to, "Reset your $platformName password", mail.name,
                    listOf(
                        "Someone asked to reset the password of your $platformName account. If it was you, choose a new password with the button below.",
                        "The link works once, within 30 minutes.",
                        "If you didn't ask for this, ignore this email: your password stays as it is.",
                    ),
                    listOf(MailAction("Choose a new password", mail.resetUrl)), platformName,
                )
                is PasswordChangedMail -> MailLayout.message(
                    mail.to, "Your $platformName password was changed", mail.name,
                    listOf(
                        "The password of your $platformName account was just changed, and every device signed in before was signed out.",
                        "If this wasn't you, reset your password straight away, and tell your society's secretary.",
                    ),
                    listOf(MailAction("Reset my password", "$webBaseUrl/forgot-password")), platformName,
                )
            }
            val result = mailer.send(message)
            if (!result.sent) log.warn("Password email not sent: {}", result.error)
        } catch (e: Exception) {
            log.warn("Password email failed", e)
        }
    }
}
