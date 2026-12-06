package org.devvikram.societymanagement.onboarding

import org.devvikram.societymanagement.onboarding.service.OnboardingEmails
import org.devvikram.societymanagement.onboarding.service.OnboardingMail
import org.devvikram.societymanagement.onboarding.service.OnboardingMailKind
import org.devvikram.societymanagement.subscription.RecordingMailer
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// What each onboarding email says and links to; no Spring needed.
class OnboardingEmailsTest {
    private val mailer = RecordingMailer()
    private val emails = OnboardingEmails(mailer, "https://sahvasa.test", "Sahvasa")

    private fun mail(kind: OnboardingMailKind, to: String? = "anita@example.com", societyId: Long? = null, reason: String? = null) =
        OnboardingMail(kind, 57, to, "Anita Desai", "9876543210", "Lake View <A&B>", "Pune", societyId, reason)

    @Test
    fun `the welcome email links to the society's setup and says how to sign in`() {
        emails.on(mail(OnboardingMailKind.WELCOME, societyId = 12))
        val sent = mailer.sent.single()
        assertEquals("anita@example.com", sent.to)
        assertEquals("Welcome to Sahvasa: Lake View <A&B> is ready to set up", sent.subject)
        assertContains(sent.text, "Hello Anita Desai,")
        assertContains(sent.text, "you are its Secretary")
        assertContains(sent.text, "Sign in with your mobile number 9876543210")
        assertContains(sent.text, "Continue setup: https://sahvasa.test/societies/12/setup")
        assertContains(sent.text, "Your registration number is 57.")
        // Names are escaped in the HTML version.
        assertContains(sent.html!!, "Lake View &lt;A&amp;B&gt;")
        assertContains(sent.html!!, "href=\"https://sahvasa.test/societies/12/setup\"")
    }

    @Test
    fun `an unconfirmed email gets a confirm button before the setup link`() {
        emails.on(mail(OnboardingMailKind.WELCOME, societyId = 12).copy(confirmUrl = "https://sahvasa.test/confirm-email/abc"))
        val sent = mailer.sent.single()
        assertContains(sent.text, "Please confirm this email address within 7 days.")
        assertContains(sent.text, "Confirm your email: https://sahvasa.test/confirm-email/abc")
        val html = sent.html!!
        assertTrue(html.indexOf("confirm-email/abc") < html.indexOf("societies/12/setup"), "Confirm comes first")
    }

    @Test
    fun `received, approved and rejected say what happens next`() {
        emails.on(mail(OnboardingMailKind.RECEIVED))
        emails.on(mail(OnboardingMailKind.APPROVED, societyId = 12))
        emails.on(mail(OnboardingMailKind.REJECTED, reason = "Could not reach you"))
        val (received, approved, rejected) = mailer.sent
        assertContains(received.text, "We'll call you on 9876543210")
        assertContains(received.text, "https://sahvasa.test/register-society?number=57")
        // The phone number is never put in a link.
        assertFalse(received.text.contains("phone="))
        assertContains(approved.subject, "is approved")
        assertContains(approved.text, "https://sahvasa.test/societies/12/setup")
        assertContains(rejected.subject, "was not approved")
        assertContains(rejected.text, "Reason: Could not reach you")
    }

    @Test
    fun `no email address means no email, and a failed send never throws`() {
        emails.on(mail(OnboardingMailKind.WELCOME, to = null, societyId = 12))
        emails.on(mail(OnboardingMailKind.WELCOME, to = "  ", societyId = 12))
        assertTrue(mailer.sent.isEmpty())

        mailer.failWith = "535 Authentication failed"
        emails.on(mail(OnboardingMailKind.WELCOME, societyId = 12))
        assertTrue(mailer.sent.isEmpty())
    }
}
