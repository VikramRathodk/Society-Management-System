package org.devvikram.societymanagement.user

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.PasswordChangedMail
import org.devvikram.societymanagement.user.service.PasswordResetMail
import org.devvikram.societymanagement.user.service.UserService
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// "Forgot password?": a link to the confirmed email, the same answer for everyone, limits, and every
// session signed in before a password change stops working. Same annotations as the other integration
// tests, so they share one context.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
@RecordApplicationEvents
class PasswordResetIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var events: ApplicationEvents
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var entityManager: EntityManager

    private lateinit var ip: String

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    @BeforeEach
    fun setUp() {
        ip = "10.${(0..255).random()}.${(0..255).random()}.${(1..254).random()}"
    }

    private fun send(path: String, body: String, token: String? = null): ResultActions {
        val builder = post(path).with { it.remoteAddr = ip; it }.contentType(MediaType.APPLICATION_JSON).content(body)
        token?.let { builder.header("Authorization", "Bearer $it") }
        return mockMvc.perform(builder)
    }

    private fun forgot(login: String) = send("/api/auth/password-reset/request", """{"login":"$login"}""")
    private fun reset(token: String, password: String) =
        send("/api/auth/password-reset/confirm", """{"token":"$token","newPassword":"$password"}""")
    private fun login(phone: String, password: String) =
        send("/api/auth/login", """{"phone":"$phone","password":"$password"}""")

    private fun resetLinks() = events.stream(PasswordResetMail::class.java).toList()
    private fun tokenOf(mail: PasswordResetMail) = mail.resetUrl.substringAfterLast("/reset-password/")

    // An account with a confirmed email (or none), signing in with "old-password".
    private fun member(email: String? = "m.${(100000..999999).random()}@example.com", confirmed: Boolean = true): User {
        val user = userService.createUser(
            CreateUserCommand(
                "Member", randomPhone(), email = email, rawPassword = "old-password",
                role = AssignRoleCommand("COMMITTEE", societyService.createSociety("Home ${(1000..9999).random()}").id),
            )
        )
        if (confirmed && email != null) {
            jdbc.update("UPDATE users SET email_verified_at = now() WHERE id = ?", user.id)
            entityManager.clear()
        }
        return userService.getById(user.id!!)
    }

    @Test
    fun `a link to the confirmed email sets a new password and signs out old sessions`() {
        val user = member()
        val oldSession = jwtService.generateToken(user)
        mockMvc.perform(get("/api/users/me").header("Authorization", "Bearer $oldSession")).andExpect(status().isOk)

        forgot("+91 ${user.phone}").andExpect(status().isAccepted)
        val mail = resetLinks().single()
        assertEquals(user.email, mail.to)

        // A token from a second earlier: the password change below comes after it.
        jdbc.update("UPDATE users SET password_changed_at = NULL WHERE id = ?", user.id)
        Thread.sleep(1100)
        reset(tokenOf(mail), "brand-new-pass").andExpect(status().isNoContent)
        assertEquals(user.email, events.stream(PasswordChangedMail::class.java).toList().single().to)

        login(user.phone, "old-password").andExpect(status().isUnauthorized)
        login(user.phone, "brand-new-pass").andExpect(status().isOk)
        // The session from before the reset no longer works.
        mockMvc.perform(get("/api/users/me").header("Authorization", "Bearer $oldSession")).andExpect(status().isUnauthorized)
        // The link works once.
        reset(tokenOf(mail), "another-pass-1").andExpect(status().isConflict)
    }

    @Test
    fun `the email itself can be used, in any case`() {
        val user = member()
        forgot(user.email!!.uppercase()).andExpect(status().isAccepted)
        assertEquals(1, resetLinks().size)
    }

    @Test
    fun `the answer is the same whether or not an account matches, and nothing is sent without a confirmed email`() {
        val unconfirmed = member(confirmed = false)
        val noEmail = member(email = null)
        val answers = listOf(randomPhone(), "nobody@example.com", unconfirmed.phone, noEmail.phone).map {
            forgot(it).andExpect(status().isAccepted).andReturn().response.contentAsString
        }
        assertEquals(1, answers.distinct().size)
        assertTrue(resetLinks().isEmpty())
    }

    @Test
    fun `at most 3 links an hour per account, and a new link replaces the old one`() {
        val user = member()
        repeat(4) { forgot(user.phone).andExpect(status().isAccepted) }
        val links = resetLinks()
        assertEquals(3, links.size)
        reset(tokenOf(links.first()), "brand-new-pass").andExpect(status().isConflict)
        reset(tokenOf(links.last()), "brand-new-pass").andExpect(status().isNoContent)
    }

    @Test
    fun `a network is limited however many accounts it tries`() {
        repeat(10) { forgot(randomPhone()).andExpect(status().isAccepted) }
        forgot(randomPhone()).andExpect(status().isTooManyRequests)
    }

    @Test
    fun `unknown, expired and too-short`() {
        reset("not-a-real-token", "brand-new-pass").andExpect(status().isNotFound)
        val user = member()
        forgot(user.phone)
        val token = tokenOf(resetLinks().single())
        reset(token, "short").andExpect(status().isBadRequest)
        entityManager.flush()
        jdbc.update(
            "UPDATE password_reset SET expires_at = ? WHERE user_id = ?",
            java.sql.Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), user.id,
        )
        entityManager.clear()
        reset(token, "brand-new-pass").andExpect(status().isConflict)
    }
}
