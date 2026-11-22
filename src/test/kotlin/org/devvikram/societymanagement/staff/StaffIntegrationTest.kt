package org.devvikram.societymanagement.staff

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.maintenance.RecordingPushNotifier
import org.devvikram.societymanagement.staff.service.StaffBlocked
import org.devvikram.societymanagement.staff.service.StaffNotificationListener
import org.devvikram.societymanagement.staff.service.StaffReviewed
import org.devvikram.societymanagement.staff.service.StaffVerificationPending
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.devvikram.societymanagement.society.service.WingService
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
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

// Staff registry end to end through the controllers: adding help, linking by phone, verification,
// blocking, codes, society staff and who sees what. Real local Postgres, rolled back after each test.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
class StaffIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var notificationListener: StaffNotificationListener
    @Autowired lateinit var pushNotifier: RecordingPushNotifier

    private var societyId = 0L
    private var flatA = 0L
    private var flatB = 0L
    private lateinit var residentA: User
    private lateinit var residentB: User
    private lateinit var guard: User
    private lateinit var committee: User
    private lateinit var secretary: User
    private lateinit var outsideResident: User
    private var outsideFlat = 0L

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
    private val pdf = "%PDF-1.4 test".toByteArray()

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
        societyId = societyService.createSociety("Staff Test Society").id!!
        val wing = wingService.addWing(societyId, "A")
        flatA = flatService.addFlat(wing.id!!, "101").id!!
        flatB = flatService.addFlat(wing.id!!, "102").id!!
        residentA = user("RESIDENT", flatId = flatA)
        residentB = user("RESIDENT", flatId = flatB)
        guard = user("GUARD")
        committee = user("COMMITTEE")
        secretary = user("SECRETARY")
        val other = societyService.createSociety("Other Staff Society").id!!
        outsideFlat = flatService.addFlat(wingService.addWing(other, "B").id!!, "201").id!!
        outsideResident = user("RESIDENT", inSociety = other, flatId = outsideFlat)
    }

    private fun bearer(user: User) = "Bearer ${jwtService.generateToken(user)}"

    private fun call(user: User, method: HttpMethod, path: String, body: String? = null): ResultActions {
        val request = when (method) {
            HttpMethod.GET -> get(path)
            HttpMethod.POST -> post(path)
            HttpMethod.PUT -> put(path)
            HttpMethod.PATCH -> patch(path)
            else -> error("Unsupported $method")
        }.header("Authorization", bearer(user))
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(request)
    }

    private fun addHelp(
        by: User,
        flatId: Long,
        phone: String = randomPhone(),
        name: String = "Sunita",
        staffType: String = "MAID",
        withFiles: Boolean = true,
    ): ResultActions {
        val request = multipart("/api/flats/$flatId/staff")
            .param("name", name)
            .param("phone", phone)
            .param("staffType", staffType)
            .param("idType", "AADHAAR")
            .param("idNumber", "1234 5678 9012")
            .param("work", "Cleaning")
            .param("days", "MONDAY,WEDNESDAY")
            .param("timeFrom", "08:00")
            .param("timeTo", "09:30")
            .header("Authorization", bearer(by))
        if (withFiles) {
            request.file(MockMultipartFile("photo", "photo.jpg", "image/jpeg", jpeg))
            request.file(MockMultipartFile("idProof", "aadhaar.pdf", "application/pdf", pdf))
        }
        return mockMvc.perform(request)
    }

    private fun ResultActions.id(): Long = JsonPath.read<Number>(andReturn().response.contentAsString, "$.id").toLong()

    private fun ResultActions.text(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)

    private fun setting(key: String, value: Any) = settingsService.update(societyId, mapOf(key to value), secretary.id!!)

    private fun pending(by: User = residentA, flatId: Long = flatA, phone: String = randomPhone()): Long =
        addHelp(by, flatId, phone).andExpect(status().isCreated).id()

    // ---- Adding help ----

    @Test
    fun `a resident adds help to their own flat, pending until the committee verifies`() {
        addHelp(residentA, flatA, phone = "+91 98765-43210")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.kind").value("DOMESTIC"))
            .andExpect(jsonPath("$.view").value("FLAT"))
            .andExpect(jsonPath("$.phone").value("9876543210"))
            .andExpect(jsonPath("$.entryCode").isString)
            .andExpect(jsonPath("$.photoUrl").isString)
            // A resident never sees the ID itself, only the committee does.
            .andExpect(jsonPath("$.idLast4").doesNotExist())
            .andExpect(jsonPath("$.idProofUrl").doesNotExist())
            .andExpect(jsonPath("$.links.length()").value(1))
            .andExpect(jsonPath("$.links[0].flat").value("A-101"))
            .andExpect(jsonPath("$.links[0].work").value("Cleaning"))
            .andExpect(jsonPath("$.links[0].days[0]").value("MONDAY"))
            .andExpect(jsonPath("$.links[0].timeFrom").value("08:00:00"))
            .andExpect(jsonPath("$.links[0].notify").value(true))

        call(residentA, HttpMethod.GET, "/api/flats/$flatA/staff")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("Sunita"))
    }

    @Test
    fun `residents act only on their own flat`() {
        addHelp(residentA, flatB).andExpect(status().isForbidden)
        addHelp(outsideResident, flatA).andExpect(status().isForbidden)
        call(residentA, HttpMethod.GET, "/api/flats/$flatB/staff").andExpect(status().isForbidden)
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/staff").andExpect(status().isForbidden)

        val staffId = pending()
        call(residentB, HttpMethod.GET, "/api/staff/$staffId").andExpect(status().isForbidden)
        call(residentB, HttpMethod.POST, "/api/flats/$flatA/staff/$staffId/link/end").andExpect(status().isForbidden)
        call(residentB, HttpMethod.PUT, "/api/staff/$staffId", """{"name":"Changed"}""").andExpect(status().isForbidden)
        call(outsideResident, HttpMethod.POST, "/api/flats/$outsideFlat/staff/$staffId/link").andExpect(status().isNotFound)
    }

    @Test
    fun `the same phone links the existing person instead of duplicating them`() {
        val phone = randomPhone()
        val staffId = pending(phone = phone)
        call(committee, HttpMethod.POST, "/api/staff/$staffId/verify").andExpect(status().isOk)

        addHelp(residentB, flatB, phone = phone).andExpect(status().isConflict)
        call(residentB, HttpMethod.GET, "/api/societies/$societyId/staff/lookup?phone=$phone&flatId=$flatB")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(staffId))
            .andExpect(jsonPath("$.name").value("Sunita"))
            .andExpect(jsonPath("$.verified").value(true))
            .andExpect(jsonPath("$.linkedToFlat").value(false))
            .andExpect(jsonPath("$.phone").doesNotExist())
        call(residentB, HttpMethod.GET, "/api/staff/$staffId/photo").andExpect(status().isOk)

        // A verified person needs no new verification; flat B sees only its own link.
        call(residentB, HttpMethod.POST, "/api/flats/$flatB/staff/$staffId/link", """{"work":"Cooking","notify":false}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("VERIFIED"))
            .andExpect(jsonPath("$.links.length()").value(1))
            .andExpect(jsonPath("$.links[0].flat").value("A-102"))
            .andExpect(jsonPath("$.links[0].notify").value(false))
        call(residentB, HttpMethod.POST, "/api/flats/$flatB/staff/$staffId/link").andExpect(status().isConflict)
        call(committee, HttpMethod.GET, "/api/staff/$staffId").andExpect(jsonPath("$.links.length()").value(2))

        call(residentB, HttpMethod.GET, "/api/societies/$societyId/staff/lookup?phone=9000000001").andExpect(status().isNotFound)
    }

    @Test
    fun `ending a link keeps it as history`() {
        val staffId = pending()
        call(residentA, HttpMethod.POST, "/api/flats/$flatA/staff/$staffId/link/end")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.links[0].active").value(false))
            .andExpect(jsonPath("$.links[0].endedOn").isString)
        call(residentA, HttpMethod.POST, "/api/flats/$flatA/staff/$staffId/link/end").andExpect(status().isNotFound)
        call(residentA, HttpMethod.GET, "/api/flats/$flatA/staff").andExpect(jsonPath("$.length()").value(0))
        call(residentA, HttpMethod.GET, "/api/flats/$flatA/staff?includeEnded=true").andExpect(jsonPath("$.length()").value(1))
        // Linked again later: a new link.
        call(residentA, HttpMethod.POST, "/api/flats/$flatA/staff/$staffId/link").andExpect(status().isCreated)
            .andExpect(jsonPath("$.links.length()").value(2))
    }

    @Test
    fun `the flat's link details can be changed`() {
        val staffId = pending()
        call(residentA, HttpMethod.PUT, "/api/flats/$flatA/staff/$staffId/link", """{"work":"Laundry","days":["SATURDAY"],"notify":false}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.links[0].work").value("Laundry"))
            .andExpect(jsonPath("$.links[0].days.length()").value(1))
            .andExpect(jsonPath("$.links[0].notify").value(false))
    }

    @Test
    fun `a flat has at most the configured number of staff`() {
        setting(SocietySettingKeys.MAX_STAFF_PER_FLAT, 1)
        pending()
        addHelp(residentA, flatA).andExpect(status().isConflict)
        setting(SocietySettingKeys.MAX_STAFF_PER_FLAT, 0)
        addHelp(residentA, flatA).andExpect(status().isCreated)
    }

    @Test
    fun `bad input is refused`() {
        addHelp(residentA, flatA, phone = "12345").andExpect(status().isBadRequest)
        addHelp(residentA, flatA, name = " ").andExpect(status().isBadRequest)
        addHelp(residentA, flatA, staffType = "ASTRONAUT").andExpect(status().isBadRequest)
        val badPhoto = multipart("/api/flats/$flatA/staff")
            .file(MockMultipartFile("photo", "x.gif", "image/gif", "GIF89a".toByteArray()))
            .param("name", "Ramesh").param("phone", randomPhone()).param("staffType", "DRIVER")
            .header("Authorization", bearer(residentA))
        mockMvc.perform(badPhoto).andExpect(status().isBadRequest)
    }

    // ---- Verification ----

    @Test
    fun `without the verification setting, help is verified at once, and the committee's own additions always are`() {
        addHelp(committee, flatA).andExpect(status().isCreated).andExpect(jsonPath("$.status").value("VERIFIED"))
        setting(SocietySettingKeys.STAFF_VERIFICATION_REQUIRED, false)
        addHelp(residentA, flatA).andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("VERIFIED"))
    }

    @Test
    fun `the committee verifies or rejects with a reason the resident sees`() {
        val staffId = pending()
        call(committee, HttpMethod.GET, "/api/societies/$societyId/staff?status=PENDING")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].view").value("FULL"))
            .andExpect(jsonPath("$[0].idType").value("AADHAAR"))
            .andExpect(jsonPath("$[0].idLast4").value("9012"))
        call(committee, HttpMethod.GET, "/api/staff/$staffId/id-proof").andExpect(status().isOk)
        call(residentA, HttpMethod.GET, "/api/staff/$staffId/id-proof").andExpect(status().isForbidden)

        call(residentA, HttpMethod.POST, "/api/staff/$staffId/reject", """{"reason":"x"}""").andExpect(status().isForbidden)
        call(committee, HttpMethod.POST, "/api/staff/$staffId/reject", """{"reason":" "}""").andExpect(status().isBadRequest)
        call(committee, HttpMethod.POST, "/api/staff/$staffId/reject", """{"reason":"The Aadhaar scan is unreadable"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("REJECTED"))
        call(residentA, HttpMethod.GET, "/api/staff/$staffId")
            .andExpect(jsonPath("$.status").value("REJECTED"))
            .andExpect(jsonPath("$.rejectionReason").value("The Aadhaar scan is unreadable"))

        // A rejected person can't be linked elsewhere; fixing the details sends them back.
        call(committee, HttpMethod.POST, "/api/flats/$flatB/staff/$staffId/link").andExpect(status().isConflict)
        val proof = multipart(HttpMethod.PUT, "/api/staff/$staffId/id-proof")
            .file(MockMultipartFile("file", "aadhaar2.pdf", "application/pdf", pdf))
            .header("Authorization", bearer(residentA))
        mockMvc.perform(proof).andExpect(status().isOk).andExpect(jsonPath("$.status").value("PENDING"))

        call(committee, HttpMethod.POST, "/api/staff/$staffId/verify")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("VERIFIED"))
            .andExpect(jsonPath("$.rejectionReason").doesNotExist())
            .andExpect(jsonPath("$.verifiedBy.name").value("COMMITTEE user"))
        call(committee, HttpMethod.POST, "/api/staff/$staffId/verify").andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/staff/$staffId/reject", """{"reason":"late"}""").andExpect(status().isConflict)
    }

    @Test
    fun `a resident edits help they added only until it is verified`() {
        val staffId = pending()
        call(residentA, HttpMethod.PUT, "/api/staff/$staffId", """{"name":"Sunita Devi","staffType":"COOK"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.name").value("Sunita Devi"))
            .andExpect(jsonPath("$.staffType").value("COOK"))
        call(committee, HttpMethod.POST, "/api/staff/$staffId/verify").andExpect(status().isOk)
        call(residentA, HttpMethod.PUT, "/api/staff/$staffId", """{"name":"Other"}""").andExpect(status().isConflict)
        call(committee, HttpMethod.PUT, "/api/staff/$staffId", """{"name":"Sunita D."}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.name").value("Sunita D."))
    }

    // ---- Blocking ----

    @Test
    fun `the committee blocks with a reason everyone linked sees, and unblocks`() {
        val staffId = pending()
        call(committee, HttpMethod.POST, "/api/staff/$staffId/verify").andExpect(status().isOk)
        call(residentA, HttpMethod.POST, "/api/staff/$staffId/block", """{"reason":"x"}""").andExpect(status().isForbidden)
        call(committee, HttpMethod.POST, "/api/staff/$staffId/block", """{"reason":""}""").andExpect(status().isBadRequest)
        call(committee, HttpMethod.POST, "/api/staff/$staffId/block", """{"reason":"Theft reported by A-104"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.blocked").value(true))
        call(committee, HttpMethod.POST, "/api/staff/$staffId/block", """{"reason":"again"}""").andExpect(status().isConflict)

        call(residentA, HttpMethod.GET, "/api/staff/$staffId")
            .andExpect(jsonPath("$.blocked").value(true))
            .andExpect(jsonPath("$.blockReason").value("Theft reported by A-104"))
        call(guard, HttpMethod.GET, "/api/staff/$staffId")
            .andExpect(jsonPath("$.blocked").value(true))
            .andExpect(jsonPath("$.blockReason").value("Theft reported by A-104"))
        // Nobody links a blocked person.
        call(residentB, HttpMethod.POST, "/api/flats/$flatB/staff/$staffId/link").andExpect(status().isConflict)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/staff?blocked=true").andExpect(jsonPath("$.length()").value(1))

        call(committee, HttpMethod.POST, "/api/staff/$staffId/unblock", """{"reason":"Cleared by police"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.blocked").value(false))
            .andExpect(jsonPath("$.blockHistory.length()").value(2))
            .andExpect(jsonPath("$.blockHistory[0].blocked").value(true))
            .andExpect(jsonPath("$.blockHistory[1].reason").value("Cleared by police"))
        call(committee, HttpMethod.POST, "/api/staff/$staffId/unblock").andExpect(status().isConflict)
    }

    // ---- Codes ----

    @Test
    fun `entry codes are six digits, unique in the society, and regenerated by the committee`() {
        val codes = (1..5).map { addHelp(committee, flatA).andExpect(status().isCreated).text("$.entryCode") }
        codes.forEach { assertEquals(6, it.length); assertEquals(true, it.all(Char::isDigit)) }
        assertEquals(codes.size, codes.toSet().size)

        val staffId = pending()
        val before = call(residentA, HttpMethod.GET, "/api/staff/$staffId").text("$.entryCode")
        call(residentA, HttpMethod.POST, "/api/staff/$staffId/regenerate-code").andExpect(status().isForbidden)
        val after = call(committee, HttpMethod.POST, "/api/staff/$staffId/regenerate-code").andExpect(status().isOk).text("$.entryCode")
        assertNotEquals(before, after)

        call(residentA, HttpMethod.GET, "/api/staff/$staffId/card")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.entryCode").value(after))
            .andExpect(jsonPath("$.qrPayload").value("STAFF:$societyId:$after"))
            .andExpect(jsonPath("$.societyName").value("Staff Test Society"))
            .andExpect(jsonPath("$.flats[0]").value("A-101"))
        call(guard, HttpMethod.GET, "/api/staff/$staffId/card").andExpect(status().isForbidden)
    }

    // ---- Society staff and what guards see ----

    @Test
    fun `the secretary adds society staff with salary that only the secretary sees`() {
        val body = """{"name":"Ravi","phone":"${randomPhone()}","staffType":"GUARD","designation":"Night guard",
            "shiftStart":"20:00","shiftEnd":"08:00","monthlySalary":15000.50,"joinedOn":"2026-01-01"}"""
        call(committee, HttpMethod.POST, "/api/societies/$societyId/staff/society", body).andExpect(status().isForbidden)
        val staffId = call(secretary, HttpMethod.POST, "/api/societies/$societyId/staff/society", body)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.kind").value("SOCIETY"))
            .andExpect(jsonPath("$.status").value("VERIFIED"))
            .andExpect(jsonPath("$.society.designation").value("Night guard"))
            .andExpect(jsonPath("$.society.monthlySalary").value(15000.50))
            .id()

        call(committee, HttpMethod.GET, "/api/staff/$staffId")
            .andExpect(jsonPath("$.society.designation").value("Night guard"))
            .andExpect(jsonPath("$.society.monthlySalary").doesNotExist())
        call(committee, HttpMethod.PUT, "/api/staff/$staffId", """{"society":{"monthlySalary":1}}""").andExpect(status().isForbidden)
        call(secretary, HttpMethod.PUT, "/api/staff/$staffId", """{"society":{"designation":"Head guard","monthlySalary":16000,"leftOn":"2025-01-01","joinedOn":"2026-01-01"}}""")
            .andExpect(status().isBadRequest)
        call(secretary, HttpMethod.PUT, "/api/staff/$staffId", """{"society":{"designation":"Head guard","monthlySalary":16000}}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.society.designation").value("Head guard"))
            .andExpect(jsonPath("$.society.monthlySalary").value(16000))
        call(residentA, HttpMethod.GET, "/api/staff/$staffId").andExpect(status().isForbidden)
    }

    @Test
    fun `guards see name, type, status and flats, never phone, ID, code or salary`() {
        val staffId = pending()
        call(guard, HttpMethod.GET, "/api/staff/$staffId")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.view").value("GATE"))
            .andExpect(jsonPath("$.name").value("Sunita"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.links[0].flat").value("A-101"))
            .andExpect(jsonPath("$.links[0].notify").doesNotExist())
            .andExpect(jsonPath("$.phone").doesNotExist())
            .andExpect(jsonPath("$.entryCode").doesNotExist())
            .andExpect(jsonPath("$.idLast4").doesNotExist())
            .andExpect(jsonPath("$.idProofUrl").doesNotExist())
        call(guard, HttpMethod.GET, "/api/staff/$staffId/photo").andExpect(status().isOk)
        call(guard, HttpMethod.GET, "/api/staff/$staffId/id-proof").andExpect(status().isForbidden)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/staff").andExpect(status().isForbidden)

        val societyStaff = call(
            secretary, HttpMethod.POST, "/api/societies/$societyId/staff/society",
            """{"name":"Gopal","phone":"${randomPhone()}","staffType":"GARDENER","monthlySalary":9000}""",
        ).id()
        call(guard, HttpMethod.GET, "/api/staff/$societyStaff")
            .andExpect(jsonPath("$.view").value("GATE"))
            .andExpect(jsonPath("$.society").doesNotExist())
    }

    @Test
    fun `the automatic check-out time must be a 24-hour time or empty`() {
        call(secretary, HttpMethod.PATCH, "/api/societies/$societyId/settings", """{"staffAutoCheckoutTime":"25:00"}""")
            .andExpect(status().isBadRequest)
        call(secretary, HttpMethod.PATCH, "/api/societies/$societyId/settings", """{"staffAutoCheckoutTime":""}""")
            .andExpect(status().isOk)
        assertEquals("", settingsService.text(societyId, SocietySettingKeys.STAFF_AUTO_CHECKOUT_TIME))
    }

    // ---- Pushes (listeners run after commit, so they are called directly here) ----

    private fun withToken(user: User): String {
        val token = "token-${user.id}"
        userService.updateProfile(user.id!!, UpdateProfileCommand(fcmToken = token))
        return token
    }

    @Test
    fun `a pending person is announced to the committee, the review to whoever added them`() {
        val residentToken = withToken(residentA)
        val committeeToken = withToken(committee)
        val secretaryToken = withToken(secretary)
        withToken(guard)
        pushNotifier.sent.clear()

        notificationListener.onPending(StaffVerificationPending(1, societyId, "Sunita", "A-101"))
        val push = pushNotifier.sent.single()
        assertEquals(setOf(committeeToken, secretaryToken), push.tokens.toSet())
        assertEquals("Sunita for flat A-101", push.body)
        assertEquals("STAFF_VERIFICATION_PENDING", push.data["type"])

        notificationListener.onReviewed(StaffReviewed(1, "Sunita", residentA.id!!, verified = false, reason = "Blurry ID"))
        val review = pushNotifier.sent.last()
        assertEquals(listOf(residentToken), review.tokens.toList())
        assertEquals("STAFF_REJECTED", review.data["type"])
        assertEquals("Sunita: Blurry ID", review.body)
    }

    @Test
    fun `a block is announced to the residents of every flat they work for`() {
        val aToken = withToken(residentA)
        withToken(residentB)
        pushNotifier.sent.clear()

        notificationListener.onBlocked(StaffBlocked(1, "Sunita", setOf(flatA), "Theft"))
        val push = pushNotifier.sent.single()
        assertEquals(listOf(aToken), push.tokens.toList())
        assertEquals("STAFF_BLOCKED", push.data["type"])
    }
}