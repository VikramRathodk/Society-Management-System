package org.devvikram.societymanagement.subscription.controller

import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.notification.MailMessage
import org.devvikram.societymanagement.notification.Mailer
import org.springframework.beans.factory.annotation.Value
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

data class TestEmailRequest(
    @field:NotBlank @field:Email val to: String?,
)

data class TestEmailResponse(
    val to: String,
    // "smtp" sends for real; "log" only writes the mail to the server log.
    val provider: String,
)

// The platform checks the mail settings (MAIL_PROVIDER, SMTP_*): one short email, sent at once. A failure
// answers 400 with the mail server's own error, so a wrong host, port or key shows on screen.
@RestController
class TestEmailController(
    private val accessService: AccessService,
    private val mailer: Mailer,
    @Value("\${app.mail.provider:log}") private val provider: String,
    @Value("\${app.billing.legal-name:Sahvasa}") private val platformName: String,
) {
    @PostMapping("/api/platform/mail/test")
    fun send(@Valid @RequestBody request: TestEmailRequest): TestEmailResponse {
        accessService.current().requireOnPlatform(Permissions.PLATFORM_BILLING_UPDATE)
        val to = request.to!!.trim()
        val result = mailer.send(
            MailMessage(
                to,
                "$platformName test email",
                "This is a test email from $platformName. If you can read it, email is working.",
                "<p style=\"font-family:Arial,sans-serif\">This is a test email from ${platformName.replace("<", "&lt;")}. " +
                    "If you can read it, email is working.</p>",
            )
        )
        require(result.sent) { "Not sent: ${result.error}" }
        return TestEmailResponse(to, provider)
    }
}
