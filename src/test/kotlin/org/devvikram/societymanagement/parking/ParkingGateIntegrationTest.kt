package org.devvikram.societymanagement.parking

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.maintenance.RecordingPushNotifier
import org.devvikram.societymanagement.maintenance.model.FlatChargeKind
import org.devvikram.societymanagement.maintenance.service.FlatChargeService
import org.devvikram.societymanagement.parking.repository.VisitorParkingRepository
import org.devvikram.societymanagement.parking.service.ParkingNotificationListener
import org.devvikram.societymanagement.parking.service.ViolationReported
import org.devvikram.societymanagement.parking.service.VisitorOverstayed
import org.devvikram.societymanagement.parking.service.VisitorParkingService
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.subscription.model.BillingCycle
import org.devvikram.societymanagement.subscription.model.SubscriptionStatus
import org.devvikram.societymanagement.subscription.repository.PlanRepository
import org.devvikram.societymanagement.subscription.repository.SubscriptionRepository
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
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals

// Visitor parking and wrong-parking reports end to end. Real local Postgres, rolled back after each test.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
@RecordApplicationEvents
class ParkingGateIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var visitorParking: VisitorParkingService
    @Autowired lateinit var parkingRepository: VisitorParkingRepository
    @Autowired lateinit var flatCharges: FlatChargeService
    @Autowired lateinit var subscriptionService: SubscriptionService
    @Autowired lateinit var subscriptionRepository: SubscriptionRepository
    @Autowired lateinit var planRepository: PlanRepository
    @Autowired lateinit var notificationListener: ParkingNotificationListener
    @Autowired lateinit var pushNotifier: RecordingPushNotifier
    @Autowired lateinit var events: ApplicationEvents

    private var societyId = 0L
    private var flatA = 0L
    private var flatB = 0L
    private lateinit var residentA: User
    private lateinit var residentB: User
    private lateinit var guard: User
    private lateinit var committee: User
    private lateinit var secretary: User

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    private fun user(roleCode: String, flatId: Long? = null) = userService.createUser(
        CreateUserCommand("$roleCode user", randomPhone(), rawPassword = "secret123", role = AssignRoleCommand(roleCode, societyId, flatId)),
    )

    @BeforeEach
    fun setUp() {
        societyId = societyService.createSociety("Parking Gate Society").id!!
        val wing = wingService.addWing(societyId, "A").id!!
        flatA = flatService.addFlat(wing, "101").id!!
        flatB = flatService.addFlat(wing, "102").id!!
        residentA = user("RESIDENT", flatA)
        residentB = user("RESIDENT", flatB)
        guard = user("GUARD")
        committee = user("COMMITTEE")
        secretary = user("SECRETARY")
    }

    private fun bearer(user: User) = "Bearer ${jwtService.generateToken(user)}"

    private fun call(user: User, method: HttpMethod, path: String, body: String? = null): ResultActions {
        val request = (if (method == HttpMethod.GET) get(path) else post(path)).header("Authorization", bearer(user))
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(request)
    }

    private fun ResultActions.id(path: String = "$.id"): Long = JsonPath.read<Number>(andReturn().response.contentAsString, path).toLong()

    private fun setting(key: String, value: Any) = settingsService.update(societyId, mapOf(key to value), secretary.id!!)

    private fun visitorSlot(number: String): Long =
        call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"$number","vehicleType":"CAR","purpose":"VISITOR"}""")
            .andExpect(status().isCreated).id()

    // Logged by the guard for flat A, approved by its resident, let in.
    private fun visitor(name: String = "Peter", vehicle: String? = "mh01 zz 9999"): Long {
        val request = multipart("/api/visitors").param("flatId", flatA.toString()).param("visitorName", name)
            .header("Authorization", bearer(guard))
        vehicle?.let { request.param("vehicleNumber", it) }
        val id = mockMvc.perform(request).andExpect(status().isCreated).id()
        call(residentA, HttpMethod.POST, "/api/visitors/$id/approve").andExpect(status().isOk)
        call(guard, HttpMethod.POST, "/api/visitors/$id/enter").andExpect(status().isOk)
        return id
    }

    private fun registeredCar(number: String = "MH12AB1234"): Long {
        val id = mockMvc.perform(
            multipart("/api/flats/$flatB/vehicles").param("registrationNumber", number).param("vehicleType", "CAR")
                .header("Authorization", bearer(residentB))
        ).andExpect(status().isCreated).id()
        call(committee, HttpMethod.POST, "/api/vehicles/$id/approve").andExpect(status().isOk)
        return id
    }

    private fun report(by: User, number: String, kind: String = "WRONG_SLOT", place: String? = "Near gate 2"): ResultActions {
        val request = multipart("/api/societies/$societyId/parking/violations")
            .param("vehicleNumber", number).param("kind", kind).header("Authorization", bearer(by))
        place?.let { request.param("place", it) }
        return mockMvc.perform(request)
    }

    // ---- Visitor parking ----

    @Test
    fun `a visitor slot holds one visitor, and the visitor's exit frees it`() {
        val slot = visitorSlot("V-1")
        val peter = visitor()
        val paul = visitor("Paul", null)

        call(residentA, HttpMethod.POST, "/api/visitors/$peter/parking", """{"slotId":$slot}""").andExpect(status().isForbidden)
        call(guard, HttpMethod.POST, "/api/visitors/$peter/parking", """{"slotId":$slot}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.vehicleNumber").value("MH01ZZ9999"))
            .andExpect(jsonPath("$.flat").value("A-101"))
        call(guard, HttpMethod.POST, "/api/visitors/$paul/parking", """{"slotId":$slot}""").andExpect(status().isConflict)
        call(guard, HttpMethod.POST, "/api/visitors/$peter/parking", """{"slotId":${visitorSlot("V-2")}}""").andExpect(status().isConflict)
        // Resident slots aren't lent to visitors.
        val resident = call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"R-1","vehicleType":"CAR"}""").id()
        call(guard, HttpMethod.POST, "/api/visitors/$paul/parking", """{"slotId":$resident}""").andExpect(status().isConflict)

        call(guard, HttpMethod.GET, "/api/societies/$societyId/parking/visitor-slots")
            .andExpect(jsonPath("$[?(@.slotNumber == 'V-1')].occupied").value(true))
            .andExpect(jsonPath("$[?(@.slotNumber == 'V-1')].visitorName").value("Peter"))
            .andExpect(jsonPath("$[?(@.slotNumber == 'V-2')].occupied").value(false))

        call(guard, HttpMethod.POST, "/api/visitors/$peter/exit").andExpect(status().isOk)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/parking/visitor-slots")
            .andExpect(jsonPath("$[?(@.slotNumber == 'V-1')].occupied").value(false))
        call(guard, HttpMethod.POST, "/api/visitors/$paul/parking", """{"slotId":$slot}""").andExpect(status().isCreated)
        // An exited visitor can't be parked.
        call(guard, HttpMethod.POST, "/api/visitors/$peter/parking", """{"slotId":${visitorSlot("V-3")}}""").andExpect(status().isConflict)
    }

    @Test
    fun `an overstay is pushed once and charged per started hour when the slot is freed`() {
        setting(SocietySettingKeys.VISITOR_PARKING_HOURS, 4)
        setting(SocietySettingKeys.VISITOR_OVERSTAY_HOURLY_CHARGE, 50)
        val peter = visitor()
        val parkingId = call(guard, HttpMethod.POST, "/api/visitors/$peter/parking", """{"slotId":${visitorSlot("V-1")}}""").id()
        // Parked 5 h 10 min ago.
        val parking = parkingRepository.findById(parkingId)!!
        parking.fromAt = Instant.now().minus(Duration.ofMinutes(310))
        parkingRepository.save(parking)

        assertEquals(1, visitorParking.notifyOverstays(Instant.now()))
        assertEquals(0, visitorParking.notifyOverstays(Instant.now()))
        assertEquals(1, events.stream(VisitorOverstayed::class.java).count())
        call(guard, HttpMethod.GET, "/api/societies/$societyId/parking/visitor-slots")
            .andExpect(jsonPath("$[0].overstaying").value(true))

        call(guard, HttpMethod.POST, "/api/parking/visitor/$parkingId/free").andExpect(status().isOk)
        call(guard, HttpMethod.POST, "/api/parking/visitor/$parkingId/free").andExpect(status().isConflict)
        // 1 h 10 min past the limit = 2 started hours.
        val charge = flatCharges.ofFlat(flatA).single()
        assertEquals(BigDecimal("100.00"), charge.amount)
        assertEquals(FlatChargeKind.VISITOR_OVERSTAY, charge.kind)

        // The pushes reach the guards and the host flat.
        listOf(guard, residentA, residentB).forEach { userService.updateProfile(it.id!!, UpdateProfileCommand(fcmToken = "token-${it.id}")) }
        pushNotifier.sent.clear()
        notificationListener.onOverstayed(events.stream(VisitorOverstayed::class.java).findFirst().get())
        assertEquals(setOf("token-${guard.id}", "token-${residentA.id}"), pushNotifier.sent.single().tokens.toSet())
    }

    @Test
    fun `without an hourly charge an overstay costs nothing`() {
        setting(SocietySettingKeys.VISITOR_PARKING_HOURS, 1)
        val peter = visitor()
        val parkingId = call(guard, HttpMethod.POST, "/api/visitors/$peter/parking", """{"slotId":${visitorSlot("V-1")}}""").id()
        val parking = parkingRepository.findById(parkingId)!!
        parking.fromAt = Instant.now().minus(Duration.ofHours(3))
        parkingRepository.save(parking)
        call(guard, HttpMethod.POST, "/api/visitors/$peter/exit").andExpect(status().isOk)
        assertEquals(0, flatCharges.ofFlat(flatA).size)
    }

    // ---- Violations ----

    @Test
    fun `a report matches the registered vehicle's flat, which replies once without seeing the reporter`() {
        registeredCar()
        val id = report(guard, "mh 12 ab 1234").andExpect(status().isCreated)
            .andExpect(jsonPath("$.registered").value(true))
            .andExpect(jsonPath("$.flat").value("A-102"))
            .id()
        report(guard, "MH12AB1234", place = null).andExpect(status().isBadRequest)
        call(committee, HttpMethod.GET, "/api/parking/violations/$id")
            .andExpect(jsonPath("$.view").value("FULL"))
            .andExpect(jsonPath("$.reportedBy.name").value("GUARD user"))
            .andExpect(jsonPath("$.flatOffences").value(0))
        call(residentB, HttpMethod.GET, "/api/flats/$flatB/parking/violations")
            .andExpect(jsonPath("$[0].id").value(id))
            .andExpect(jsonPath("$[0].reportedBy").doesNotExist())
        call(residentA, HttpMethod.GET, "/api/parking/violations/$id").andExpect(status().isForbidden)

        call(residentA, HttpMethod.POST, "/api/parking/violations/$id/reply", """{"text":"Not us"}""").andExpect(status().isForbidden)
        call(residentB, HttpMethod.POST, "/api/parking/violations/$id/reply", """{"text":"Our slot was blocked by a delivery van"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.reply").value("Our slot was blocked by a delivery van"))
        call(residentB, HttpMethod.POST, "/api/parking/violations/$id/reply", """{"text":"Again"}""").andExpect(status().isConflict)

        val reported = events.stream(ViolationReported::class.java).findFirst().get()
        assertEquals(flatB, reported.flatId)
    }

    @Test
    fun `a fine goes on the flat's next bill, and offences are counted`() {
        call(secretary, HttpMethod.POST, "/api/societies/$societyId/maintenance/charge-heads", """{"name":"Maintenance","calcType":"FIXED","amount":1000}""")
            .andExpect(status().isCreated)
        setting(SocietySettingKeys.VIOLATION_FINE_AMOUNT, 300)
        registeredCar()
        val first = report(residentA, "MH12AB1234").id()
        val second = report(guard, "MH12AB1234", "DOUBLE_PARKING").id()
        call(residentA, HttpMethod.POST, "/api/parking/violations/$first/decide", """{"outcome":"FINE"}""").andExpect(status().isForbidden)
        call(committee, HttpMethod.POST, "/api/parking/violations/$first/decide", """{"outcome":"FINE"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("FINED"))
            .andExpect(jsonPath("$.fineAmount").value(300))
        call(committee, HttpMethod.POST, "/api/parking/violations/$first/decide", """{"outcome":"WARN"}""").andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/parking/violations/$second/decide", """{"outcome":"WARN","note":"Second time this month"}""")
            .andExpect(jsonPath("$.status").value("WARNED"))
            .andExpect(jsonPath("$.flatOffences").value(2))

        val cycle = call(secretary, HttpMethod.POST, "/api/societies/$societyId/maintenance/cycles",
            """{"periodStart":"2026-12-01","periodEnd":"2026-12-31","dueDate":"2026-12-15"}""").andExpect(status().isCreated).id()
        val billId = JsonPath.read<List<Number>>(
            call(secretary, HttpMethod.GET, "/api/maintenance/bills?societyId=$societyId&cycleId=$cycle&flatId=$flatB").andReturn().response.contentAsString, "$[*].id",
        ).single()
        call(secretary, HttpMethod.GET, "/api/maintenance/bills/$billId")
            .andExpect(jsonPath("$.total").value(1300))
            .andExpect(jsonPath("$.lines[?(@.calcType == 'CHARGE')].amount").value(300.0))
    }

    @Test
    fun `unregistered vehicles stay a gate record and can't be warned or fined`() {
        val id = report(guard, "KA01XY0001", "UNREGISTERED").id()
        call(committee, HttpMethod.GET, "/api/parking/violations/$id").andExpect(jsonPath("$.registered").value(false))
        call(committee, HttpMethod.POST, "/api/parking/violations/$id/decide", """{"outcome":"FINE","amount":200}""").andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/parking/violations/$id/decide", """{"outcome":"WARN"}""").andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/parking/violations/$id/decide", """{"outcome":"DISMISS","note":"Delivery, left at once"}""")
            .andExpect(jsonPath("$.status").value("DISMISSED"))
        // The reporter sees their own report, without names.
        call(guard, HttpMethod.GET, "/api/parking/violations/$id").andExpect(jsonPath("$.view").value("FLAT"))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/violations?status=DISMISSED").andExpect(jsonPath("$.length()").value(1))
        val csv = call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/export?what=violations")
            .andExpect(content().contentTypeCompatibleWith("text/csv")).andReturn().response.contentAsString
        assertEquals("reported_at,vehicle,kind,flat,slot,place,reported_by,status,fine,reply,decision_note", csv.lines()[0])
    }

    // ---- A suspended subscription ----

    @Test
    fun `while suspended the gate keeps working but the committee's decisions stop`() {
        val slot = visitorSlot("V-1")
        registeredCar()
        val reportId = report(guard, "MH12AB1234").id()
        subscriptionService.startSubscription(societyId, planRepository.findByCode("STANDARD")!!.id!!, BillingCycle.MONTHLY, null)
        val subscription = subscriptionRepository.findBySociety(societyId)!!
        subscription.status = SubscriptionStatus.SUSPENDED
        subscriptionRepository.save(subscription)

        call(guard, HttpMethod.POST, "/api/visitors/${visitor()}/parking", """{"slotId":$slot}""").andExpect(status().isCreated)
        report(residentA, "MH12AB1234").andExpect(status().isCreated)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/vehicles/search?number=AB12").andExpect(status().isOk)
        call(committee, HttpMethod.POST, "/api/parking/violations/$reportId/decide", """{"outcome":"FINE"}""").andExpect(status().isPaymentRequired)
        call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"X","vehicleType":"CAR"}""")
            .andExpect(status().isPaymentRequired)
        // (A plan without parking answers 402 even at the gate: ParkingIntegrationTest.)
    }
}
