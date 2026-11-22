package org.devvikram.societymanagement.payment

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.common.razorpay.GatewayPayment
import org.devvikram.societymanagement.common.razorpay.RazorpayApiException
import org.devvikram.societymanagement.common.razorpay.RazorpayClient
import org.devvikram.societymanagement.common.razorpay.RazorpaySettings
import org.devvikram.societymanagement.maintenance.model.PaymentMethod
import org.devvikram.societymanagement.maintenance.service.PaymentService
import org.devvikram.societymanagement.payment.model.OnlineOrderStatus
import org.devvikram.societymanagement.payment.model.PaymentAccount
import org.devvikram.societymanagement.payment.model.PaymentAccountStatus
import org.devvikram.societymanagement.payment.model.TransferStatus
import org.devvikram.societymanagement.payment.repository.OnlineOrderRepository
import org.devvikram.societymanagement.payment.repository.PaymentAccountRepository
import org.devvikram.societymanagement.payment.repository.TransferRepository
import org.devvikram.societymanagement.payment.service.TransferService
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.subscription.repository.PlanRepository
import org.devvikram.societymanagement.subscription.repository.SubscriptionRepository
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UserService
import org.hamcrest.Matchers.startsWith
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@TestConfiguration
class FakeGatewayConfig {
    @Bean
    @Primary
    fun fakeGatewayClient() = FakeGatewayClient()
}

// Razorpay for residents' payments without Razorpay: orders, a captured payment's fee, transfers (which can
// be made to fail).
class FakeGatewayClient : RazorpayClient {
    private val counter = AtomicInteger()
    val orders = mutableMapOf<String, Long>()
    val transfers = mutableListOf<Pair<String, Long>>()
    var failTransfers = 0
    var fee = 4720L
    var tax = 720L

    override fun createOrder(amountPaise: Long, receipt: String, notes: Map<String, String>): String {
        val id = "order_test${System.nanoTime()}${counter.incrementAndGet()}"
        orders[id] = amountPaise
        return id
    }

    override fun fetchPayment(paymentId: String) = GatewayPayment(paymentId, null, "captured", 0, fee, tax)

    override fun createTransfer(paymentId: String, accountId: String, amountPaise: Long, notes: Map<String, String>): String {
        if (failTransfers > 0) {
            failTransfers--
            throw RazorpayApiException("Transfers are temporarily unavailable")
        }
        transfers += accountId to amountPaise
        return "trf_test${counter.incrementAndGet()}"
    }

    // (paymentId, paise, reverse_all)
    val refunds = mutableListOf<Triple<String, Long, Boolean>>()
    var refuseRefunds = false

    override fun refund(paymentId: String, amountPaise: Long, reverseTransfers: Boolean, notes: Map<String, String>): String {
        if (refuseRefunds) throw RazorpayApiException("The payment is too old to refund")
        refunds += Triple(paymentId, amountPaise, reverseTransfers)
        return "rfnd_test${counter.incrementAndGet()}"
    }
}

