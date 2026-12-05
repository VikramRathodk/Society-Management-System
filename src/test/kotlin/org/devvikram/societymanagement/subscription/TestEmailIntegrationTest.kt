package org.devvikram.societymanagement.subscription

import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UserService
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertContains
import kotlin.test.assertEquals

// The super admin's "Send test email": sends one mail now and reports the mail server's error.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingMailerConfig::class)
class TestEmailIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var mailer: RecordingMailer

    private lateinit var superAdmin: User

    private fun user(role: String, society: Long? = null) = userService.createUser(
        CreateUserCommand(
            name = "$role user", phone = "9${(100000000..999999999).random()}", rawPassword = "secret123",
            role = AssignRoleCommand(roleCode = role, societyId = society),
        )
    )

    private fun send(by: User, body: String): ResultActions = mockMvc.perform(
        post("/api/platform/mail/test")
            .header("Authorization", "Bearer ${jwtService.generateToken(by)}")
            .contentType(MediaType.APPLICATION_JSON).content(body)
    )

    @BeforeEach
    fun setUp() {
        mailer.sent.clear()
        mailer.failWith = null
        superAdmin = user("SUPER_ADMIN")
    }

    @Test
    fun `the super admin sends a test email to any address`() {
        send(superAdmin, """{"to":"admin@example.com"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.to").value("admin@example.com"))
        val mail = mailer.sent.single()
        assertEquals("admin@example.com", mail.to)
        assertContains(mail.subject, "test email")
        assertContains(mail.text, "email is working")
    }

    @Test
    fun `a failure shows the mail server's error`() {
        mailer.failWith = "Couldn't connect to host replay.brevo.com"
        send(superAdmin, """{"to":"admin@example.com"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Not sent: Couldn't connect to host replay.brevo.com"))
    }

    @Test
    fun `needs a valid address, and only the platform may send`() {
        send(superAdmin, """{"to":"not-an-email"}""").andExpect(status().isBadRequest)
        send(superAdmin, """{}""").andExpect(status().isBadRequest)
        val secretary = user("SECRETARY", societyService.createSociety("Mail Test Society").id)
        send(secretary, """{"to":"admin@example.com"}""").andExpect(status().isForbidden)
        assertEquals(0, mailer.sent.size)
    }
}
