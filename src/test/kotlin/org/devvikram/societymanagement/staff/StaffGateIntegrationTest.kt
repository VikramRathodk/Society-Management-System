package org.devvikram.societymanagement.staff

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.maintenance.RecordingPushNotifier
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.staff.model.StaffEntry
import org.devvikram.societymanagement.staff.repository.StaffEntryRepository
import org.devvikram.societymanagement.staff.service.StaffGateService
import org.devvikram.societymanagement.staff.service.StaffMoved
import org.devvikram.societymanagement.staff.service.StaffNotificationListener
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The gate end to end: lookup, refusals, check-in and out, pushes, inside-now, the end-of-day check-out,
// the log and attendance. Real local Postgres, rolled back after each test.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
@RecordApplicationEvents
class StaffGateIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var gateService: StaffGateService
    @Autowired lateinit var entryRepository: StaffEntryRepository
    @Autowired lateinit var notificationListener: StaffNotificationListener
    @Autowired lateinit var pushNotifier: RecordingPushNotifier
    @Autowired lateinit var events: ApplicationEvents

    private val zone = ZoneId.of("Asia/Kolkata")

    private var societyId = 0L
    private var flatA = 0L
    private var flatB = 0L
    private lateinit var residentA: User
    private lateinit var residentB: User
    private lateinit var guard: User
    private lateinit var committee: User
    private lateinit var secretary: User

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
        societyId = societyService.createSociety("Gate Test Society").id!!
        val wing = wingService.addWing(societyId, "A")
        flatA = flatService.addFlat(wing.id!!, "101").id!!
        flatB = flatService.addFlat(wing.id!!, "102").id!!
        residentA = user("RESIDENT", flatId = flatA)
        residentB = user("RESIDENT", flatId = flatB)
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
            else -> error("Unsupported $method")
        }.header("Authorization", bearer(user))
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(request)
    }

    private fun ResultActions.read(path: String): Any? = JsonPath.read(andReturn().response.contentAsString, path)

    // A person working for flat A, added by its resident; verified by the committee unless told not to.
    private fun helper(name: String = "Sunita", verified: Boolean = true): Long {
        val id = (
            mockMvc.perform(
                multipart("/api/flats/$flatA/staff")
                    .param("name", name).param("phone", randomPhone()).param("staffType", "MAID")
                    .header("Authorization", bearer(residentA))
            ).andExpect(status().isCreated).read("$.id") as Number
            ).toLong()
        if (verified) call(committee, HttpMethod.POST, "/api/staff/$id/verify").andExpect(status().isOk)
        return id
    }

    private fun codeOf(staffId: Long) = call(committee, HttpMethod.GET, "/api/staff/$staffId").read("$.entryCode") as String

    private fun at(day: LocalDate, time: String) = day.atTime(LocalTime.parse(time)).atZone(zone).toInstant()

    // ---- Lookup ----

    @Test
    fun `the guard finds a person by code, QR or name and sees whether they may come in`() {
        val staffId = helper()
        val code = codeOf(staffId)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=$code")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].allowed").value(true))
            .andExpect(jsonPath("$[0].inside").value(false))
            .andExpect(jsonPath("$[0].staff.view").value("GATE"))
            .andExpect(jsonPath("$[0].staff.phone").doesNotExist())
            .andExpect(jsonPath("$[0].staff.links[0].flat").value("A-101"))
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=STAFF:$societyId:$code")
            .andExpect(jsonPath("$[0].staff.id").value(staffId))
        // A card from another society finds nobody.
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=STAFF:999999:$code")
            .andExpect(jsonPath("$.length()").value(0))
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?q=suni")
            .andExpect(jsonPath("$[0].staff.id").value(staffId))
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=12").andExpect(status().isBadRequest)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?q=s").andExpect(status().isBadRequest)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate").andExpect(status().isBadRequest)

        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=$code").andExpect(status().isForbidden)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=$code").andExpect(status().isForbidden)
        call(secretary, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=$code").andExpect(status().isOk)
    }

    // ---- Refusals ----

    @Test
    fun `pending, rejected, blocked and unlinked people are refused with the reason`() {
        val pending = helper("Pending Person", verified = false)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?q=pending")
            .andExpect(jsonPath("$[0].allowed").value(false))
            .andExpect(jsonPath("$[0].refusal").value("Not verified yet: the committee has to check their ID first"))
        call(guard, HttpMethod.POST, "/api/staff/$pending/check-in").andExpect(status().isConflict)

        val rejected = helper("Rejected Person", verified = false)
        call(committee, HttpMethod.POST, "/api/staff/$rejected/reject", """{"reason":"Fake ID"}""").andExpect(status().isOk)
        val message = call(guard, HttpMethod.POST, "/api/staff/$rejected/check-in").andExpect(status().isConflict).read("$.message") as String
        assertTrue(message.contains("Fake ID"), message)

        val blocked = helper("Blocked Person")
        call(committee, HttpMethod.POST, "/api/staff/$blocked/block", """{"reason":"Theft"}""").andExpect(status().isOk)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?code=${codeOf(blocked)}")
            .andExpect(jsonPath("$[0].refusal").value("Blocked by the committee, do not allow: Theft"))
        call(guard, HttpMethod.POST, "/api/staff/$blocked/check-in").andExpect(status().isConflict)

        val unlinked = helper("Unlinked Person")
        call(residentA, HttpMethod.POST, "/api/flats/$flatA/staff/$unlinked/link/end").andExpect(status().isOk)
        call(guard, HttpMethod.POST, "/api/staff/$unlinked/check-in").andExpect(status().isConflict)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/gate?q=unlinked")
            .andExpect(jsonPath("$[0].refusal").value("Doesn't work for any flat at the moment"))

        // Society staff need no flat, but not after they leave.
        val gardener = call(
            secretary, HttpMethod.POST, "/api/societies/$societyId/staff/society",
            """{"name":"Gopal","phone":"${randomPhone()}","staffType":"GARDENER"}""",
        ).read("$.id") as Number
        call(guard, HttpMethod.POST, "/api/staff/$gardener/check-in").andExpect(status().isOk)
        call(guard, HttpMethod.POST, "/api/staff/$gardener/check-out").andExpect(status().isOk)
        call(secretary, HttpMethod.PUT, "/api/staff/$gardener", """{"society":{"leftOn":"${LocalDate.now(zone).minusDays(1)}"}}""")
            .andExpect(status().isOk)
        call(guard, HttpMethod.POST, "/api/staff/$gardener/check-in").andExpect(status().isConflict)
    }

    // ---- In and out ----

    @Test
    fun `check-in once, check-out once, and who is inside`() {
        val staffId = helper()
        call(residentA, HttpMethod.POST, "/api/staff/$staffId/check-in").andExpect(status().isForbidden)
        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-in")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.inside").value(true))
            .andExpect(jsonPath("$.allowed").value(false))
            .andExpect(jsonPath("$.inAt").isString)
        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-in").andExpect(status().isConflict)

        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/inside")
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].staff.name").value("Sunita"))
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff/inside").andExpect(status().isForbidden)

        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-out")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.inside").value(false))
            .andExpect(jsonPath("$.allowed").value(true))
        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-out").andExpect(status().isConflict)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff/inside").andExpect(jsonPath("$.length()").value(0))

        // Blocked while inside: they can still be checked out.
        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-in").andExpect(status().isOk)
        call(committee, HttpMethod.POST, "/api/staff/$staffId/block", """{"reason":"Theft"}""").andExpect(status().isOk)
        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-out").andExpect(status().isOk)
    }

    @Test
    fun `arrival pushes go only to linked flats that want them`() {
        val staffId = helper()
        // Flat B links them with pushes off.
        call(residentB, HttpMethod.POST, "/api/flats/$flatB/staff/$staffId/link", """{"notify":false}""").andExpect(status().isCreated)
        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-in").andExpect(status().isOk)
        call(guard, HttpMethod.POST, "/api/staff/$staffId/check-out").andExpect(status().isOk)
        val moved = events.stream(StaffMoved::class.java).toList()
        assertEquals(listOf(true, false), moved.map { it.arrived })
        moved.forEach { assertEquals(setOf(flatA), it.flatIds) }

        // The listener reaches the residents of those flats.
        val aToken = "token-${residentA.id}"
        userService.updateProfile(residentA.id!!, UpdateProfileCommand(fcmToken = aToken))
        userService.updateProfile(residentB.id!!, UpdateProfileCommand(fcmToken = "token-${residentB.id}"))
        pushNotifier.sent.clear()
        notificationListener.onMoved(moved.first())
        val push = pushNotifier.sent.single()
        assertEquals(listOf(aToken), push.tokens.toList())
        assertEquals("Sunita arrived", push.title)
        assertEquals("STAFF_ARRIVED", push.data["type"])
    }

    // ---- End of day ----

    @Test
    fun `auto check-out closes entries at the society's time and leaves today's open`() {
        val first = helper("First")
        val second = helper("Second")
        val third = helper("Third")
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val dayBefore = today.minusDays(2)
        val old = entryRepository.save(StaffEntry(first, societyId, at(dayBefore, "10:00"), guard.id!!))
        val late = entryRepository.save(StaffEntry(second, societyId, at(yesterday, "23:30"), guard.id!!))
        val current = entryRepository.save(StaffEntry(third, societyId, at(today, "08:00"), guard.id!!))

        val closed = gateService.autoCheckout(at(today, "12:00"))
        assertEquals(1, closed)
        assertEquals(at(dayBefore, "23:00"), old.outAt)
        assertTrue(old.autoCheckout)
        assertNull(old.outBy)
        // Came in after 23:00: closed at the next day's 23:00, not yet.
        assertNull(late.outAt)
        assertNull(current.outAt)

        assertEquals(2, gateService.autoCheckout(at(today, "23:05")))
        assertEquals(at(today, "23:00"), late.outAt)

        // Empty time: never.
        settingsService.update(societyId, mapOf(SocietySettingKeys.STAFF_AUTO_CHECKOUT_TIME to ""), secretary.id!!)
        val again = entryRepository.save(StaffEntry(first, societyId, at(yesterday, "09:00"), guard.id!!))
        assertEquals(0, gateService.autoCheckout(at(today, "23:59")))
        assertNull(again.outAt)
    }

    // ---- Log and attendance ----

    @Test
    fun `attendance counts days and hours, residents see only their own staff`() {
        val sunita = helper("Sunita")
        val ravi = helper("Ravi")
        call(residentA, HttpMethod.POST, "/api/flats/$flatA/staff/$ravi/link/end").andExpect(status().isOk)
        val month = YearMonth.now(zone).minusMonths(1)
        fun visit(staffId: Long, day: Int, from: String, to: String) {
            val entry = StaffEntry(staffId, societyId, at(month.atDay(day), from), guard.id!!)
            entry.outAt = at(month.atDay(day), to)
            entry.outBy = guard.id
            entryRepository.save(entry)
        }
        visit(sunita, 3, "08:00", "09:30")
        visit(sunita, 3, "17:00", "18:00")
        visit(sunita, 4, "08:00", "09:00")

        call(committee, HttpMethod.GET, "/api/societies/$societyId/staff/attendance?month=$month")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@.staff.name == 'Sunita')].daysPresent").value(2))
            .andExpect(jsonPath("$[?(@.staff.name == 'Sunita')].minutes").value(210))
            .andExpect(jsonPath("$[?(@.staff.name == 'Sunita')].visits").value(3))
            .andExpect(jsonPath("$[?(@.staff.name == 'Ravi')].daysPresent").value(0))

        call(committee, HttpMethod.GET, "/api/societies/$societyId/staff/entries?from=${month.atDay(1)}&to=${month.atEndOfMonth()}")
            .andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[0].minutes").value(90))

        // Flat A's links began this month, so last month's visits aren't theirs to see.
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff/entries?from=${month.atDay(1)}&to=${month.atEndOfMonth()}&flatId=$flatA")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(0))
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff/entries?from=${month.atDay(1)}&to=${month.atEndOfMonth()}")
            .andExpect(status().isForbidden)
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff/attendance?month=$month&flatId=$flatB")
            .andExpect(status().isForbidden)

        // This month: flat A sees Sunita's visit, and Ravi (who worked for them this month) with zeros.
        val today = LocalDate.now(zone)
        call(guard, HttpMethod.POST, "/api/staff/$sunita/check-in").andExpect(status().isOk)
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff/attendance?month=${YearMonth.from(today)}&flatId=$flatA")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[?(@.staff.name == 'Sunita')].daysPresent").value(1))
            .andExpect(jsonPath("$[?(@.staff.name == 'Ravi')].visits").value(0))
        call(residentB, HttpMethod.GET, "/api/societies/$societyId/staff/attendance?month=${YearMonth.from(today)}&flatId=$flatB")
            .andExpect(jsonPath("$.length()").value(0))

        call(committee, HttpMethod.GET, "/api/societies/$societyId/staff/attendance?month=nope").andExpect(status().isBadRequest)
    }

    @Test
    fun `the committee exports attendance as CSV`() {
        val sunita = helper("Sunita")
        val month = YearMonth.now(zone).minusMonths(1)
        val entry = StaffEntry(sunita, societyId, at(month.atDay(5), "08:00"), guard.id!!)
        entry.outAt = at(month.atDay(5), "09:45")
        entryRepository.save(entry)

        val csv = call(committee, HttpMethod.GET, "/api/societies/$societyId/staff/attendance/export?month=$month")
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith("text/csv"))
            .andReturn().response.contentAsString
        val lines = csv.trim().lines()
        assertEquals("staff_id,name,kind,type,days_present,hours,visits,days", lines[0])
        assertEquals("$sunita,Sunita,DOMESTIC,MAID,1,1.75,1,5", lines.single { it.contains("Sunita") })
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff/attendance/export?month=$month").andExpect(status().isForbidden)
    }
}
