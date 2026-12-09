package org.devvikram.societymanagement.subscription

import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.society.model.SocietyStatus
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyProfileCommand
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.subscription.model.BillingCycle
import org.devvikram.societymanagement.subscription.model.SubscriptionStatus
import org.devvikram.societymanagement.subscription.repository.InvoiceRepository
import org.devvikram.societymanagement.subscription.repository.PlanRepository
import org.devvikram.societymanagement.subscription.repository.SubscriptionRepository
import org.devvikram.societymanagement.subscription.service.InvoiceService
import org.devvikram.societymanagement.subscription.service.SubscriptionService
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UserService
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

// No free trial: a society starts on the Free plan, or on the plan recommended for its size when it has
// more flats than Free allows (default app.billing.default-plan).
@SpringBootTest(properties = ["app.billing.enabled=true"])
@AutoConfigureMockMvc
@Transactional
class SubscriptionStartIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var subscriptionService: SubscriptionService
    @Autowired lateinit var subscriptionRepository: SubscriptionRepository
    @Autowired lateinit var planRepository: PlanRepository
    @Autowired lateinit var invoiceService: InvoiceService
    @Autowired lateinit var invoiceRepository: InvoiceRepository
    @Autowired lateinit var userService: UserService

    @BeforeEach
    fun onlySeededPlans() {
        planRepository.findAll().filter { it.code !in setOf("FREE", "BASIC", "STANDARD", "PREMIUM") && it.active }.forEach {
            it.active = false
            planRepository.save(it)
        }
    }

    @Test
    fun `a new society starts on Free, active, and a free period issues no invoice`() {
        val id = societyService.createSociety("Free Start Society").id!!
        val s = subscriptionRepository.findBySociety(id)!!
        assertEquals("FREE", subscriptionService.plan(s.planId).code)
        assertEquals(SubscriptionStatus.ACTIVE, s.status)
        assertNull(invoiceService.issueDue(id, null, subscriptionService.today()))
        assertEquals(0, invoiceRepository.findBySociety(id).size)
    }

    @Test
    fun `a society with more flats than Free allows starts on the plan recommended for its size`() {
        val id = societyService.createSociety("Big Start Society", status = SocietyStatus.SETUP).id!!
        val wing = wingService.addWing(id, "A").id!!
        (1..40).forEach { flatService.addFlat(wing, "${100 + it}") }
        societyService.updateProfile(
            id,
            SocietyProfileCommand(address = "1 Road", city = "Pune", state = "Maharashtra", pincode = "411001", contactPhone = "9876543210"),
        )
        val secretary = userService.createUser(
            CreateUserCommand(name = "Secretary", phone = "9" + (100000000L..999999999L).random(), rawPassword = "secret123", role = AssignRoleCommand(roleCode = "SECRETARY", societyId = id)),
        )
        societyService.goLive(id, secretary.id!!, Instant.now())
        val s = subscriptionRepository.findBySociety(id)!!
        assertEquals("BASIC", subscriptionService.plan(s.planId).code)
        assertEquals(SubscriptionStatus.ACTIVE, s.status)
        assertEquals(subscriptionService.today(), s.nextInvoiceOn)
    }

    // A society in Setup with 40 flats and a complete profile, and its secretary.
    private fun readySociety(name: String): Pair<Long, Long> {
        val id = societyService.createSociety(name, status = SocietyStatus.SETUP).id!!
        val wing = wingService.addWing(id, "A").id!!
        (1..40).forEach { flatService.addFlat(wing, "${100 + it}") }
        societyService.updateProfile(
            id,
            SocietyProfileCommand(address = "1 Road", city = "Pune", state = "Maharashtra", pincode = "411001", contactPhone = "9876543210"),
        )
        val secretary = userService.createUser(
            CreateUserCommand(name = "Secretary", phone = "9" + (100000000L..999999999L).random(), rawPassword = "secret123", role = AssignRoleCommand(roleCode = "SECRETARY", societyId = id)),
        )
        return id to secretary.id!!
    }

    @Test
    fun `the plan chosen at go-live is the one the society starts on, yearly if asked`() {
        val (id, secretary) = readySociety("Chosen Plan Society")
        val premium = planRepository.findByCode("PREMIUM")!!
        subscriptionService.checkChoice(id, premium.id!!)
        societyService.goLive(id, secretary, Instant.now(), premium.id, yearly = true)
        val s = subscriptionRepository.findBySociety(id)!!
        assertEquals("PREMIUM", subscriptionService.plan(s.planId).code)
        assertEquals(BillingCycle.YEARLY, s.cycle)
    }

    @Test
    fun `going live on a paid plan issues its first invoice at once`() {
        val (id, secretaryId) = readySociety("First Invoice Society")
        val basic = planRepository.findByCode("BASIC")!!
        mockMvc.perform(
            post("/api/societies/$id/go-live")
                .header("Authorization", "Bearer ${jwtService.generateToken(userService.getById(secretaryId))}")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"planId":${basic.id},"cycle":"MONTHLY"}"""),
        ).andExpect(status().isOk)
        val invoices = invoiceRepository.findBySociety(id)
        assertEquals(1, invoices.size)
        assertEquals("BASIC", invoices[0].planCode)
        assertEquals(subscriptionService.today(), invoices[0].issuedOn)
    }

    @Test
    fun `a chosen plan too small for the society is refused before it goes live`() {
        val (id, _) = readySociety("Too Small Choice Society")
        val free = planRepository.findByCode("FREE")!!
        val error = assertFailsWith<IllegalArgumentException> { subscriptionService.checkChoice(id, free.id!!) }
        assertTrue(error.message!!.contains("up to 30 flats"))
        assertEquals(SocietyStatus.SETUP, societyService.getById(id).status)
    }
}
