package org.devvikram.societymanagement.invitation

import org.devvikram.societymanagement.invitation.service.InvitationEmails
import org.devvikram.societymanagement.invitation.service.InvitationSent
import org.devvikram.societymanagement.subscription.RecordingMailer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// What the invitation email says and links to; no Spring needed.
class InvitationEmailsTest {
    private val mailer = RecordingMailer()
    private val emails = InvitationEmails(mailer, "https://sahvasa.test/", "Sahvasa")

    private fun sent(email: String? = "priya@example.com", token: String? = "tok123", flat: String? = "A-101") = InvitationSent(
        invitationId = 9, phone = "9876543210", inviterName = "Kiran Sawant", roleName = "Resident",
        societyName = "Lake View <A&B>", email = email, token = token, personName = "Priya", flatLabel = flat,
        expiresAt = Instant.parse("2026-12-20T10:00:00Z"),
    )

    @Test
    fun `the email carries the link, who invited them, the flat and how to sign in`() {
        emails.onSent(sent())
        val mail = mailer.sent.single()
        assertEquals("priya@example.com", mail.to)
        assertEquals("You're invited to join Lake View <A&B> on Sahvasa", mail.subject)
        assertContains(mail.text, "Hello Priya,")
        assertContains(mail.text, "Kiran Sawant invited you to join Lake View <A&B> as Resident for flat A-101.")
        assertContains(mail.text, "your mobile number 9876543210")
        assertContains(mail.text, "valid until 20 Dec 2026")
        assertContains(mail.text, "Accept the invitation: https://sahvasa.test/invite/tok123")
        assertContains(mail.html!!, "href=\"https://sahvasa.test/invite/tok123\"")
        assertContains(mail.html!!, "Lake View &lt;A&amp;B&gt;")
    }

    @Test
    fun `a role without a flat says just the role`() {
        emails.onSent(sent(flat = null).copy(roleName = "Chairman"))
        assertContains(mailer.sent.single().text, "as Chairman.")
        assertFalse(mailer.sent.single().text.contains("for flat"))
    }

    @Test
    fun `no address or no fresh link means no email, and a failed send never throws`() {
        emails.onSent(sent(email = null))
        emails.onSent(sent(token = null))
        assertTrue(mailer.sent.isEmpty())

        mailer.failWith = "535 Authentication failed"
        emails.onSent(sent())
        assertTrue(mailer.sent.isEmpty())
    }

    @Test
    fun `addresses are trimmed and lower-cased, blanks are none, anything else is refused`() {
        assertEquals("priya@example.com", InvitationEmails.normalize("  Priya@Example.COM "))
        assertNull(InvitationEmails.normalize("   "))
        assertNull(InvitationEmails.normalize(null))
        assertThrows<IllegalArgumentException> { InvitationEmails.normalize("priya at example") }
        assertThrows<IllegalArgumentException> { InvitationEmails.normalize("priya@example") }
    }
}
