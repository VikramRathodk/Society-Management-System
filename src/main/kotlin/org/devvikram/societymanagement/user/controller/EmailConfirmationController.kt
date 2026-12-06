package org.devvikram.societymanagement.user.controller

import jakarta.validation.Valid
import org.devvikram.societymanagement.user.dto.ConfirmEmailRequest
import org.devvikram.societymanagement.user.dto.EmailStatusResponse
import org.devvikram.societymanagement.user.service.EmailConfirmationService
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// Opening a confirmation link. Public: it works signed out, on any device; the token is the proof.
// The token goes in the body, not the path, so it does not end up in access logs.
@RestController
@RequestMapping("/api/email-confirmations")
class EmailConfirmationController(
    private val emailConfirmations: EmailConfirmationService,
) {
    @PostMapping("/confirm")
    fun confirm(@Valid @RequestBody request: ConfirmEmailRequest): EmailStatusResponse =
        EmailStatusResponse.from(emailConfirmations.confirm(request.token))
}
