package org.devvikram.societymanagement.parking

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.maintenance.model.FlatChargeKind
import org.devvikram.societymanagement.maintenance.service.FlatChargeService
import org.devvikram.societymanagement.maintenance.service.NewFlatCharge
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
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals

// Parking on the maintenance bill: a line per slot held on the issue day, free slots, one-off flat
// charges billed once, and where finance books them. Real local Postgres, rolled back after each test.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
class ParkingChargesIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var flatCharges: FlatChargeService

    private val today = LocalDate.now(ZoneId.of("Asia/Kolkata"))

    private var societyId = 0L
    private var flatA = 0L
    private var flatB = 0L
    private var flatC = 0L
    private lateinit var secretary: User
    private lateinit var resident: User

    private fun period(start: String, end: String) = """{"periodStart":"$start","periodEnd":"$end","dueDate":"$start"}"""
    private val quarter = period("2026-10-01", "2026-12-31")
    private val january = period("2027-01-01", "2027-01-31")

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    @BeforeEach
    fun setUp() {
        societyId = societyService.createSociety("Parking Charges Society").id!!
        val wing = wingService.addWing(societyId, "A").id!!
        flatA = flatService.addFlat(wing, "101").id!!
        flatB = flatService.addFlat(wing, "102").id!!
        flatC = flatService.addFlat(wing, "103").id!!
        secretary = userService.createUser(
            CreateUserCommand("Secretary", randomPhone(), rawPassword = "secret123", role = AssignRoleCommand("SECRETARY", societyId)),
        )
        resident = userService.createUser(
            CreateUserCommand("Resident", randomPhone(), rawPassword = "secret123", role = AssignRoleCommand("RESIDENT", societyId, flatA)),
        )
        call(HttpMethod.POST, "/api/societies/$societyId/maintenance/charge-heads", """{"name":"Maintenance","calcType":"FIXED","amount":1000}""")
            .andExpect(status().isCreated)
        setting(SocietySettingKeys.PARKING_CHARGE_CAR_COVERED, 800)
        setting(SocietySettingKeys.PARKING_CHARGE_CAR_OPEN, 500)
        setting(SocietySettingKeys.PARKING_CHARGE_BIKE, 200)
    }

    private fun bearer(user: User) = "Bearer ${jwtService.generateToken(user)}"

    private fun call(method: HttpMethod, path: String, body: String? = null, by: User = secretary): ResultActions {
        val request = (if (method == HttpMethod.GET) get(path) else post(path)).header("Authorization", bearer(by))
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(request)
    }

    private fun json(result: ResultActions) = result.andReturn().response.contentAsString

    private fun setting(key: String, value: Any) = settingsService.update(societyId, mapOf(key to value), secretary.id!!)

    private fun slot(number: String, type: String = "CAR", covered: Boolean = false, extra: String = ""): Long =
        JsonPath.read<Number>(
            json(
                call(HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"$number","vehicleType":"$type","covered":$covered$extra}""")
                    .andExpect(status().isCreated)
            ),
            "$.id",
        ).toLong()

    private fun allot(slotId: Long, flatId: Long, from: LocalDate = today) =
        call(HttpMethod.POST, "/api/parking/slots/$slotId/allot", """{"flatId":$flatId,"from":"$from"}""").andExpect(status().isOk)

    private fun issue(p: String = quarter): Long =
        JsonPath.read<Number>(json(call(HttpMethod.POST, "/api/societies/$societyId/maintenance/cycles", p).andExpect(status().isCreated)), "$.id").toLong()

    private fun bill(cycleId: Long, flatId: Long): String {
        val list = json(call(HttpMethod.GET, "/api/maintenance/bills?societyId=$societyId&cycleId=$cycleId&flatId=$flatId"))
        val id = JsonPath.read<List<Number>>(list, "$[*].id").single().toLong()
        return json(call(HttpMethod.GET, "/api/maintenance/bills/$id"))
    }

    private fun lines(bill: String, type: String): List<Map<String, Any?>> = JsonPath.read(bill, "$.lines[?(@.calcType == '$type')]")

    private fun total(bill: String) = BigDecimal(JsonPath.read<Any>(bill, "$.total").toString()).setScale(2)

    private fun d(value: String) = BigDecimal(value).setScale(2)

    // ---- Slot lines ----

    @Test
    fun `slots held on the issue day add a line for each month of the cycle`() {
        allot(slot("C-1", covered = true), flatA)
        // Held earlier and released: no line.
        val bike = slot("B-1", "BIKE")
        allot(bike, flatB, today.minusDays(10))
        call(HttpMethod.POST, "/api/parking/slots/$bike/release", """{"on":"${today.minusDays(1)}"}""").andExpect(status().isOk)
        // Starts tomorrow: no line yet.
        allot(slot("C-2"), flatC, today.plusDays(1))
        // Its own charge beats the setting.
        allot(slot("B-2", "BIKE", extra = ""","monthlyCharge":150"""), flatA)

        val preview = json(call(HttpMethod.POST, "/api/societies/$societyId/maintenance/cycles/preview", quarter).andExpect(status().isOk))
        val cycle = issue()

        val a = bill(cycle, flatA)
        val parking = lines(a, "PARKING")
        assertEquals(listOf("Parking · slot B-2", "Parking · slot C-1"), parking.map { it["headName"] })
        assertEquals(listOf(d("450"), d("2400")), parking.map { BigDecimal(it["amount"].toString()).setScale(2) })
        assertEquals("Covered car slot · 3 months", parking[1]["note"])
        assertEquals(d("3850"), total(a))
        assertEquals(0, lines(bill(cycle, flatB), "PARKING").size)
        assertEquals(0, lines(bill(cycle, flatC), "PARKING").size)
        // The preview promised the same.
        assertEquals(d("3850"), BigDecimal(JsonPath.read<List<Any>>(preview, "$.bills[?(@.flatId == $flatA)].total").single().toString()).setScale(2))
    }

    @Test
    fun `free slots skip the cheapest of each flat, and slots that cost nothing add no line`() {
        setting(SocietySettingKeys.FREE_SLOTS_PER_FLAT, 1)
        allot(slot("C-1", covered = true), flatA)
        allot(slot("B-1", "BIKE"), flatA)
        allot(slot("C-2", covered = false), flatB)
        allot(slot("O-1", "OTHER"), flatC) // no charge set for other vehicles
        val cycle = issue(january)

        assertEquals(listOf("Parking · slot C-1"), lines(bill(cycle, flatA), "PARKING").map { it["headName"] })
        assertEquals(0, lines(bill(cycle, flatB), "PARKING").size)
        assertEquals(0, lines(bill(cycle, flatC), "PARKING").size)
    }

    // ---- One-off charges ----

    @Test
    fun `a one-off charge is billed once, and back for the next bill when its cycle is cancelled`() {
        val charge = JsonPath.read<Number>(
            json(
                call(HttpMethod.POST, "/api/societies/$societyId/maintenance/flat-charges", """{"flatId":$flatA,"description":"Lift card replacement","amount":350}""")
                    .andExpect(status().isCreated)
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andExpect(jsonPath("$.flat").value("A-101"))
            ),
            "$.id",
        ).toLong()
        call(HttpMethod.POST, "/api/societies/$societyId/maintenance/flat-charges", """{"flatId":$flatA,"description":"x","amount":0}""")
            .andExpect(status().isBadRequest)
        call(HttpMethod.POST, "/api/societies/$societyId/maintenance/flat-charges", """{"flatId":$flatA,"description":"x","amount":10}""", by = resident)
            .andExpect(status().isForbidden)

        val first = issue()
        val line = lines(bill(first, flatA), "CHARGE").single()
        assertEquals("Lift card replacement", line["headName"])
        assertEquals(d("1350"), total(bill(first, flatA)))
        call(HttpMethod.GET, "/api/societies/$societyId/maintenance/flat-charges?status=BILLED")
            .andExpect(jsonPath("$[0].id").value(charge))
        call(HttpMethod.POST, "/api/maintenance/flat-charges/$charge/cancel", """{"reason":"late"}""").andExpect(status().isConflict)

        // The next cycle doesn't bill it again.
        val second = issue(january)
        assertEquals(0, lines(bill(second, flatA), "CHARGE").size)

        // Cancelling the first cycle puts it back for the next bill.
        call(HttpMethod.POST, "/api/maintenance/cycles/$first/cancel", """{"reason":"Wrong rates"}""").andExpect(status().isOk)
        call(HttpMethod.GET, "/api/societies/$societyId/maintenance/flat-charges?status=PENDING")
            .andExpect(jsonPath("$[0].id").value(charge))
            .andExpect(jsonPath("$[0].billId").doesNotExist())
        val again = issue()
        assertEquals(1, lines(bill(again, flatA), "CHARGE").size)

        // A pending charge can be cancelled; it never reaches a bill.
        val other = flatCharges.add(NewFlatCharge(flatB, "Damaged gate", BigDecimal("900"), FlatChargeKind.OTHER), secretary.id!!)
        call(HttpMethod.POST, "/api/maintenance/flat-charges/${other.id}/cancel", """{"reason":""}""").andExpect(status().isBadRequest)
        call(HttpMethod.POST, "/api/maintenance/flat-charges/${other.id}/cancel", """{"reason":"Repaired by the resident"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CANCELLED"))
        call(HttpMethod.POST, "/api/maintenance/cycles/$second/cancel", """{"reason":"redo"}""").andExpect(status().isOk)
        assertEquals(0, lines(bill(issue(january), flatB), "CHARGE").size)
    }

    @Test
    fun `a source record is charged at most once`() {
        flatCharges.add(NewFlatCharge(flatA, "Parking fine", BigDecimal("500"), FlatChargeKind.PARKING_FINE, "PARKING", 77), null)
        assertThrows<ConflictException> {
            flatCharges.add(NewFlatCharge(flatA, "Parking fine", BigDecimal("500"), FlatChargeKind.PARKING_FINE, "PARKING", 77), null)
        }
    }

    // ---- The books ----

    @Test
    fun `slot charges credit parking income and fines their own ledger`() {
        call(HttpMethod.POST, "/api/societies/$societyId/finance/chart").andExpect(status().isCreated)
        val accounts = json(call(HttpMethod.GET, "/api/societies/$societyId/finance/accounts"))
        fun id(key: String) = JsonPath.read<List<Number>>(accounts, "$[?(@.systemKey == '$key')].id").single().toLong()
        val cash = id("CASH")
        call(HttpMethod.POST, "/api/societies/$societyId/finance/start", """{"startDate":"2026-04-01","openings":[{"accountId":$cash,"amount":1000}]}""")
            .andExpect(status().isCreated)

        allot(slot("C-1", covered = true), flatA)
        flatCharges.add(NewFlatCharge(flatB, "Fine: parked in the fire lane", BigDecimal("500"), FlatChargeKind.PARKING_FINE, "PARKING", 1), null)
        flatCharges.add(NewFlatCharge(flatC, "Visitor overstay", BigDecimal("120"), FlatChargeKind.VISITOR_OVERSTAY, "PARKING_VISITOR", 1), null)
        issue()

        fun balance(key: String): BigDecimal {
            val now = json(call(HttpMethod.GET, "/api/societies/$societyId/finance/accounts"))
            return BigDecimal(JsonPath.read<List<Any>>(now, "$[?(@.systemKey == '$key')].balance").single().toString()).setScale(2)
        }
        assertEquals(d("2520"), balance("PARKING_INCOME"))
        assertEquals(d("500"), balance("FINES_INCOME"))
        assertEquals(d("3000"), balance("MAINTENANCE_INCOME"))
    }
}
