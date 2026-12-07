package org.devvikram.societymanagement.onboarding

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.society.model.SocietySource
import org.devvikram.societymanagement.society.model.SocietyStatus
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.annotation.Transactional
import org.devvikram.societymanagement.onboarding.service.OnboardingMail
import org.devvikram.societymanagement.onboarding.service.OnboardingMailKind
import org.hamcrest.Matchers.containsString
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

// Self-signup with auto-approve on (the default): registering creates the society, the account and the
// SECRETARY role at once, with no reviewer. Also the public state and city lists the form uses. Same
// annotations as the other integration tests, so they share one context.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
@RecordApplicationEvents
class SocietyAutoApproveIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var events: ApplicationEvents

    private lateinit var ip: String

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    @BeforeEach
    fun setUp() {
        ip = "10.${(0..255).random()}.${(0..255).random()}.${(1..254).random()}"
    }

    private fun send(method: String, path: String, by: User?, body: String? = null): ResultActions {
        val builder = (if (method == "GET") get(path) else post(path)).with { it.remoteAddr = ip; it }
        by?.let { builder.header("Authorization", "Bearer ${jwtService.generateToken(it)}") }
        if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(builder)
    }

    private fun longAt(result: ResultActions, path: String) =
        JsonPath.read<Number>(result.andReturn().response.contentAsString, path).toLong()

    @Test
    fun `registering creates the society, account and secretary role at once`() {
        val phone = randomPhone()
        val name = "Sea Breeze ${(1000..9999).random()}"
        val result = send(
            "POST", "/api/society-applications/public", null,
            """{"societyName":"$name","city":"Mumbai","state":"Maharashtra","applicantName":"Meera Iyer",
                "applicantPhone":"$phone","applicantEmail":"meera@example.com","password":"chosen-pass-1"}""",
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("APPROVED"))
        val societyId = longAt(result, "$.societyId")

        val society = societyService.getById(societyId)
        assertEquals(name, society.name)
        assertEquals(SocietyStatus.SETUP, society.status)
        assertEquals(SocietySource.SELF_SIGNUP, society.source)
        // A welcome email with the setup link goes out once the registration commits.
        val welcome = events.stream(OnboardingMail::class.java).toList().single()
        assertEquals(OnboardingMailKind.WELCOME, welcome.kind)
        assertEquals("meera@example.com", welcome.to)
        assertEquals(societyId, welcome.societyId)
        assertEquals("Mumbai", society.city)
        assertEquals("Maharashtra", society.state)
        assertEquals("meera@example.com", society.contactEmail)

        val account = assertNotNull(userService.getByPhone(phone))
        assertEquals(listOf("SECRETARY" to societyId), userService.getRoles(account.id!!).map { it.role.code to it.society?.id })
        // They can sign in straight away with the password they chose.
        send("POST", "/api/auth/login", null, """{"phone":"$phone","password":"chosen-pass-1"}""")
            .andExpect(status().isOk)

        // Approved by nobody: the platform's list shows no reviewer.
        val superAdmin = userService.createUser(
            CreateUserCommand("Platform", randomPhone(), rawPassword = "secret123", role = AssignRoleCommand("SUPER_ADMIN"))
        )
        send("GET", "/api/society-applications/${longAt(result, "$.number")}", superAdmin)
            .andExpect(jsonPath("$.status").value("APPROVED"))
            .andExpect(jsonPath("$.state").value("Maharashtra"))
            .andExpect(jsonPath("$.reviewedByName").doesNotExist())
    }

    @Test
    fun `a signed-in user who registers becomes its secretary at once`() {
        val member = userService.createUser(
            CreateUserCommand(
                "Member", randomPhone(), rawPassword = "secret123",
                role = AssignRoleCommand("COMMITTEE", societyService.createSociety("Where I Live ${(1000..9999).random()}").id),
            )
        )
        val societyId = longAt(
            send("POST", "/api/society-applications/public", member,
                """{"societyName":"Second Home ${(1000..9999).random()}","city":"Nashik","state":"Maharashtra"}""")
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.status").value("APPROVED")),
            "$.societyId",
        )
        val roles = userService.getRoles(member.id!!).map { it.role.code to it.society?.id }
        assert(("SECRETARY" to societyId) in roles) { "Expected SECRETARY in $roles" }
    }

    @Test
    fun `the mobile number is checked and kept as its 10 digits`() {
        fun register(phone: String) = send(
            "POST", "/api/society-applications/public", null,
            """{"societyName":"Phone Park ${(1000..9999).random()}","city":"Pune","state":"Maharashtra","applicantName":"Asha",
                "applicantPhone":"$phone","applicantEmail":"asha@example.com","password":"chosen-pass-1"}""",
        )
        // One digit too many: refused with a message the form can show.
        register("99221254587")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value(containsString("10-digit mobile number")))

        val phone = randomPhone()
        register("+91 ${phone.take(5)} ${phone.drop(5)}").andExpect(status().isCreated)
        assertNotNull(userService.getByPhone(phone))
        // Signing in works with the number typed either way.
        send("POST", "/api/auth/login", null, """{"phone":"+91$phone","password":"chosen-pass-1"}""").andExpect(status().isOk)
        send("POST", "/api/auth/login", null, """{"phone":"$phone","password":"chosen-pass-1"}""").andExpect(status().isOk)
    }

    @Test
    fun `the state and city lists are public`() {
        send("GET", "/api/public/locations/states", null)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(36))
            .andExpect(jsonPath("$[?(@.code == 'MH')].name").value("Maharashtra"))
            .andExpect(jsonPath("$[?(@.code == 'DL')].unionTerritory").value(true))
        send("GET", "/api/public/locations/cities?state=mh", null)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@ == 'Pune')]").exists())
            .andExpect(jsonPath("$[?(@ == 'Mumbai')]").exists())
        send("GET", "/api/public/locations/cities?state=ZZ", null)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(0))
    }
}