// Online payments, OP2: residents pay part or all of their dues through Razorpay; the payment is recorded
// once (checkout signature or webhook), the society's share is transferred to its linked account after,
// and the books carry the receipt in Online collections and the fee as Bank charges.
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
@Import(FakeGatewayConfig::class)
class OnlineMaintenancePaymentIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var accountRepository: PaymentAccountRepository
    @Autowired lateinit var orderRepository: OnlineOrderRepository
    @Autowired lateinit var transferRepository: TransferRepository
    @Autowired lateinit var transferService: TransferService
    @Autowired lateinit var paymentService: PaymentService
    @Autowired lateinit var planRepository: PlanRepository
    @Autowired lateinit var subscriptionRepository: SubscriptionRepository
    @Autowired lateinit var fake: FakeGatewayClient

    private var societyId = 0L
    private var flatId = 0L
    private var otherFlatId = 0L
    private lateinit var secretary: User
    private lateinit var resident: User
    private lateinit var neighbour: User

    private fun user(role: String, flat: Long? = null) = userService.createUser(
        CreateUserCommand(name = "$role user", phone = "9${(100000000..999999999).random()}", rawPassword = "secret123", role = AssignRoleCommand(roleCode = role, societyId = societyId, flatId = flat))
    )

    @BeforeEach
    fun setUp() {
        fake.orders.clear()
        fake.transfers.clear()
        fake.failTransfers = 0
        societyId = societyService.createSociety("Pay Online Society").id!!
        val wing = wingService.addWing(societyId, "A").id!!
        flatId = flatService.addFlat(wing, "101").id!!
        otherFlatId = flatService.addFlat(wing, "102").id!!
        secretary = user("SECRETARY")
        resident = user("RESIDENT", flatId)
        neighbour = user("RESIDENT", otherFlatId)
        accountRepository.save(
            PaymentAccount(
                societyId = societyId, legalName = "Pay Online CHS", businessType = "society", contactName = "Asha",
                email = "a@example.com", phone = "9876543210", street1 = "1 Road", street2 = null, city = "Pune",
                state = "Maharashtra", postalCode = "411001", panMasked = "******234C", bankLast4 = "6789",
                ifsc = "HDFC0001234", beneficiaryName = "Pay Online CHS", submittedBy = secretary.id!!,
            ).apply {
                razorpayAccountId = "acc_society1"
                status = PaymentAccountStatus.ACTIVATED
                activatedAt = Instant.now()
            }
        )
        settingsService.update(societyId, mapOf(SocietySettingKeys.ONLINE_PAYMENTS_ENABLED to true), secretary.id!!)
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/maintenance/opening-balances",
            """{"asOf":"2026-09-30","dueDate":"2026-10-01","entries":[{"flatId":$flatId,"amount":5000},{"flatId":$otherFlatId,"amount":800}]}""")
            .andExpect(status().isCreated)
    }

    private fun call(user: User, method: HttpMethod, path: String, body: String? = null): ResultActions {
        val req = request(method, path).header("Authorization", "Bearer ${jwtService.generateToken(user)}")
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(req)
    }

    private fun json(result: ResultActions) = result.andReturn().response.contentAsString

    private fun order(amount: String? = "2000", by: User = resident): String {
        val body = if (amount == null) "{}" else """{"amount":$amount}"""
        return JsonPath.read(json(call(by, HttpMethod.POST, "/api/flats/$flatId/online-payments/order", body).andExpect(status().isOk)), "$.orderId")
    }

    private fun verify(orderId: String, paymentId: String) = call(
        resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/verify",
        """{"orderId":"$orderId","paymentId":"$paymentId","signature":"${RazorpaySettings.hmac("test_key_secret", "$orderId|$paymentId")}"}""",
    )

    private fun webhook(body: String, eventId: String) = mockMvc.perform(
        post("/api/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(body)
            .header("X-Razorpay-Signature", RazorpaySettings.hmac("test_webhook_secret", body))
            .header("X-Razorpay-Event-Id", eventId)
    )

    private fun captured(orderId: String, paymentId: String, amount: Long, fee: Long = 4720, tax: Long = 720) =
        """{"event":"payment.captured","payload":{"payment":{"entity":{"id":"$paymentId","order_id":"$orderId","amount":$amount,"fee":$fee,"tax":$tax,"status":"captured"}}}}"""

    private fun owed() = paymentService.openBillsOf(flatId).fold(BigDecimal.ZERO) { s, b -> s + b.outstanding }.setScale(2)

    @Test
    fun `the resident is quoted any amount up to the dues, with the convenience fee when the society charges one`() {
        call(resident, HttpMethod.GET, "/api/flats/$flatId/online-payments/options")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.accepting").value(true))
            .andExpect(jsonPath("$.quote.owed").value(5000.0))
            .andExpect(jsonPath("$.quote.minimum").value(100.0))
            .andExpect(jsonPath("$.quote.convenienceFee").value(0))
        call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/quote", """{"amount":50}""").andExpect(status().isBadRequest)
        call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/quote", """{"amount":6000}""").andExpect(status().isBadRequest)

        settingsService.update(societyId, mapOf(SocietySettingKeys.ONLINE_PAYMENT_FEE_MODE to "CONVENIENCE_PERCENT", SocietySettingKeys.ONLINE_PAYMENT_CONVENIENCE_PERCENT to "1.5"), secretary.id!!)
        call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/quote", """{"amount":2000}""")
            .andExpect(jsonPath("$.convenienceFee").value(30.0))
            .andExpect(jsonPath("$.total").value(2030.0))
        val orderId = order("2000")
        assertEquals(203000L, fake.orders[orderId])

        settingsService.update(societyId, mapOf(SocietySettingKeys.ONLINE_PAYMENT_FEE_MODE to "CONVENIENCE_FIXED", SocietySettingKeys.ONLINE_PAYMENT_CONVENIENCE_FIXED to 15), secretary.id!!)
        call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/quote", "{}")
            .andExpect(jsonPath("$.amount").value(5000.0))
            .andExpect(jsonPath("$.total").value(5015.0))
    }

    @Test
    fun `a payment verified at checkout is recorded once, and the society's share is transferred after`() {
        val orderId = order("2000")
        assertEquals(orderId, order("2000"), "the same open order is reused")
        verify(orderId, "pay_1")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.receiptNumber").value(startsWith("R-")))
            .andExpect(jsonPath("$.alreadyRecorded").value(false))
        assertEquals(BigDecimal("3000.00"), owed())
        verify(orderId, "pay_1").andExpect(jsonPath("$.alreadyRecorded").value(true))
        val payment = paymentService.findByGatewayPaymentId("pay_1")!!
        assertEquals(PaymentMethod.ONLINE, payment.method)
        assertEquals(resident.id, payment.recordedBy.id)

        // The webhook comes later: nothing recorded twice, the fee is noted.
        webhook(captured(orderId, "pay_1", 200000), "evt_p1").andExpect(jsonPath("$.outcome").value("already recorded"))

        val order = orderRepository.lockByOrderId(orderId)!!
        val transfer = transferRepository.findByOrder(order.id!!)!!
        assertEquals(TransferStatus.PENDING, transfer.status)
        assertEquals(TransferStatus.CREATED, transferService.attempt(transfer.id!!))
        // The society absorbs the fee (GST included): ₹2,000 − ₹47.20.
        assertEquals(listOf("acc_society1" to 195280L), fake.transfers)
        assertEquals(4720L, transferRepository.findById(transfer.id!!)!!.charges)

        webhook("""{"event":"transfer.processed","payload":{"transfer":{"entity":{"id":"${transferRepository.findById(transfer.id!!)!!.razorpayTransferId}","status":"processed"}}}}""", "evt_t1")
            .andExpect(jsonPath("$.outcome").value(startsWith("transfer")))
        assertEquals(TransferStatus.PROCESSED, transferRepository.findById(transfer.id!!)!!.status)
    }

    @Test
    fun `a closed tab is recorded by the webhook, and the commission is frozen on the order and comes off the transfer`() {
        val standard = planRepository.findByCode("STANDARD")!!
        standard.onlinePaymentCommissionPercent = BigDecimal("1.00")
        planRepository.save(standard)
        settingsService.update(societyId, mapOf(SocietySettingKeys.ONLINE_PAYMENT_FEE_MODE to "CONVENIENCE_FIXED", SocietySettingKeys.ONLINE_PAYMENT_CONVENIENCE_FIXED to 20), secretary.id!!)
        val orderId = order(null) // all of it: ₹5,000 + ₹20
        webhook(captured(orderId, "pay_2", 502000), "evt_p2").andExpect(jsonPath("$.outcome").value(startsWith("recorded")))
        webhook(captured(orderId, "pay_2", 502000), "evt_p2").andExpect(jsonPath("$.outcome").value("duplicate"))
        assertEquals(BigDecimal("0.00"), owed())

        val transfer = transferRepository.findByOrder(orderRepository.lockByOrderId(orderId)!!.id!!)!!
        transferService.attempt(transfer.id!!)
        // The resident paid the fee on top; only the 1% commission comes off the ₹5,000.
        assertEquals(listOf("acc_society1" to 495000L), fake.transfers)
    }

    @Test
    fun `a failed transfer is retried later and the payment stays recorded`() {
        fake.failTransfers = 1
        val orderId = order("1000")
        verify(orderId, "pay_3").andExpect(status().isOk)
        val transfer = transferRepository.findByOrder(orderRepository.lockByOrderId(orderId)!!.id!!)!!
        assertEquals(TransferStatus.PENDING, transferService.attempt(transfer.id!!))
        val after = transferRepository.findById(transfer.id!!)!!
        assertEquals(1, after.attempts)
        assertTrue(after.nextAttemptAt.isAfter(Instant.now()))
        assertEquals("Transfers are temporarily unavailable", after.error)
        assertNotNull(paymentService.findByGatewayPaymentId("pay_3"))
        assertTrue(transfer.id !in transferService.due(50), "not due yet")

        assertEquals(TransferStatus.CREATED, transferService.attempt(transfer.id!!))
    }

    @Test
    fun `dues paid another way meanwhile become the flat's credit, and a wrong amount is held as a problem`() {
        val orderId = order(null)
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/maintenance/payments",
            """{"flatId":$flatId,"amount":5000,"paidOn":"${java.time.LocalDate.now()}","method":"CASH"}""").andExpect(status().isCreated)
        verify(orderId, "pay_4").andExpect(status().isOk)
        val payment = paymentService.findByGatewayPaymentId("pay_4")!!
        assertEquals(BigDecimal("5000.00"), paymentService.creditLeft(payment))

        // Nothing owed now: no new orders.
        call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/order", "{}").andExpect(status().isBadRequest)
        call(resident, HttpMethod.GET, "/api/flats/$flatId/online-payments/options").andExpect(jsonPath("$.accepting").value(false))

        val other = JsonPath.read<String>(json(call(neighbour, HttpMethod.POST, "/api/flats/$otherFlatId/online-payments/order", "{}").andExpect(status().isOk)), "$.orderId")
        webhook(captured(other, "pay_5", 100), "evt_p5").andExpect(jsonPath("$.outcome").value(startsWith("Amount")))
        assertEquals(OnlineOrderStatus.PROBLEM, orderRepository.lockByOrderId(other)!!.status)
    }

    @Test
    fun `only the flat's people pay, only when the society takes online payments, never recorded by hand`() {
        call(neighbour, HttpMethod.POST, "/api/flats/$flatId/online-payments/order", "{}").andExpect(status().isForbidden)
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/maintenance/payments",
            """{"flatId":$flatId,"amount":100,"paidOn":"${java.time.LocalDate.now()}","method":"ONLINE"}""").andExpect(status().isBadRequest)

        settingsService.update(societyId, mapOf(SocietySettingKeys.ONLINE_PAYMENTS_ENABLED to false), secretary.id!!)
        call(resident, HttpMethod.GET, "/api/flats/$flatId/online-payments/options").andExpect(jsonPath("$.accepting").value(false))
        call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/order", "{}").andExpect(status().isConflict)

        val s = subscriptionRepository.findBySociety(societyId)!!
        s.planId = planRepository.findByCode("BASIC")!!.id!!
        subscriptionRepository.save(s)
        call(resident, HttpMethod.GET, "/api/flats/$flatId/online-payments/options").andExpect(status().isPaymentRequired)
    }

    @Test
    fun `in the books the receipt waits in Online collections and the fee is a bank charge`() {
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/finance/chart").andExpect(status().isCreated)
        val accounts = json(call(secretary, HttpMethod.GET, "/api/societies/$societyId/finance/accounts"))
        fun id(key: String) = JsonPath.read<List<Number>>(accounts, "$[?(@.systemKey == '$key')].id").single().toLong()
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/finance/start",
            """{"startDate":"2026-04-01","openings":[{"accountId":${id("CASH")},"amount":1000}]}""").andExpect(status().isCreated)

        val orderId = order("2000")
        verify(orderId, "pay_6").andExpect(status().isOk)
        val transfer = transferRepository.findByOrder(orderRepository.lockByOrderId(orderId)!!.id!!)!!
        transferService.attempt(transfer.id!!)
        transferService.postCharges(transfer.id!!)
        transferService.postCharges(transfer.id!!) // once only

        fun balance(key: String): BigDecimal {
            val json = json(call(secretary, HttpMethod.GET, "/api/societies/$societyId/finance/accounts"))
            return BigDecimal(JsonPath.read<List<Any>>(json, "$[?(@.systemKey == '$key')].balance").single().toString()).setScale(2)
        }
        assertEquals(BigDecimal("1952.80"), balance("ONLINE_COLLECTIONS"))
        assertEquals(BigDecimal("47.20"), balance("BANK_CHARGES"))
    }
}
