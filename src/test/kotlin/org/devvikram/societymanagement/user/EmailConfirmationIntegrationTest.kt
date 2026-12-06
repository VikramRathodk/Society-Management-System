package org.devvikram.societymanagement.user

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.onboarding.service.OnboardingMail
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.EmailConfirmationMail
import org.devvikram.societymanagement.user.service.UserService
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Confirming an account's email: the link in the welcome mail, resend, change of address, the go-live
// check for self-registered societies, and the platform's override. Same annotations as the other
// integration tests, so they share one context.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
@RecordApplicationEvents
class EmailConfirmationIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var events: ApplicationEvents
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var entityManager: EntityManager

    private lateinit var ip: String

    private fun randomPhone() = "9${(100000000..999999999).random()}"
    private fun randomEmail(name: String = "person") = "$name.${(100000..999999).random()}@example.com"

    @BeforeEach
    fun setUp() {
        ip = "10.${(0..255).random()}.${(0..255).random()}.${(1..254).random()}"
    }

    private fun send(method: String, path: String, by: User?, body: String? = null): ResultActions {
        val builder = when (method) {
            "GET" -> get(path)
            "PUT" -> put(path)
            else -> post(path)
        }.with { it.remoteAddr = ip; it }
        by?.let { builder.header("Authorization", "Bearer ${jwtService.generateToken(it)}") }
        if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(builder)
    }

    private fun confirm(token: String) = send("POST", "/api/email-confirmations/confirm", null, """{"token":"$token"}""")

    private fun tokenOf(url: String?) = assertNotNull(url).substringAfterLast("/confirm-email/")

    private fun lastLink(): EmailConfirmationMail = events.stream(EmailConfirmationMail::class.java).toList().last()

    private fun member(email: String? = null): User = userService.createUser(
        CreateUserCommand(
            "Member", randomPhone(), email = email, rawPassword = "secret123",
            role = AssignRoleCommand("COMMITTEE", societyService.createSociety("Home ${(1000..9999).random()}").id),
        )
    )

    // Registers a society from the public site; returns the new secretary, the society and the welcome mail.
    private fun register(email: String): Triple<User, Long, OnboardingMail> {
        val phone = randomPhone()
        send(
            "POST", "/api/society-applications/public", null,
            """{"societyName":"Confirm Court ${(1000..9999).random()}","city":"Pune","state":"Maharashtra",
                "applicantName":"Ravi Kulkarni","applicantPhone":"$phone","applicantEmail":"$email","password":"chosen-pass-1"}""",
        ).andExpect(status().isCreated).andExpect(jsonPath("$.status").value("APPROVED"))
        val welcome = events.stream(OnboardingMail::class.java).toList().last()
        return Triple(assertNotNull(userService.getByPhone(phone)), assertNotNull(welcome.societyId), welcome)
    }

    @Test
    fun `the welcome mail's link confirms the email, signed out, and going live waits for it`() {
        val email = randomEmail("ravi")
        val (secretary, societyId, welcome) = register(email)
        assertTrue(welcome.confirmUrl!!.contains("/confirm-email/"))
        send("GET", "/api/users/me", secretary)
            .andExpect(jsonPath("$.user.email").value(email))
            .andExpect(jsonPath("$.user.emailConfirmed").value(false))

        // Setup is never blocked, but the society cannot go live yet.
        send("POST", "/api/societies/$societyId/go-live", secretary)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.message").value(containsString("Confirm your email")))

        confirm(tokenOf(welcome.confirmUrl))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.email").value(email))
            .andExpect(jsonPath("$.confirmed").value(true))
        send("GET", "/api/users/me", secretary).andExpect(jsonPath("$.user.emailConfirmed").value(true))
        // Opening the same link again (a mail scanner, a second click) is fine.
        confirm(tokenOf(welcome.confirmUrl)).andExpect(status().isOk)

        // Past the email check: what is left is the rest of go-live's own checks.
        send("POST", "/api/societies/$societyId/go-live", secretary)
            .andExpect(content().string(not(containsString("Confirm your email"))))
    }

    @Test
    fun `an unknown link is 404, an expired or replaced one is 409`() {
        confirm("not-a-real-token").andExpect(status().isNotFound)

        val user = member(randomEmail())
        send("POST", "/api/users/me/email-confirmation", user).andExpect(status().isOk)
        val first = tokenOf(lastLink().confirmUrl)
        send("POST", "/api/users/me/email-confirmation", user).andExpect(status().isOk)
        val second = tokenOf(lastLink().confirmUrl)
        // A new link replaces the open one.
        confirm(first).andExpect(status().isConflict).andExpect(jsonPath("$.message").value(containsString("newer one")))

        entityManager.flush()
        jdbc.update("UPDATE email_confirmation SET expires_at = now() - interval '1 minute' WHERE user_id = ?", user.id)
        // The links are cached in this test's one transaction; read them again from the database.
        entityManager.clear()
        confirm(second).andExpect(status().isConflict).andExpect(jsonPath("$.message").value(containsString("expired")))
    }

    @Test
    fun `at most 3 links an hour`() {
        val user = member(randomEmail())
        repeat(3) { send("POST", "/api/users/me/email-confirmation", user).andExpect(status().isOk) }
        send("POST", "/api/users/me/email-confirmation", user).andExpect(status().isTooManyRequests)
        assertEquals(3, events.stream(EmailConfirmationMail::class.java).count())
    }

    @Test
    fun `resend needs an unconfirmed email`() {
        send("POST", "/api/users/me/email-confirmation", member(email = null))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Add an email address first"))
    }

    @Test
    fun `a confirmed email stays until the new one is confirmed`() {
        val old = randomEmail("old")
        val new = randomEmail("new")
        val user = member(old)
        send("POST", "/api/users/me/email-confirmation", user)
        confirm(tokenOf(lastLink().confirmUrl)).andExpect(status().isOk)

        send("PUT", "/api/users/me/email", user, """{"email":"$new"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.email").value(old))
            .andExpect(jsonPath("$.emailConfirmed").value(true))
            .andExpect(jsonPath("$.pendingEmail").value(new))
        val change = lastLink()
        assertEquals(new, change.to)
        assertTrue(change.change)

        confirm(tokenOf(change.confirmUrl)).andExpect(status().isOk).andExpect(jsonPath("$.email").value(new))
        send("GET", "/api/users/me", user)
            .andExpect(jsonPath("$.user.email").value(new))
            .andExpect(jsonPath("$.user.emailConfirmed").value(true))
            .andExpect(jsonPath("$.user.pendingEmail").doesNotExist())
    }

    @Test
    fun `asking for the confirmed address again cancels a pending change`() {
        val old = randomEmail("old")
        val user = member(old)
        send("POST", "/api/users/me/email-confirmation", user)
        confirm(tokenOf(lastLink().confirmUrl))
        send("PUT", "/api/users/me/email", user, """{"email":"${randomEmail("new")}"}""")
        val pending = tokenOf(lastLink().confirmUrl)

        send("PUT", "/api/users/me/email", user, """{"email":"${old.uppercase()}"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.pendingEmail").doesNotExist())
        confirm(pending).andExpect(status().isConflict)
    }

    @Test
    fun `an unconfirmed email is simply replaced, and an address another account confirmed is refused`() {
        val taken = randomEmail("taken")
        val owner = member(taken)
        send("POST", "/api/users/me/email-confirmation", owner)
        confirm(tokenOf(lastLink().confirmUrl))

        val user = member(randomEmail())
        val replacement = randomEmail("replacement")
        send("PUT", "/api/users/me/email", user, """{"email":"$replacement"}""")
            .andExpect(jsonPath("$.email").value(replacement))
            .andExpect(jsonPath("$.emailConfirmed").value(false))
            .andExpect(jsonPath("$.pendingEmail").doesNotExist())
        assertFalse(lastLink().change)

        send("PUT", "/api/users/me/email", user, """{"email":"${taken.uppercase()}"}""").andExpect(status().isConflict)
        send("PUT", "/api/users/me/email", user, """{"email":"not-an-email"}""").andExpect(status().isBadRequest)
    }

    @Test
    fun `a profile edit to a new email goes through confirmation`() {
        val user = member(randomEmail())
        send("POST", "/api/users/me/email-confirmation", user)
        confirm(tokenOf(lastLink().confirmUrl))
        val new = randomEmail("profile")
        mockMvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/users/${user.id}")
                .header("Authorization", "Bearer ${jwtService.generateToken(user)}")
                .contentType(MediaType.APPLICATION_JSON).content("""{"name":"Renamed","email":"$new"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.name").value("Renamed"))
            .andExpect(jsonPath("$.emailConfirmed").value(true))
            .andExpect(jsonPath("$.pendingEmail").value(new))
    }

    @Test
    fun `the platform can mark an email confirmed, a secretary cannot`() {
        val (secretary, _, _) = register(randomEmail("ravi"))
        val superAdmin = userService.createUser(
            CreateUserCommand("Platform", randomPhone(), rawPassword = "secret123", role = AssignRoleCommand("SUPER_ADMIN"))
        )
        send("POST", "/api/users/${secretary.id}/email-confirmation/confirmed", secretary).andExpect(status().isForbidden)
        send("POST", "/api/users/${secretary.id}/email-confirmation/confirmed", superAdmin)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.emailConfirmed").value(true))
    }
}
