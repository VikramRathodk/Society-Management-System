package org.devvikram.societymanagement.notification

import jakarta.mail.internet.MimeMultipart
import org.junit.jupiter.api.Test
import org.springframework.mail.javamail.JavaMailSenderImpl
import java.io.ByteArrayOutputStream
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Builds the messages without sending them (no SMTP server needed).
class SmtpMailerTest {
    private val mailer = SmtpMailer(JavaMailSenderImpl(), "no-reply@sahvasa.test")

    private fun raw(m: jakarta.mail.internet.MimeMessage) = ByteArrayOutputStream().also { m.writeTo(it) }.toString(Charsets.UTF_8)

    @Test
    fun `text with HTML is a multipart message carrying both versions`() {
        val mime = mailer.build(MailMessage("anita@example.com", "Welcome ₹", "Hello Anita", "<p>Hello <b>Anita</b></p>"))
        mime.saveChanges()
        assertEquals("anita@example.com", mime.allRecipients.single().toString())
        assertEquals("Welcome ₹", mime.subject)
        assertTrue(mime.content is MimeMultipart)
        val body = raw(mime)
        assertContains(body, "multipart/alternative")
        assertContains(body, "text/plain")
        assertContains(body, "text/html")
        assertContains(body, "Hello <b>Anita</b>")
    }

    @Test
    fun `text alone stays a simple message`() {
        val mime = mailer.build(MailMessage("anita@example.com", "Hi", "Just text"))
        mime.saveChanges()
        assertEquals("Just text", mime.content)
    }
}
