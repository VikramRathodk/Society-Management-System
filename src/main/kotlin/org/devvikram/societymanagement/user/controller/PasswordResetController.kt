package org.devvikram.societymanagement.user.controller

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.devvikram.societymanagement.user.service.PasswordResetService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

data class ForgotPasswordRequest(@field:NotBlank @field:Size(max = 255) val login: String)

// BCrypt only reads the first 72 bytes, so a longer password would silently be truncated.
data class ResetPasswordWithLinkRequest(
    @field:NotBlank val token: String,
    @field:NotBlank @field:Size(min = 8, max = 72) val newPassword: String,
)

data class ForgotPasswordResponse(val message: String)

// Public (under /api/auth): for people who can't sign in. The token goes in the body, not the path,
// so it does not end up in access logs.
@RestController
@RequestMapping("/api/auth/password-reset")
class PasswordResetController(private val passwordResets: PasswordResetService) {

    // The same answer whether or not an account matches.
    @PostMapping("/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun request(@Valid @RequestBody request: ForgotPasswordRequest, http: HttpServletRequest): ForgotPasswordResponse {
        passwordResets.request(request.login, http.remoteAddr)
        return ForgotPasswordResponse(
            "If an account with a confirmed email matches, we've sent it a link to reset the password. " +
                "It works for 30 minutes. No email? Ask your society's secretary to set a new password for you."
        )
    }

    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun confirm(@Valid @RequestBody request: ResetPasswordWithLinkRequest) {
        passwordResets.reset(request.token, request.newPassword)
    }
}
