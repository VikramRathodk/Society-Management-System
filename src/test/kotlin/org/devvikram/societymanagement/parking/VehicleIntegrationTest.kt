package org.devvikram.societymanagement.parking

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.maintenance.RecordingPushNotifier
import org.devvikram.societymanagement.parking.service.ParkingNotificationListener
import org.devvikram.societymanagement.parking.service.VehiclePending
import org.devvikram.societymanagement.parking.service.VehicleReviewed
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals

// The vehicle registry end to end: numbers, approval and stickers, the gate search, slot links.
// Real local Postgres, rolled back after each test.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
class VehicleIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var settingsService: SocietySettingsService
    @Autowired lateinit var notificationListener: ParkingNotificationListener
    @Autowired lateinit var pushNotifier: RecordingPushNotifier

    private var societyId = 0L
    private var flatA = 0L
    private var flatB = 0L
    private lateinit var residentA: User
    private lateinit var residentB: User
    private lateinit var guard: User
    private lateinit var committee: User
    private lateinit var secretary: User

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    private fun user(roleCode: String, flatId: Long? = null, society: Long = societyId) = userService.createUser(
        CreateUserCommand(
            name = "$roleCode user",
            phone = randomPhone(),
            rawPassword = "secret123",
            role = AssignRoleCommand(roleCode = roleCode, societyId = society, flatId = flatId),
        )
    )

    @BeforeEach
    fun setUp() {
        societyId = societyService.createSociety("Vehicle Test Society").id!!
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

    private fun register(by: User, flatId: Long, number: String, type: String = "CAR", rc: Boolean = false, slotId: Long? = null): ResultActions {
        val request = multipart("/api/flats/$flatId/vehicles")
            .param("registrationNumber", number)
            .param("vehicleType", type)
            .param("make", "Maruti")
            .param("model", "Swift")
            .param("colour", "White")
            .header("Authorization", bearer(by))
        slotId?.let { request.param("slotId", it.toString()) }
        if (rc) request.file(MockMultipartFile("rc", "rc.pdf", "application/pdf", "%PDF-1.4 rc".toByteArray()))
        return mockMvc.perform(request)
    }

    private fun ResultActions.id(): Long = JsonPath.read<Number>(andReturn().response.contentAsString, "$.id").toLong()

    private fun ResultActions.text(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)

    private fun setting(key: String, value: Any) = settingsService.update(societyId, mapOf(key to value), secretary.id!!)

    private fun approvedSlotFor(flatId: Long, number: String): Long {
        val slotId = call(committee, HttpMethod.POST, "/api/societies/$societyId/parking/slots", """{"slotNumber":"$number","vehicleType":"CAR"}""")
            .andExpect(status().isCreated).id()
        call(committee, HttpMethod.POST, "/api/parking/slots/$slotId/allot", """{"flatId":$flatId}""").andExpect(status().isOk)
        return slotId
    }

    // ---- Numbers ----

    @Test
    fun `numbers are normalised and belong to one live vehicle in the society`() {
        val id = register(residentA, flatA, "mh 12 ab-1234")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.registrationNumber").value("MH12AB1234"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.stickerNumber").doesNotExist())
            .andExpect(jsonPath("$.view").value("FLAT"))
            .id()
        register(residentB, flatB, "MH12AB1234").andExpect(status().isConflict)
        register(residentA, flatA, "12").andExpect(status().isBadRequest)
        register(residentA, flatA, "ABCDEFG").andExpect(status().isBadRequest)
        register(residentA, flatA, "22 BH 1234 AB").andExpect(status().isCreated)

        // Rejected or removed, the number is free again.
        call(committee, HttpMethod.POST, "/api/vehicles/$id/reject", """{"reason":"Not this society's car"}""").andExpect(status().isOk)
        val again = register(residentB, flatB, "MH12AB1234").andExpect(status().isCreated).id()
        call(residentB, HttpMethod.DELETE, "/api/vehicles/$again")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("REMOVED"))
        register(residentA, flatA, "MH12AB1234").andExpect(status().isCreated)
        call(residentB, HttpMethod.DELETE, "/api/vehicles/$again").andExpect(status().isConflict)
    }

    @Test
    fun `a flat registers at most the configured number of vehicles`() {
        setting(SocietySettingKeys.MAX_VEHICLES_PER_FLAT, 2)
        register(residentA, flatA, "MH12AB0001").andExpect(status().isCreated)
        val second = register(residentA, flatA, "MH12AB0002").andExpect(status().isCreated).id()
        register(residentA, flatA, "MH12AB0003").andExpect(status().isConflict)
        call(residentA, HttpMethod.DELETE, "/api/vehicles/$second").andExpect(status().isOk)
        register(residentA, flatA, "MH12AB0003").andExpect(status().isCreated)
    }

    // ---- Approval and stickers ----

    @Test
    fun `approved vehicles get the society's next sticker number`() {
        val a = register(residentA, flatA, "MH12AB0001").id()
        val b = register(residentB, flatB, "MH12AB0002").id()
        call(residentA, HttpMethod.POST, "/api/vehicles/$a/approve").andExpect(status().isForbidden)
        call(committee, HttpMethod.POST, "/api/vehicles/$b/approve")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("APPROVED"))
            .andExpect(jsonPath("$.stickerNumber").value("P-0001"))
        call(committee, HttpMethod.POST, "/api/vehicles/$a/approve").andExpect(jsonPath("$.stickerNumber").value("P-0002"))
        call(committee, HttpMethod.POST, "/api/vehicles/$a/approve").andExpect(status().isConflict)
        call(committee, HttpMethod.POST, "/api/vehicles/$a/reject", """{"reason":"late"}""").andExpect(status().isConflict)

        // Another society counts from 1.
        val other = societyService.createSociety("Other Vehicle Society").id!!
        val otherFlat = flatService.addFlat(wingService.addWing(other, "B").id!!, "201").id!!
        val otherResident = user("RESIDENT", otherFlat, other)
        val otherCommittee = user("COMMITTEE", society = other)
        val c = register(otherResident, otherFlat, "KA01AB0001").id()
        call(otherCommittee, HttpMethod.POST, "/api/vehicles/$c/approve").andExpect(jsonPath("$.stickerNumber").value("P-0001"))
        call(otherCommittee, HttpMethod.POST, "/api/vehicles/$a/approve").andExpect(status().isForbidden)
    }

    @Test
    fun `without the approval setting, or added by the committee, a vehicle is approved at once`() {
        register(committee, flatA, "MH12AB0001").andExpect(jsonPath("$.status").value("APPROVED"))
        setting(SocietySettingKeys.VEHICLE_APPROVAL_REQUIRED, false)
        register(residentA, flatA, "MH12AB0002")
            .andExpect(jsonPath("$.status").value("APPROVED"))
            .andExpect(jsonPath("$.stickerNumber").value("P-0002"))
    }

    @Test
    fun `a rejection needs a reason, and a rejected vehicle changed by its flat goes back for approval`() {
        val id = register(residentA, flatA, "MH12AB0001").id()
        call(committee, HttpMethod.POST, "/api/vehicles/$id/reject", """{"reason":" "}""").andExpect(status().isBadRequest)
        call(committee, HttpMethod.POST, "/api/vehicles/$id/reject", """{"reason":"The RC shows another owner"}""")
            .andExpect(jsonPath("$.status").value("REJECTED"))
        call(residentA, HttpMethod.GET, "/api/vehicles/$id").andExpect(jsonPath("$.rejectionReason").value("The RC shows another owner"))
        call(residentA, HttpMethod.PUT, "/api/vehicles/$id", """{"registrationNumber":"MH12AB0009"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.registrationNumber").value("MH12AB0009"))
    }

    @Test
    fun `after approval the flat changes details and its slot but not the number`() {
        val id = register(residentA, flatA, "MH12AB0001").id()
        call(committee, HttpMethod.POST, "/api/vehicles/$id/approve").andExpect(status().isOk)
        call(residentA, HttpMethod.PUT, "/api/vehicles/$id", """{"colour":"Red"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.colour").value("Red"))
            .andExpect(jsonPath("$.make").value("Maruti"))
        call(residentA, HttpMethod.PUT, "/api/vehicles/$id", """{"registrationNumber":"MH12AB0002"}""").andExpect(status().isConflict)
        call(residentB, HttpMethod.PUT, "/api/vehicles/$id", """{"colour":"Blue"}""").andExpect(status().isForbidden)
        call(committee, HttpMethod.PUT, "/api/vehicles/$id", """{"registrationNumber":"MH12AB0002"}""")
            .andExpect(jsonPath("$.registrationNumber").value("MH12AB0002"))
            .andExpect(jsonPath("$.stickerNumber").value("P-0001"))
    }

    // ---- Slots ----

    @Test
    fun `a vehicle uses only a slot allotted to its flat, and a released slot lets it go`() {
        val slotA = approvedSlotFor(flatA, "C-1")
        val slotB = approvedSlotFor(flatB, "C-2")
        register(residentA, flatA, "MH12AB0001", slotId = slotB).andExpect(status().isBadRequest)
        val id = register(residentA, flatA, "MH12AB0001", slotId = slotA)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.slotNumber").value("C-1"))
            .id()
        call(residentA, HttpMethod.GET, "/api/flats/$flatA/parking")
            .andExpect(jsonPath("$.vehicles[0].registrationNumber").value("MH12AB0001"))
            .andExpect(jsonPath("$.vehicles[0].slotNumber").value("C-1"))
        call(residentA, HttpMethod.PUT, "/api/vehicles/$id", """{"clearSlot":true}""").andExpect(jsonPath("$.slotId").doesNotExist())
        call(residentA, HttpMethod.PUT, "/api/vehicles/$id", """{"slotId":$slotA}""").andExpect(jsonPath("$.slotId").value(slotA))
        call(committee, HttpMethod.POST, "/api/parking/slots/$slotA/release").andExpect(status().isOk)
        call(residentA, HttpMethod.GET, "/api/vehicles/$id").andExpect(jsonPath("$.slotId").doesNotExist())
    }

    // ---- The gate ----

    @Test
    fun `the guard searches by part of the number and sees flat, slot, sticker and status only`() {
        val slotA = approvedSlotFor(flatA, "C-1")
        val id = register(residentA, flatA, "MH12AB1234", rc = true, slotId = slotA).id()
        call(committee, HttpMethod.POST, "/api/vehicles/$id/approve").andExpect(status().isOk)

        call(guard, HttpMethod.GET, "/api/societies/$societyId/vehicles/search?number=ab 12")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].view").value("GATE"))
            .andExpect(jsonPath("$[0].flat").value("A-101"))
            .andExpect(jsonPath("$[0].slotNumber").value("C-1"))
            .andExpect(jsonPath("$[0].stickerNumber").value("P-0001"))
            .andExpect(jsonPath("$[0].status").value("APPROVED"))
            .andExpect(jsonPath("$[0].rcUrl").doesNotExist())
            .andExpect(jsonPath("$[0].createdBy").doesNotExist())
        call(guard, HttpMethod.GET, "/api/societies/$societyId/vehicles/search?number=KA01").andExpect(jsonPath("$.length()").value(0))
        call(guard, HttpMethod.GET, "/api/societies/$societyId/vehicles/search?number=12").andExpect(status().isBadRequest)
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/vehicles/search?number=MH12").andExpect(status().isForbidden)
        call(guard, HttpMethod.GET, "/api/vehicles/$id/rc").andExpect(status().isForbidden)
        call(residentA, HttpMethod.GET, "/api/vehicles/$id/rc").andExpect(status().isOk)
        call(committee, HttpMethod.GET, "/api/vehicles/$id/rc").andExpect(status().isOk)
        call(residentB, HttpMethod.GET, "/api/vehicles/$id").andExpect(status().isForbidden)
    }

    // ---- Register and export ----

    @Test
    fun `the committee sees every vehicle by status and exports them`() {
        register(residentA, flatA, "MH12AB0001")
        val b = register(residentB, flatB, "MH12AB0002").id()
        call(committee, HttpMethod.POST, "/api/vehicles/$b/approve").andExpect(status().isOk)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/vehicles?status=PENDING")
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].view").value("FULL"))
            .andExpect(jsonPath("$[0].createdBy.name").value("RESIDENT user"))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/vehicles?q=0002").andExpect(jsonPath("$.length()").value(1))
        call(residentA, HttpMethod.GET, "/api/societies/$societyId/vehicles").andExpect(status().isForbidden)

        val csv = call(committee, HttpMethod.GET, "/api/societies/$societyId/parking/export?what=vehicles")
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith("text/csv"))
            .andReturn().response.contentAsString.trim().lines()
        assertEquals("number,type,make,model,colour,flat,slot,sticker,status", csv[0])
        assertEquals("MH12AB0002,CAR,Maruti,Swift,White,A-102,,P-0001,APPROVED", csv.single { it.startsWith("MH12AB0002") })
    }

    // ---- Pushes ----

    @Test
    fun `a waiting vehicle reaches the committee, the decision the flat`() {
        listOf(residentA, committee, secretary, guard).forEach {
            userService.updateProfile(it.id!!, UpdateProfileCommand(fcmToken = "token-${it.id}"))
        }
        pushNotifier.sent.clear()
        notificationListener.onVehiclePending(VehiclePending(1, societyId, "MH12AB1234", "A-101"))
        val pending = pushNotifier.sent.single()
        assertEquals(setOf("token-${committee.id}", "token-${secretary.id}"), pending.tokens.toSet())
        assertEquals("VEHICLE_PENDING", pending.data["type"])

        notificationListener.onVehicleReviewed(VehicleReviewed(1, flatA, "MH12AB1234", "P-0007", null))
        val approved = pushNotifier.sent.last()
        assertEquals(listOf("token-${residentA.id}"), approved.tokens.toList())
        assertEquals("MH12AB1234: your sticker number is P-0007", approved.body)
    }
}
