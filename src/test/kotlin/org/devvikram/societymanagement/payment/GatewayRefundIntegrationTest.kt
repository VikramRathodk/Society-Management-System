package org.devvikram.societymanagement.payment

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.common.razorpay.RazorpaySettings
import org.devvikram.societymanagement.maintenance.model.PaymentStatus
import org.devvikram.societymanagement.maintenance.service.PaymentService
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
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals

// Online payments, OP3: refunds through the gateway (whole payments and problem orders, with approval above the
// limit), the society's report and export, the platform's lists and the retry of a transfer.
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
class GatewayRefundIntegrationTest {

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
    @Autowired lateinit var fake: FakeGatewayClient

    private var societyId = 0L
    private var flatId = 0L
    private lateinit var superAdmin: User
    private lateinit var secretary: User
    private lateinit var secondSecretary: User
    private lateinit var committee: User
    private lateinit var resident: User

    private fun user(role: String, society: Long? = societyId, flat: Long? = null) = userService.createUser(
        CreateUserCommand(name = "$role user", phone = "9${(100000000..999999999).random()}", rawPassword = "secret123", role = AssignRoleCommand(roleCode = role, societyId = society, flatId = flat))
    )

    @BeforeEach
    fun setUp() {
        fake.refunds.clear()
        fake.transfers.clear()
        fake.refuseRefunds = false
        fake.failTransfers = 0
        societyId = societyService.createSociety("Refund Society").id!!
        val wing = wingService.addWing(societyId, "A").id!!
        flatId = flatService.addFlat(wing, "101").id!!
        superAdmin = user("SUPER_ADMIN", society = null)
        secretary = user("SECRETARY")
        secondSecretary = user("SECRETARY")
        committee = user("COMMITTEE")
        resident = user("RESIDENT", flat = flatId)
        accountRepository.save(
            PaymentAccount(
                societyId = societyId, legalName = "Refund CHS", businessType = "society", contactName = "Asha",
                email = "a@example.com", phone = "9876543210", street1 = "1 Road", street2 = null, city = "Pune",
                state = "Maharashtra", postalCode = "411001", panMasked = "******234C", bankLast4 = "6789",
                ifsc = "HDFC0001234", beneficiaryName = "Refund CHS", submittedBy = secretary.id!!,
            ).apply {
                razorpayAccountId = "acc_refund1"
                status = PaymentAccountStatus.ACTIVATED
                activatedAt = Instant.now()
            }
        )
        settingsService.update(societyId, mapOf(SocietySettingKeys.ONLINE_PAYMENTS_ENABLED to true), secretary.id!!)
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/maintenance/opening-balances",
            """{"asOf":"2026-09-30","dueDate":"2026-10-01","entries":[{"flatId":$flatId,"amount":5000}]}""")
            .andExpect(status().isCreated)
    }

    private fun call(user: User, method: HttpMethod, path: String, body: String? = null): ResultActions {
        val req = request(method, path).header("Authorization", "Bearer ${jwtService.generateToken(user)}")
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(req)
    }

    private fun json(result: ResultActions) = result.andReturn().response.contentAsString

    private fun webhook(body: String, eventId: String) = mockMvc.perform(
        post("/api/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(body)
            .header("X-Razorpay-Signature", RazorpaySettings.hmac("test_webhook_secret", body))
            .header("X-Razorpay-Event-Id", eventId)
    )

    // Pays `amount` online through the checkout; answers the maintenance payment id.
    private fun pay(amount: String, paymentId: String): Long {
        val orderId = JsonPath.read<String>(json(call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/order", """{"amount":$amount}""").andExpect(status().isOk)), "$.orderId")
        val signature = RazorpaySettings.hmac("test_key_secret", "$orderId|$paymentId")
        call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/verify", """{"orderId":"$orderId","paymentId":"$paymentId","signature":"$signature"}""")
            .andExpect(status().isOk)
        return paymentService.findByGatewayPaymentId(paymentId)!!.id!!
    }

    private fun refund(paymentId: Long, by: User = secretary) =
        call(by, HttpMethod.POST, "/api/societies/$societyId/maintenance/payments/$paymentId/gateway-refund", """{"reason":"Paid twice"}""")

    @Test
    fun `refunding a transferred payment voids it, reverses the transfer and refunds the dues part`() {
        val paymentId = pay("2000", "pay_r1")
        val transfer = transferRepository.findByOrder(orderRepository.findByPaymentId("pay_r1")!!.id!!)!!
        transferService.attempt(transfer.id!!)

        refund(paymentId, by = committee).andExpect(status().isForbidden)
        val refundId = JsonPath.read<Number>(json(refund(paymentId).andExpect(status().isOk).andExpect(jsonPath("$.status").value("REQUESTED"))), "$.id").toLong()
        assertEquals(listOf(Triple("pay_r1", 200000L, true)), fake.refunds)
        assertEquals(PaymentStatus.VOID, paymentService.get(paymentId).status)
        assertEquals(BigDecimal("5000.00"), paymentService.openBillsOf(flatId).fold(BigDecimal.ZERO) { s, b -> s + b.outstanding }.setScale(2))
        refund(paymentId).andExpect(status().isConflict)

        // A refund that isn't ours is left alone.
        webhook("""{"event":"refund.processed","payload":{"refund":{"entity":{"id":"rfnd_other"}}}}""", "evt_x")
            .andExpect(jsonPath("$.outcome").value("ignored"))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/gateway-refunds")
            .andExpect(jsonPath("$[0].id").value(refundId))
            .andExpect(jsonPath("$[0].kind").value("PAYMENT"))
    }

    @Test
    fun `a payment not transferred yet is refunded without a reversal and its transfer is cancelled`() {
        val paymentId = pay("1500", "pay_r2")
        refund(paymentId).andExpect(status().isOk)
        assertEquals(listOf(Triple("pay_r2", 150000L, false)), fake.refunds)
        val transfer = transferRepository.findByOrder(orderRepository.findByPaymentId("pay_r2")!!.id!!)!!
        assertEquals(TransferStatus.FAILED, transfer.status)
        assertEquals(TransferStatus.FAILED, transferService.attempt(transfer.id!!))
        assertEquals(emptyList<Pair<String, Long>>(), fake.transfers)
    }

    @Test
    fun `above the approval limit someone else approves, and Razorpay refusing changes nothing`() {
        settingsService.update(societyId, mapOf(SocietySettingKeys.FINANCE_APPROVAL_ABOVE to 1000), secretary.id!!)
        val paymentId = pay("2000", "pay_r3")
        val id = JsonPath.read<Number>(json(refund(paymentId).andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))), "$.id").toLong()
        assertEquals(PaymentStatus.RECORDED, paymentService.get(paymentId).status)
        call(secretary, HttpMethod.POST, "/api/gateway-refunds/$id/approve").andExpect(status().isForbidden)

        fake.refuseRefunds = true
        call(secondSecretary, HttpMethod.POST, "/api/gateway-refunds/$id/approve").andExpect(status().isConflict)
        assertEquals(PaymentStatus.RECORDED, paymentService.get(paymentId).status)

        fake.refuseRefunds = false
        call(secondSecretary, HttpMethod.POST, "/api/gateway-refunds/$id/approve").andExpect(jsonPath("$.status").value("REQUESTED"))
        webhook("""{"event":"refund.processed","payload":{"refund":{"entity":{"id":"${refundIdOf(id)}","status":"processed"}}}}""", "evt_r3")
            .andExpect(jsonPath("$.outcome").value("refund $id: PROCESSED"))
    }

    @Test
    fun `a problem order is refunded whole, by the society or the platform`() {
        val orderId = JsonPath.read<String>(json(call(resident, HttpMethod.POST, "/api/flats/$flatId/online-payments/order", """{"amount":900}""")), "$.orderId")
        webhook("""{"event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_r4","order_id":"$orderId","amount":100,"fee":2,"tax":0}}}}""", "evt_r4")
        val order = orderRepository.findByPaymentId("pay_r4")!!

        call(superAdmin, HttpMethod.GET, "/api/platform/online-payments/problems")
            .andExpect(jsonPath("$[?(@.orderId == ${order.id})].status").value("PROBLEM"))
        call(superAdmin, HttpMethod.POST, "/api/platform/online-orders/${order.id}/refund", """{"reason":"Wrong amount taken"}""")
            .andExpect(jsonPath("$.kind").value("ORDER"))
            .andExpect(jsonPath("$.status").value("REQUESTED"))
        assertEquals(listOf(Triple("pay_r4", 90000L, false)), fake.refunds)
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/online-orders/${order.id}/refund", """{"reason":"again"}""").andExpect(status().isConflict)
    }

    @Test
    fun `the committee sees and exports the online payments, and the platform retries a failed transfer`() {
        fake.failTransfers = 99
        pay("2000", "pay_r5")
        val transfer = transferRepository.findByOrder(orderRepository.findByPaymentId("pay_r5")!!.id!!)!!
        // Every attempt fails until the transfer is given up.
        repeat(TransferService.BACKOFF.size) { transferService.attempt(transfer.id!!) }
        assertEquals(TransferStatus.FAILED, transferRepository.findById(transfer.id!!)!!.status)

        call(resident, HttpMethod.GET, "/api/societies/$societyId/online-payments").andExpect(status().isForbidden)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/online-payments")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].dues").value(2000.0))
            .andExpect(jsonPath("$[0].payerName").value("RESIDENT user"))
            .andExpect(jsonPath("$[0].transferStatus").value("FAILED"))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/online-payments/export?from=2026-01-01&to=2026-12-31")
            .andExpect(status().isOk)
            .andExpect(content().string(org.hamcrest.Matchers.containsString("pay_r5")))

        call(superAdmin, HttpMethod.GET, "/api/platform/payment-transfers")
            .andExpect(jsonPath("$[?(@.transferId == ${transfer.id})].transferStatus").value("FAILED"))
        fake.failTransfers = 0
        call(secretary, HttpMethod.POST, "/api/platform/payment-transfers/${transfer.id}/retry").andExpect(status().isForbidden)
        call(superAdmin, HttpMethod.POST, "/api/platform/payment-transfers/${transfer.id}/retry")
            .andExpect(jsonPath("$.status").value("CREATED"))
    }

    @Autowired lateinit var refundRepository: org.devvikram.societymanagement.payment.repository.GatewayRefundRepository

    // Razorpay's id of our refund.
    private fun refundIdOf(id: Long): String = refundRepository.findById(id)!!.razorpayRefundId!!
}
