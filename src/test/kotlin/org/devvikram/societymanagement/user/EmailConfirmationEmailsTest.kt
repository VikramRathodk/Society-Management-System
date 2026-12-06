package org.devvikram.societymanagement.user

import org.devvikram.societymanagement.subscription.RecordingMailer
import org.devvikram.societymanagement.user.service.EmailConfirmationEmails
import org.devvikram.societymanagement.user.service.EmailConfirmationMail
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// What the confirmation mail says; no Spring needed.
class EmailConfirmationEmailsTest {
    private val mailer = RecordingMailer()
    private val emails = EmailConfirmationEmails(mailer, "Sahvasa")

    @Test
    fun `a first confirmation and a change of address`() {
        emails.on(EmailConfirmationMail("ravi@example.com", "Ravi", "https://sahvasa.test/confirm-email/t1", change = false))
        emails.on(EmailConfirmationMail("new@example.com", "Ravi", "https://sahvasa.test/confirm-email/t2", change = true))
        val (first, change) = mailer.sent
        assertEquals("ravi@example.com", first.to)
        assertEquals("Confirm your email for Sahvasa", first.subject)
        assertContains(first.text, "Please confirm that ravi@example.com is your email address")
        assertContains(first.text, "Confirm your email: https://sahvasa.test/confirm-email/t1")
        assertFalse(first.text.contains("current address"))
        assertContains(change.text, "change the email on your Sahvasa account to new@example.com")
        assertContains(change.text, "we keep using your current address")
        assertContains(change.html!!, "href=\"https://sahvasa.test/confirm-email/t2\"")
    }

    @Test
    fun `a failed send never throws`() {
        mailer.failWith = "535 Authentication failed"
        emails.on(EmailConfirmationMail("ravi@example.com", "Ravi", "https://x/confirm-email/t", change = false))
        assertTrue(mailer.sent.isEmpty())
    }
}
