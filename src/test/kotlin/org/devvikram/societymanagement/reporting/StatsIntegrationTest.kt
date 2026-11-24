package org.devvikram.societymanagement.reporting

import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.complaint.model.ComplaintCategory
import org.devvikram.societymanagement.complaint.model.ComplaintStatus
import org.devvikram.societymanagement.complaint.service.ComplaintService
import org.devvikram.societymanagement.complaint.service.RaiseComplaintCommand
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UserService
import org.devvikram.societymanagement.visitor.service.LogVisitorCommand
import org.devvikram.societymanagement.visitor.service.VisitorService
import org.hamcrest.Matchers.hasSize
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

// The Stats endpoints: full ranges with zeros, counts from the owning modules, society-wide roles only.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class StatsIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var complaintService: ComplaintService
    @Autowired lateinit var visitorService: VisitorService

    private val zone = ZoneId.of("Asia/Kolkata")
    private var societyId = 0L
    private var flatId = 0L
    private lateinit var resident: User
    private lateinit var guard: User
    private lateinit var committee: User

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    private fun user(roleCode: String, flatId: Long? = null) = userService.createUser(
        CreateUserCommand(
            name = "$roleCode user",
            phone = randomPhone(),
            rawPassword = "secret123",
            role = AssignRoleCommand(roleCode = roleCode, societyId = societyId, flatId = flatId),
        )
    )

    @BeforeEach
    fun setUp() {
        societyId = societyService.createSociety("Stats Test Society").id!!
        val wing = wingService.addWing(societyId, "A")
        flatId = flatService.addFlat(wing.id!!, "101").id!!
        resident = user("RESIDENT", flatId = flatId)
        guard = user("GUARD")
        committee = user("COMMITTEE")
    }

    private fun bearer(user: User) = "Bearer ${jwtService.generateToken(user)}"

    private fun stats(user: User, path: String): ResultActions =
        mockMvc.perform(get("/api/societies/$societyId/stats/$path").header("Authorization", bearer(user)))

    @Test
    fun `complaint stats cover every month with this month's opened and resolved`() {
        val resolved = complaintService.raise(RaiseComplaintCommand(flatId, ComplaintCategory.PLUMBING, "Tap"), resident.id!!)
        complaintService.raise(RaiseComplaintCommand(flatId, ComplaintCategory.ELECTRICAL, "Fan"), resident.id!!)
        complaintService.changeStatus(resolved, ComplaintStatus.RESOLVED, committee.id!!, null)

        val thisMonth = YearMonth.now(zone).toString()
        stats(committee, "complaints?months=6")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.months", hasSize<Any>(6)))
            .andExpect(jsonPath("$.to").value(thisMonth))
            .andExpect(jsonPath("$.months[5].month").value(thisMonth))
            .andExpect(jsonPath("$.months[5].opened").value(2))
            .andExpect(jsonPath("$.months[5].resolved").value(1))
            .andExpect(jsonPath("$.months[0].opened").value(0))
            .andExpect(jsonPath("$.unresolvedByCategory.ELECTRICAL").value(1))
            .andExpect(jsonPath("$.unresolvedByCategory.PLUMBING").value(0))
    }

    @Test
    fun `visitor stats count today's visitors on the last day`() {
        visitorService.logVisitor(LogVisitorCommand(flatId = flatId, visitorName = "Courier"), guard.id!!)
        visitorService.logVisitor(LogVisitorCommand(flatId = flatId, visitorName = "Plumber"), guard.id!!)

        stats(committee, "visitors?days=7")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.days", hasSize<Any>(7)))
            .andExpect(jsonPath("$.to").value(LocalDate.now(zone).toString()))
            .andExpect(jsonPath("$.days[6].logged").value(2))
            .andExpect(jsonPath("$.days[6].entered").value(0))
    }

    @Test
    fun `money and parking stats answer zeros for a society with no records`() {
        stats(committee, "maintenance")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.months", hasSize<Any>(12)))
            .andExpect(jsonPath("$.months[11].billed").value(0.0))
            .andExpect(jsonPath("$.ageing", hasSize<Any>(5)))
        stats(committee, "parking")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.visitorSlots").value(0))
    }

    @Test
    fun `stats are for society-wide roles only`() {
        stats(resident, "complaints").andExpect(status().isForbidden)
        stats(guard, "visitors").andExpect(status().isForbidden)
    }

    @Test
    fun `ranges outside the limits are refused`() {
        stats(committee, "complaints?months=25").andExpect(status().isBadRequest)
        stats(committee, "visitors?days=3").andExpect(status().isBadRequest)
    }
}
