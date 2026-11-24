package org.devvikram.societymanagement.parking

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.maintenance.RecordingPushNotifier
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.parking.service.ParkingNotificationListener
import org.devvikram.societymanagement.parking.service.SlotAllotted
import org.devvikram.societymanagement.parking.service.SlotRequested
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.subscription.model.BillingCycle
import org.devvikram.societymanagement.subscription.repository.PlanRepository
import org.devvikram.societymanagement.subscription.service.InvoiceService
import org.devvikram.societymanagement.subscription.service.SubscriptionService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UpdateProfileCommand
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals

// Parking slots, allotment, the waitlist and limits, end to end through the controllers. Real local
// Postgres, rolled back after each test.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
class ParkingIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var subscriptionService: SubscriptionService
    @Autowired lateinit var invoiceService: InvoiceService
    @Autowired lateinit var planRepository: PlanRepository
    @Autowired lateinit var notificationListener: ParkingNotificationListener
    @Autowired lateinit var pushNotifier: RecordingPushNotifier

    private val today = LocalDate.now(ZoneId.of("Asia/Kolkata"))

    private var societyId = 0L
    private var flatA = 0L
    private var flatB = 0L
    private var flatC = 0L
    private lateinit var residentA: User
    private lateinit var residentB: User
    private lateinit var residentC: User
    private lateinit var guard: User
    private lateinit var committee: User
    private lateinit var secretary: User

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
        societyId = societyService.createSociety("Parking Test Society").id!!
        val wing = wingService.addWing(societyId, "A").id!!
        flatA = flatService.addFlat(wing, "101").id!!
        flatB = flatService.addFlat(wing, "102").id!!
        flatC = flatService.addFlat(wing, "103").id!!
        residentA = user("RESIDENT", flatA)
        residentB = user("RESIDENT", flatB)
        residentC = user("RESIDENT", flatC)
        guard = user("GUARD")
        committee = user("COMMITTEE")
        secretary = user("SECRETARY")
    }

    private fun bearer(user: User) = "Bearer ${jwtService.generateToken(user)}"

    private fun call(user: User, method: HttpMethod, path: String, body: String? = null): ResultActions {
        val request = when (method) {
            HttpMethod.GET -> get(path)
            HttpMethod.POST -> post(path)
            HttpMethod.PUT -> put(path)
            HttpMethod.DELETE -> delete(path)
            else -> error("Unsupported $method")
        }.header("Authorization", bearer(user))
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(request)
    }

    private fun ResultActions.id(path: String = "$.id"): Long = JsonPath.read<Number>(andReturn().response.contentAsString, path).toLong()

    private fun slot(number: String, type: String = "CAR", extra: String = ""): Long =
        call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"$number","vehicleType":"$type"$extra}""")
            .andExpect(status().isCreated).id()

    private fun ask(by: User, flatId: Long, type: String = "CAR"): Long =
        call(by, HttpMethod.POST, "/api/flats/$flatId/parking/requests", """{"vehicleType":"$type"}""")
            .andExpect(status().isCreated).id()

    private fun allot(slotId: Long, flatId: Long, extra: String = "") =
        call(committee, HttpMethod.POST, "/api/parking/slots/$slotId/allot", """{"flatId":$flatId$extra}""")

    // ---- Slots ----

    @Test
    fun `the committee adds slots one by one or from a pattern, numbers unique`() {
        slot("A-1", extra = ""","area":"Basement 1","covered":true,"monthlyCharge":500""")
        call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"a-1","vehicleType":"BIKE"}""")
            .andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots/bulk",
            """{"prefix":"B1-","from":1,"to":12,"digits":3,"vehicleType":"BIKE","area":"Basement 1"}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.length()").value(12))
            .andExpect(jsonPath("$[0].slotNumber").value("B1-001"))
            .andExpect(jsonPath("$[11].slotNumber").value("B1-012"))
        // All or nothing when some exist.
        call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots/bulk",
            """{"prefix":"B1-","from":10,"to":20,"digits":3,"vehicleType":"BIKE"}""")
            .andExpect(status().isConflict)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/slots?type=BIKE")
            .andExpect(jsonPath("$.length()").value(12))
        call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots/bulk",
            """{"prefix":"X","from":1,"to":600,"vehicleType":"CAR"}""")
            .andExpect(status().isBadRequest)

        call(residentA, HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"Z","vehicleType":"CAR"}""")
            .andExpect(status().isForbidden)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/parking/slots").andExpect(status().isForbidden)
    }

    @Test
    fun `a slot ever allotted is taken out of use, never deleted`() {
        val never = slot("N-1")
        call(committee, HttpMethod.DELETE, "/api/parking/slots/$never").andExpect(status().isNoContent)

        val used = slot("U-1")
        allot(used, flatA).andExpect(status().isOk)
        call(committee, HttpMethod.POST, "/api/parking/slots/$used/deactivate").andExpect(status().isConflict)
        call(committee, HttpMethod.PUT, "/api/parking/slots/$used", """{"slotNumber":"U-1","vehicleType":"BIKE"}""")
            .andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/parking/slots/$used/release").andExpect(status().isOk)
        call(committee, HttpMethod.DELETE, "/api/parking/slots/$used").andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/parking/slots/$used/deactivate")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.active").value(false))
        allot(used, flatB).andExpect(status().isConflict)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/slots?state=INACTIVE")
            .andExpect(jsonPath("$.length()").value(1))
    }

    // ---- Allotment ----

    @Test
    fun `a slot has one current allotment, and every allotment stays in its history`() {
        val slotId = slot("C-1")
        allot(slotId, flatA, ""","note":"Near the lift"""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.current.flat").value("A-101"))
            .andExpect(jsonPath("$.current.fromDate").value(today.toString()))
        allot(slotId, flatB).andExpect(status().isConflict)

        call(committee, HttpMethod.POST, "/api/parking/slots/$slotId/release", """{"on":"${today.plusDays(1)}"}""")
            .andExpect(status().isBadRequest)
        call(committee, HttpMethod.POST, "/api/parking/slots/$slotId/release")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.current").doesNotExist())
        call(committee, HttpMethod.POST, "/api/parking/slots/$slotId/release").andExpect(status().isConflict)
        // The next allotment starts after the last one ended.
        allot(slotId, flatB).andExpect(status().isBadRequest)
        allot(slotId, flatB, ""","from":"${today.plusDays(1)}"""").andExpect(status().isOk)

        call(committee, HttpMethod.GET, "/api/parking/slots/$slotId/history")
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].flat").value("A-101"))
            .andExpect(jsonPath("$[0].toDate").value(today.toString()))
            .andExpect(jsonPath("$[0].note").value("Near the lift"))
            .andExpect(jsonPath("$[1].flat").value("A-102"))
            .andExpect(jsonPath("$[1].current").value(true))

        // Visitor slots aren't allotted.
        val visitor = slot("V-1", extra = ""","purpose":"VISITOR"""")
        allot(visitor, flatC).andExpect(status().isConflict)
    }

    @Test
    fun `the flat sees its slot and gives it up, and residents act only on their own flat`() {
        val slotId = slot("C-1", extra = ""","area":"Open","covered":false""")
        allot(slotId, flatA).andExpect(status().isOk)
        call(residentA, HttpMethod.GET, "/api/flats/$flatA/parking")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.flat").value("A-101"))
            .andExpect(jsonPath("$.slots[0].slotNumber").value("C-1"))
            .andExpect(jsonPath("$.slots[0].area").value("Open"))
        call(residentB, HttpMethod.GET, "/api/flats/$flatA/parking").andExpect(status().isForbidden)
        call(residentB, HttpMethod.POST, "/api/flats/$flatA/parking/requests", """{"vehicleType":"CAR"}""").andExpect(status().isForbidden)
        call(residentB, HttpMethod.POST, "/api/parking/slots/$slotId/surrender").andExpect(status().isForbidden)
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/parking/slots").andExpect(status().isForbidden)
        call(residentA, HttpMethod.POST, "/api/parking/slots/$slotId/release").andExpect(status().isForbidden)

        call(residentA, HttpMethod.POST, "/api/parking/slots/$slotId/surrender")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.current").doesNotExist())
        call(residentA, HttpMethod.GET, "/api/flats/$flatA/parking")
            .andExpect(jsonPath("$.slots.length()").value(0))
            .andExpect(jsonPath("$.past[0].surrendered").value(true))
        call(residentA, HttpMethod.POST, "/api/parking/slots/$slotId/surrender").andExpect(status().isNotFound)
    }

    // ---- Waitlist ----

    @Test
    fun `requests queue first come per vehicle type, and skipping the head needs a reason`() {
        val a = ask(residentA, flatA)
        val b = ask(residentB, flatB)
        val bike = ask(residentC, flatC, "BIKE")

        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/waitlist")
            .andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[?(@.id == $a)].position").value(1))
            .andExpect(jsonPath("$[?(@.id == $b)].position").value(2))
            .andExpect(jsonPath("$[?(@.id == $bike)].position").value(1))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/waitlist?type=CAR")
            .andExpect(jsonPath("$.length()").value(2))
        call(residentB, HttpMethod.GET, "/api/flats/$flatB/parking")
            .andExpect(jsonPath("$.requests[0].status").value("WAITING"))
            .andExpect(jsonPath("$.requests[0].position").value(2))

        val car = slot("C-1")
        // B is second in the queue: allotting to them first needs a note.
        allot(car, flatB, ""","requestId":$b""").andExpect(status().isBadRequest)
        allot(car, flatB, ""","requestId":$b,"note":"A asked for a covered slot"""").andExpect(status().isOk)
        call(residentB, HttpMethod.GET, "/api/flats/$flatB/parking")
            .andExpect(jsonPath("$.requests[0].status").value("ALLOTTED"))
            .andExpect(jsonPath("$.requests[0].reason").value("A asked for a covered slot"))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/waitlist?type=CAR")
            .andExpect(jsonPath("$[0].id").value(a))
            .andExpect(jsonPath("$[0].position").value(1))

        // The head of the queue needs no note; a request must match the slot's type and flat.
        val car2 = slot("C-2")
        allot(car2, flatC, ""","requestId":$a""").andExpect(status().isBadRequest)
        allot(car2, flatA, ""","requestId":$bike""").andExpect(status().isBadRequest)
        allot(car2, flatA, ""","requestId":$a""").andExpect(status().isOk)
        allot(slot("C-3"), flatC, ""","requestId":$a""").andExpect(status().isConflict)

        // Withdraw and reject.
        call(residentA, HttpMethod.POST, "/api/parking/requests/$bike/withdraw").andExpect(status().isForbidden)
        call(residentC, HttpMethod.POST, "/api/parking/requests/$bike/withdraw")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("WITHDRAWN"))
        val again = ask(residentC, flatC, "BIKE")
        call(committee, HttpMethod.POST, "/api/parking/requests/$again/reject", """{"reason":" "}""").andExpect(status().isBadRequest)
        call(committee, HttpMethod.POST, "/api/parking/requests/$again/reject", """{"reason":"No bike slots are left"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("REJECTED"))
        call(committee, HttpMethod.POST, "/api/parking/requests/$again/reject", """{"reason":"again"}""").andExpect(status().isConflict)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/waitlist").andExpect(jsonPath("$.length()").value(0))
    }

    // ---- Limits ----

    @Test
    fun `a flat holds and waits for at most the configured slots of each type`() {
        // One car slot by default: holding one, it can't ask for another or be given one.
        allot(slot("C-1"), flatA).andExpect(status().isOk)
        call(residentA, HttpMethod.POST, "/api/flats/$flatA/parking/requests", """{"vehicleType":"CAR"}""").andExpect(status().isConflict)
        allot(slot("C-2"), flatA).andExpect(status().isConflict)
        // Two bikes: one held and one waited for fill it.
        allot(slot("B-1", "BIKE"), flatA).andExpect(status().isOk)
        ask(residentA, flatA, "BIKE")
        call(residentA, HttpMethod.POST, "/api/flats/$flatA/parking/requests", """{"vehicleType":"BIKE"}""").andExpect(status().isConflict)
        // Other vehicles have no limit; 0 means no limit.
        ask(residentA, flatA, "OTHER")
        ask(residentA, flatA, "OTHER")
        settingsService.update(societyId, mapOf(SocietySettingKeys.MAX_CAR_SLOTS_PER_FLAT to 0), secretary.id!!)
        ask(residentA, flatA, "CAR")
    }

    // ---- Plans ----

    @Test
    fun `parking is a paid module, Basic answers 402 and Standard works`() {
        val slotId = slot("C-1")
        subscriptionService.startSubscription(societyId, planRepository.findByCode("BASIC")!!.id!!, BillingCycle.MONTHLY, null)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/slots").andExpect(status().isPaymentRequired)
        call(residentA, HttpMethod.GET, "/api/flats/$flatA/parking").andExpect(status().isPaymentRequired)
        allot(slotId, flatA).andExpect(status().isPaymentRequired)

        subscriptionService.changePlan(societyId, planRepository.findByCode("STANDARD")!!.id!!, null, secretary.id!!)
        // A change on a paid plan applies with the next invoice (the first one is due today).
        invoiceService.issueDue(societyId, null, subscriptionService.today())
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/slots").andExpect(status().isOk)
        allot(slotId, flatA).andExpect(status().isOk)
    }

    // ---- Export ----

    @Test
    fun `the committee exports every allotment as CSV`() {
        val slotId = slot("C-1", extra = ""","area":"Basement"""")
        allot(slotId, flatA).andExpect(status().isOk)
        val csv = call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/export?what=allotments")
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith("text/csv"))
            .andReturn().response.contentAsString
        val lines = csv.trim().lines()
        assertEquals("slot,area,vehicle_type,covered,flat,from,to,surrendered,note", lines[0])
        assertEquals("C-1,Basement,CAR,false,A-101,$today,,false,", lines[1])
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/parking/export").andExpect(status().isForbidden)
    }

    // ---- Pushes (listeners run after commit, so they are called directly here) ----

    @Test
    fun `requests reach the committee, allotments the flat`() {
        listOf(residentA, residentB, committee, secretary).forEach {
            userService.updateProfile(it.id!!, UpdateProfileCommand(fcmToken = "token-${it.id}"))
        }
        pushNotifier.sent.clear()

        notificationListener.onRequested(SlotRequested(1, societyId, "A-101", VehicleType.CAR, 2))
        val request = pushNotifier.sent.single()
        assertEquals(setOf("token-${committee.id}", "token-${secretary.id}"), request.tokens.toSet())
        assertEquals("PARKING_REQUEST_RECEIVED", request.data["type"])
        assertEquals("A-101 asks for a car slot (number 2 in the queue)", request.body)

        notificationListener.onAllotted(SlotAllotted(9, "C-1", flatA, today))
        val allotted = pushNotifier.sent.last()
        assertEquals(listOf("token-${residentA.id}"), allotted.tokens.toList())
        assertEquals("PARKING_ALLOTTED", allotted.data["type"])
    }
}
