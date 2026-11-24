package org.devvikram.societymanagement.payment

import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.common.razorpay.LinkedAccountRequest
import org.devvikram.societymanagement.common.razorpay.RazorpayApiException
import org.devvikram.societymanagement.common.razorpay.RazorpayClient
import org.devvikram.societymanagement.common.razorpay.RazorpaySettings
import org.devvikram.societymanagement.common.razorpay.RouteProductStatus
import org.devvikram.societymanagement.common.razorpay.SettlementAccount
import org.devvikram.societymanagement.common.razorpay.StakeholderRequest
import org.devvikram.societymanagement.payment.model.PaymentAccountStatus
import org.devvikram.societymanagement.payment.repository.PaymentAccountRepository
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.subscription.model.BillingCycle
import org.devvikram.societymanagement.subscription.repository.PlanRepository
import org.devvikram.societymanagement.subscription.repository.SubscriptionRepository
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UserService
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

@TestConfiguration
class FakeRouteConfig {
    @Bean
    @Primary
    fun fakeRouteClient() = FakeRouteClient()
}

// Razorpay's Route API without Razorpay: answers ids, remembers the calls, and can refuse one step once.
class FakeRouteClient : RazorpayClient {
    private val counter = AtomicInteger()
    val calls = mutableListOf<String>()
    var failStakeholderOnce = false
    var activation = "under_review"
    var lastSettlement: SettlementAccount? = null

    private fun next(prefix: String) = "${prefix}_test${System.nanoTime()}${counter.incrementAndGet()}"

    override fun createOrder(amountPaise: Long, receipt: String, notes: Map<String, String>) = next("order")

    override fun createLinkedAccount(request: LinkedAccountRequest): String {
        calls += "account"
        return next("acc")
    }

    override fun updateLinkedAccount(accountId: String, request: LinkedAccountRequest) {
        calls += "update"
    }

    override fun createStakeholder(accountId: String, request: StakeholderRequest): String {
        calls += "stakeholder"
        if (failStakeholderOnce) {
            failStakeholderOnce = false
            throw RazorpayApiException("The stakeholder's PAN is invalid", "kyc.pan")
        }
        return next("sth")
    }

    override fun requestRouteProduct(accountId: String): RouteProductStatus {
        calls += "product"
        return RouteProductStatus(next("acc_prd"), "requested", emptyList())
    }

    override fun updateRouteProduct(accountId: String, productId: String, settlement: SettlementAccount): RouteProductStatus {
        calls += "settlement"
        lastSettlement = settlement
        return RouteProductStatus(productId, activation, emptyList())
    }
}

