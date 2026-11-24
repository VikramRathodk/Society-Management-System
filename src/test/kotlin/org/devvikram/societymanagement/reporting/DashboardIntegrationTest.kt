package org.devvikram.societymanagement.reporting

import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.complaint.model.ComplaintCategory
import org.devvikram.societymanagement.complaint.service.ComplaintService
import org.devvikram.societymanagement.complaint.service.RaiseComplaintCommand
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UserService
import org.devvikram.societymanagement.visitor.model.VisitorStatus
import org.devvikram.societymanagement.visitor.service.LogVisitorCommand
import org.devvikram.societymanagement.visitor.service.VisitorService
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional

// The dashboard endpoint: exact counts past the 100-row page cap, the same scoping as the list
// endpoints, and parts the caller may not see left out. Real local Postgres, rolled back per test.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DashboardIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var complaintService: ComplaintService
    @Autowired lateinit var visitorService: VisitorService

    private var societyId = 0L
    private var flatId = 0L
    private var otherFlatId = 0L
    private lateinit var resident: User
    private lateinit var neighbour: User
    private lateinit var guard: User
    private lateinit var committee: User

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    private fun user(roleCode: String, inSociety: Long = societyId, flatId: Long? = null) = userService.createUser(
        CreateUserCommand(
            name = "$roleCode user",
            phone = randomPhone(),
            rawPassword = "secret123",
            role = AssignRoleCommand(roleCode = roleCode, societyId = inSociety, flatId = flatId),
        )
    )

    @BeforeEach
    fun setUp() {
        societyId = societyService.createSociety("Dashboard Test Society").id!!
        val wing = wingService.addWing(societyId, "A")
        wingService.addWing(societyId, "B")
        flatId = flatService.addFlat(wing.id!!, "101").id!!
        otherFlatId = flatService.addFlat(wing.id!!, "102").id!!
        resident = user("RESIDENT", flatId = flatId)
        neighbour = user("RESIDENT", flatId = otherFlatId)
        guard = user("GUARD")
        committee = user("COMMITTEE")
    }

    private fun bearer(user: User) = "Bearer ${jwtService.generateToken(user)}"

    private fun dashboard(user: User, society: Long = societyId): ResultActions =
        mockMvc.perform(get("/api/societies/$society/dashboard").header("Authorization", bearer(user)))

    private fun complaint(onFlat: Long, by: User) =
        complaintService.raise(RaiseComplaintCommand(onFlat, ComplaintCategory.PLUMBING, "Tap leaking"), by.id!!)

    private fun visitor(onFlat: Long): Long =
        visitorService.logVisitor(LogVisitorCommand(flatId = onFlat, visitorName = "Courier"), guard.id!!)

    @Test
    fun `committee gets exact society-wide counts past the 100-row page cap`() {
        repeat(101) { complaint(otherFlatId, neighbour) }
        complaint(flatId, resident)

        dashboard(committee)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.complaints.open").value(102))
            .andExpect(jsonPath("$.complaints.inProgress").value(0))
            .andExpect(jsonPath("$.wings").value(2))
    }

    @Test
    fun `a resident's counts cover only their own flat`() {
        repeat(3) { complaint(otherFlatId, neighbour) }
        complaint(flatId, resident)
        visitor(flatId)
        visitor(otherFlatId)
        visitor(otherFlatId)

        dashboard(resident)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.complaints.open").value(1))
            .andExpect(jsonPath("$.visitors.waiting").value(1))
            .andExpect(jsonPath("$.visitors.loggedToday").value(1))
            // Not theirs to see: no user count, nothing from the committee's queues.
            .andExpect(jsonPath("$.users").value(nullValue()))
            .andExpect(jsonPath("$.staffToVerify").value(nullValue()))
    }

    @Test
    fun `visitor counts follow the gate's status`() {
        val approved = visitor(flatId)
        visitor(flatId)
        visitorService.respond(approved, VisitorStatus.APPROVED, resident.id!!)

        dashboard(committee)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.visitors.waiting").value(1))
            .andExpect(jsonPath("$.visitors.inside").value(0))
            .andExpect(jsonPath("$.visitors.loggedToday").value(2))
    }

    @Test
    fun `the guard sees the gate counts but not complaints or users`() {
        visitor(flatId)

        dashboard(guard)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.visitors.waiting").value(1))
            .andExpect(jsonPath("$.complaints").value(nullValue()))
            .andExpect(jsonPath("$.users").value(nullValue()))
    }

    @Test
    fun `someone without a role in the society is refused`() {
        val otherSociety = societyService.createSociety("Elsewhere").id!!
        val outsider = user("COMMITTEE", inSociety = otherSociety)

        dashboard(outsider).andExpect(status().isForbidden)
    }
}
