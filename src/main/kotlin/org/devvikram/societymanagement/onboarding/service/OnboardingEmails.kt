package org.devvikram.societymanagement.onboarding.service

import org.devvikram.societymanagement.notification.MailAction
import org.devvikram.societymanagement.notification.MailLayout
import org.devvikram.societymanagement.notification.Mailer
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

enum class OnboardingMailKind {
    // Registered and approved at once (auto-approve): welcome, with the link to set up.
    WELCOME,
    // Waiting for the platform (auto-approve off).
    RECEIVED,
    // Approved by the platform.
    APPROVED,
    // Not approved, with the reason.
    REJECTED,
}

// Published by SocietyApplicationService; mailed only after the registration committed, so a rolled-back
// registration never sends anything. Carries everything the mail needs (nothing is read afterwards).
data class OnboardingMail(
    val kind: OnboardingMailKind,
    val applicationId: Long,
    val to: String?,
    val name: String,
    val phone: String,
    val societyName: String,
    val city: String,
    val societyId: Long? = null,
    val reason: String? = null,
    // The link that confirms the applicant's email, while it still needs confirming (welcome and approved).
    val confirmUrl: String? = null,
)

// Emails to the person who registered a society: a welcome with the setup link, or (with manual approval)
// "received", "approved" and "not approved". Best-effort like every mail: a failure is logged and never
// undoes the registration. Someone without an email address gets nothing.
@Component
class OnboardingEmails(
    private val mailer: Mailer,
    @Value("\${app.web-base-url}") private val webBaseUrl: String,
    @Value("\${app.billing.legal-name:Sahvasa}") private val platformName: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener
    fun on(mail: OnboardingMail) {
        try {
            val to = mail.to?.trim()?.ifEmpty { null } ?: return
            val (subject, lines, actions) = content(mail)
            val result = mailer.send(MailLayout.message(to, subject, mail.name, lines, actions, platformName))
            if (!result.sent) log.warn("Onboarding email {} for registration {} not sent: {}", mail.kind, mail.applicationId, result.error)
        } catch (e: Exception) {
            log.warn("Onboarding email failed", e)
        }
    }

    private fun content(mail: OnboardingMail): Triple<String, List<String>, List<MailAction>> {
        val society = mail.societyName
        val setup = MailAction("Continue setup", "$webBaseUrl/societies/${mail.societyId}/setup")
        val signIn = "Sign in with your mobile number ${mail.phone} and the password you chose."
        val steps = "Next: add your wings and flats, invite residents and set up maintenance. Your society goes live " +
            "for residents only when you choose \"Go live\"."
        // An unconfirmed email: the main button confirms it, setup comes second.
        val confirm = mail.confirmUrl?.let { MailAction("Confirm your email", it) }
        val confirmLine = "Please confirm this email address within 7 days. You can set up your society now; it can go " +
            "live once your email is confirmed."
        val setupActions = listOfNotNull(confirm, setup)
        return when (mail.kind) {
            OnboardingMailKind.WELCOME -> Triple(
                "Welcome to $platformName: $society is ready to set up",
                listOfNotNull(
                    "$society, ${mail.city} is registered on $platformName, and you are its Secretary.",
                    confirm?.let { confirmLine },
                    signIn,
                    steps,
                    "Your registration number is ${mail.applicationId}.",
                ),
                setupActions,
            )
            OnboardingMailKind.RECEIVED -> Triple(
                "We've received your registration for $society",
                listOf(
                    "Thank you for registering $society, ${mail.city} on $platformName.",
                    "We'll call you on ${mail.phone} to confirm the details, usually within one working day.",
                    "Your registration number is ${mail.applicationId}. Check its status any time with this number and your mobile number.",
                ),
                listOf(MailAction("Check the status", "$webBaseUrl/register-society?number=${mail.applicationId}")),
            )
            OnboardingMailKind.APPROVED -> Triple(
                "$society is approved: start setting it up",
                listOfNotNull(
                    "Good news: your registration for $society, ${mail.city} is approved, and you are its Secretary.",
                    confirm?.let { confirmLine },
                    signIn,
                    steps,
                ),
                setupActions,
            )
            OnboardingMailKind.REJECTED -> Triple(
                "Your registration for $society was not approved",
                listOf(
                    "We couldn't approve your registration ${mail.applicationId} for $society, ${mail.city}.",
                    "Reason: ${mail.reason}",
                    "If something was wrong, you can register again, or reply to this email.",
                ),
                listOf(MailAction("Register again", "$webBaseUrl/register-society")),
            )
        }
    }
}