// Online payments, OP1: a society's Route linked account is created from the secretary's form with no
// platform step, resumes after a failure, follows Razorpay's webhooks, and can be suspended by the platform.
@SpringBootTest(
    properties = [
        "app.billing.enabled=true",
        "app.billing.default-plan=STANDARD",
        "app.razorpay.key-id=rzp_test_key",
        "app.razorpay.key-secret=test_key_secret",
        "app.razorpay.webhook-secret=test_webhook_secret",
    ]
)
@AutoConfigureMockMvc
@Transactional
@Import(FakeRouteConfig::class)
class PaymentAccountIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var planRepository: PlanRepository
    @Autowired lateinit var subscriptionRepository: SubscriptionRepository
    @Autowired lateinit var accountRepository: PaymentAccountRepository
    @Autowired lateinit var fake: FakeRouteClient

    private var societyId = 0L
    private lateinit var superAdmin: User
    private lateinit var secretary: User
    private lateinit var committee: User
    private lateinit var resident: User

    private fun user(role: String, society: Long?, flat: Long? = null) = userService.createUser(
        CreateUserCommand(name = "$role user", phone = "9${(100000000..999999999).random()}", rawPassword = "secret123", role = AssignRoleCommand(roleCode = role, societyId = society, flatId = flat))
    )

    @BeforeEach
    fun setUp() {
        fake.calls.clear()
        fake.failStakeholderOnce = false
        fake.activation = "under_review"
        societyId = societyService.createSociety("Online Pay Society").id!!
        val wing = wingService.addWing(societyId, "A").id!!
        val flat = flatService.addFlat(wing, "101").id!!
        superAdmin = user("SUPER_ADMIN", null)
        secretary = user("SECRETARY", societyId)
        committee = user("COMMITTEE", societyId)
        resident = user("RESIDENT", societyId, flat)
    }

    private fun call(user: User, method: HttpMethod, path: String, body: String? = null): ResultActions {
        val req = request(method, path).header("Authorization", "Bearer ${jwtService.generateToken(user)}")
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(req)
    }

    private fun form(ifsc: String = "HDFC0001234") = """
        {"legalName":"Online Pay Co-operative Housing Society","businessType":"society","pan":"aabaa1234c",
         "contactName":"Asha Secretary","email":"Secretary@Example.com","phone":"+91 98765 43210",
         "street1":"1 Main Road","city":"Pune","state":"Maharashtra","postalCode":"411001",
         "accountNumber":"50100 123456789","ifsc":"$ifsc","beneficiaryName":"Online Pay CHS"}
    """.trimIndent()

    private fun submit(user: User = secretary, method: HttpMethod = HttpMethod.POST) =
        call(user, method, "/api/societies/$societyId/payment-account", form())

    private fun webhook(body: String, eventId: String) = mockMvc.perform(
        post("/api/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(body)
            .header("X-Razorpay-Signature", RazorpaySettings.hmac("test_webhook_secret", body))
            .header("X-Razorpay-Event-Id", eventId)
    )

    private fun routeEvent(status: String, requirements: String = "[]"): String {
        val account = accountRepository.findBySociety(societyId)!!
        return """{"entity":"event","account_id":"${account.razorpayAccountId}","event":"product.route.$status",
            "payload":{"merchant_product":{"entity":{"id":"${account.productId}","activation_status":"$status","requirements":$requirements}}}}"""
    }

    @Test
    fun `the secretary's form creates the linked account in four calls, keeping only masked details`() {
        call(secretary, HttpMethod.GET, "/api/societies/$societyId/payment-account")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").doesNotExist())
            .andExpect(jsonPath("$.accepting").value(false))

        submit()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("UNDER_REVIEW"))
            .andExpect(jsonPath("$.panMasked").value("******234C"))
            .andExpect(jsonPath("$.bankLast4").value("6789"))
            .andExpect(jsonPath("$.email").value("secretary@example.com"))
            .andExpect(jsonPath("$.phone").value("9876543210"))
            .andExpect(jsonPath("$.razorpayAccountId").doesNotExist())
            .andExpect(content().string(not(containsString("123456789"))))
            .andExpect(content().string(not(containsString("AABAA1234C"))))
        assertEquals(listOf("account", "stakeholder", "product", "settlement"), fake.calls)
        assertEquals("50100123456789", fake.lastSettlement!!.accountNumber)
    }

    @Test
    fun `Razorpay's webhooks move the status, and residents can pay once activated and switched on`() {
        submit().andExpect(status().isOk)
        webhook(routeEvent("needs_clarification", """[{"field_reference":"settlements.account_number","reason_code":"document_not_valid"}]"""), "evt_r1")
            .andExpect(status().isOk)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/payment-account")
            .andExpect(jsonPath("$.status").value("NEEDS_CLARIFICATION"))
            .andExpect(jsonPath("$.requirements[0]").value("settlements.account_number: document_not_valid"))

        // The corrected form updates the account and the bank account; nothing is created twice.
        fake.calls.clear()
        submit(method = HttpMethod.PUT).andExpect(jsonPath("$.status").value("UNDER_REVIEW"))
        assertEquals(listOf("update", "settlement"), fake.calls)

        webhook(routeEvent("activated"), "evt_r2").andExpect(jsonPath("$.outcome").value(containsString("ACTIVATED")))
        call(secretary, HttpMethod.GET, "/api/societies/$societyId/payment-account")
            .andExpect(jsonPath("$.status").value("ACTIVATED"))
            .andExpect(jsonPath("$.activatedAt").exists())
            .andExpect(jsonPath("$.accepting").value(false))
        settingsService.update(societyId, mapOf(SocietySettingKeys.ONLINE_PAYMENTS_ENABLED to true), secretary.id!!)
        call(secretary, HttpMethod.GET, "/api/societies/$societyId/payment-account").andExpect(jsonPath("$.accepting").value(true))

        // An event for an account that isn't ours is left alone.
        webhook("""{"event":"product.route.activated","account_id":"acc_other","payload":{"merchant_product":{"entity":{"id":"acc_prd_other"}}}}""", "evt_r3")
            .andExpect(jsonPath("$.outcome").value("ignored"))
    }

    @Test
    fun `a step Razorpay refuses leaves the account FAILED with the reason, and sending the form again resumes it`() {
        fake.failStakeholderOnce = true
        submit()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.reason").value("kyc.pan: The stakeholder's PAN is invalid"))
        assertEquals(listOf("account", "stakeholder"), fake.calls)

        fake.calls.clear()
        fake.activation = "activated"
        submit(method = HttpMethod.PUT).andExpect(jsonPath("$.status").value("ACTIVATED"))
        assertEquals(listOf("update", "stakeholder", "product", "settlement"), fake.calls)
    }

    @Test
    fun `who may see and send it, the form is checked, and plans without online payments answer 402`() {
        submit(committee).andExpect(status().isForbidden)
        call(resident, HttpMethod.GET, "/api/societies/$societyId/payment-account").andExpect(status().isForbidden)
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/payment-account", form(ifsc = "HDFC1234")).andExpect(status().isBadRequest)
        assertEquals(emptyList<String>(), fake.calls)

        val s = subscriptionRepository.findBySociety(societyId)!!
        s.planId = planRepository.findByCode("BASIC")!!.id!!
        s.cycle = BillingCycle.MONTHLY
        subscriptionRepository.save(s)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/payment-account").andExpect(status().isPaymentRequired)
        submit().andExpect(status().isPaymentRequired)
    }

    @Test
    fun `the platform sees every account with its Razorpay id, and can suspend and resume one`() {
        fake.activation = "activated"
        submit().andExpect(status().isOk)
        call(secretary, HttpMethod.GET, "/api/platform/payment-accounts").andExpect(status().isForbidden)
        call(superAdmin, HttpMethod.GET, "/api/platform/payment-accounts")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@.societyId == $societyId)].razorpayAccountId").exists())
            .andExpect(jsonPath("$[?(@.societyId == $societyId)].societyName").value("Online Pay Society"))

        call(superAdmin, HttpMethod.POST, "/api/platform/payment-accounts/$societyId/suspend", """{"reason":"Chargebacks"}""")
            .andExpect(jsonPath("$.status").value("SUSPENDED"))
        assertEquals(PaymentAccountStatus.SUSPENDED, accountRepository.findBySociety(societyId)!!.status)
        submit().andExpect(status().isConflict)
        webhook(routeEvent("activated"), "evt_s1").andExpect(jsonPath("$.outcome").value(containsString("ignored")))

        call(superAdmin, HttpMethod.POST, "/api/platform/payment-accounts/$societyId/resume")
            .andExpect(jsonPath("$.status").value("ACTIVATED"))
    }
}
