package org.devvikram.societymanagement.catalog

import com.jayway.jsonpath.JsonPath
import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.catalog.service.ModuleCatalog
import org.devvikram.societymanagement.maintenance.RecordingPushConfig
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.subscription.repository.PlanRepository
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
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.transaction.AfterTransaction
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertNull

// The module catalog (V52): the list, which permissions belong to a paid module, plans choosing paid
// modules from it, and the platform's Modules page (editing, adding, which plans include a module). Same
// annotations as the other integration tests, so they share one context.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingPushConfig::class)
class ModuleCatalogIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var catalog: ModuleCatalog
    @Autowired lateinit var planRepository: PlanRepository
    @Autowired lateinit var jdbc: JdbcClient

    private lateinit var superAdmin: User

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    @BeforeEach
    fun setUp() {
        superAdmin = userService.createUser(
            CreateUserCommand("Platform", randomPhone(), rawPassword = "secret123", role = AssignRoleCommand("SUPER_ADMIN"))
        )
    }

    // Each test's changes are rolled back; the in-memory copy of the catalog must not keep them.
    @AfterTransaction
    fun forgetChanges() = catalog.refresh()

    private fun send(method: String, path: String, body: String? = null, by: User? = superAdmin): ResultActions {
        val builder = when (method) {
            "GET" -> get(path)
            "PUT" -> put(path)
            else -> post(path)
        }
        by?.let { builder.header("Authorization", "Bearer ${jwtService.generateToken(it)}") }
        if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(builder)
    }

    private fun plan(code: String, modules: String) = """
        {"code":"$code","name":"Test $code","priceMonthly":100,"priceYearly":1000,"modules":$modules}
    """.trimIndent()

    private fun module(name: String, paid: Boolean, prefix: String?, category: String = "MONEY"): String {
        val prefixJson = if (prefix == null) "null" else "\"$prefix\""
        return """
            {"name":"$name","category":"$category","status":"BUILT","paid":$paid,
             "permissionPrefix":$prefixJson,"description":"Test","sortOrder":5}
        """.trimIndent()
    }

    private fun idOf(result: ResultActions) =
        JsonPath.read<Number>(result.andReturn().response.contentAsString, "$.id").toLong()

    // ---- The list ----

    @Test
    fun `every module is listed with its category, and only signed-in users may read the list`() {
        send("GET", "/api/modules")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@.code == 'MAINTENANCE')].categoryLabel").value("Money"))
            .andExpect(jsonPath("$[?(@.code == 'MAINTENANCE')].paid").value(true))
            .andExpect(jsonPath("$[?(@.code == 'MAINTENANCE')].permissionPrefix").value("MAINTENANCE"))
            .andExpect(jsonPath("$[?(@.code == 'VISITOR')].paid").value(false))
            .andExpect(jsonPath("$[?(@.code == 'FACILITY')].status").value("NOT_STARTED"))
            .andExpect(jsonPath("$.length()").value(37))
        send("GET", "/api/modules", by = null).andExpect(status().isUnauthorized)
    }

    @Test
    fun `the landing page reads the list without signing in, without the platform's details`() {
        send("GET", "/api/public/modules", by = null)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@.code == 'PARKING')].name").value("Parking"))
            .andExpect(jsonPath("$[0].permissionPrefix").doesNotExist())
    }

    @Test
    fun `a permission maps to its paid module, and core permissions to none`() {
        assertEquals("MAINTENANCE", catalog.paidModuleOf("MAINTENANCE.BILL.VIEW")?.code)
        assertEquals("POLICIES", catalog.paidModuleOf("POLICY.RULE.CREATE")?.code)
        assertEquals("ONLINE_PAYMENTS", catalog.paidModuleOf("PAYMENT.ONLINE.VIEW")?.code)
        assertNull(catalog.paidModuleOf("VISITOR.ENTRY.VIEW"))
        assertEquals(
            setOf("MAINTENANCE", "FINANCE", "POLICIES", "GOVERNANCE", "PARKING", "ONLINE_PAYMENTS"),
            catalog.paidCodes(),
        )
    }

    // ---- Plans ----

    @Test
    fun `a plan picks paid modules from the catalog, or ALL`() {
        val code = "T${(1000..9999).random()}"
        send("POST", "/api/platform/plans", plan(code, """["MAINTENANCE","parking"]"""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.modules.length()").value(2))
            .andExpect(jsonPath("$.modules[?(@ == 'PARKING')]").exists())

        send("POST", "/api/platform/plans", plan("A$code", """["ALL"]"""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.modules[0]").value("ALL"))

        // A core module (always included) or an unknown one is a mistake.
        send("POST", "/api/platform/plans", plan("C$code", """["VISITOR"]""")).andExpect(status().isBadRequest)
        send("POST", "/api/platform/plans", plan("U$code", """["TELEPORT"]""")).andExpect(status().isBadRequest)
    }

    @Test
    fun `the plans keep the modules they had before the catalog`() {
        // Plans that existed at V52 still carry the old comma-separated column: the new rows must say the same.
        val old = jdbc.sql("SELECT id, modules FROM plan").query { rs, _ -> rs.getLong("id") to rs.getString("modules") }.list()
        old.filter { it.second.isNotBlank() }.forEach { (id, modules) ->
            val listed = modules.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            assertEquals(listed, planRepository.findById(id)!!.moduleList, "plan $id")
        }
    }

    // ---- The Modules page ----

    @Test
    fun `the platform edits a module, and nobody else may`() {
        send("PUT", "/api/platform/modules/PARKING", module("Parking & stickers", true, "PARKING", "FACILITIES_OPERATIONS"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.name").value("Parking & stickers"))
            .andExpect(jsonPath("$.categoryLabel").value("Facilities & operations"))
        assertEquals("Parking & stickers", catalog.byCode("PARKING")?.name)

        val society = societyService.createSociety("Catalog Society ${(1000..9999).random()}").id!!
        val committee = userService.createUser(
            CreateUserCommand("Member", randomPhone(), rawPassword = "secret123", role = AssignRoleCommand("COMMITTEE", society))
        )
        send("PUT", "/api/platform/modules/PARKING", module("Mine", true, "PARKING"), by = committee)
            .andExpect(status().isForbidden)
        // Members see the list, without the platform's details.
        send("GET", "/api/modules", by = committee)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].permissionPrefix").doesNotExist())
    }

    @Test
    fun `a paid module needs a permission prefix of its own`() {
        send("PUT", "/api/platform/modules/FACILITY", module("Amenities", true, null)).andExpect(status().isBadRequest)
        send("PUT", "/api/platform/modules/FACILITY", module("Amenities", true, "PARKING")).andExpect(status().isConflict)
        send("PUT", "/api/platform/modules/FACILITY", module("Amenities", true, "FACILITY")).andExpect(status().isOk)
        assertEquals("FACILITY", catalog.paidModuleOf("FACILITY.BOOKING.CREATE")?.code)
    }

    @Test
    fun `the platform adds a module with a code and number of its own`() {
        val body = """{"number":90,"code":"amenity_test","module":${module("Amenity test", false, null)}}"""
        send("POST", "/api/platform/modules", body)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.code").value("AMENITY_TEST"))
        send("POST", "/api/platform/modules", body).andExpect(status().isConflict)
    }

    @Test
    fun `the Modules page chooses which plans include a paid module`() {
        val id = idOf(send("POST", "/api/platform/plans", plan("M${(1000..9999).random()}", "[]")))

        send("PUT", "/api/platform/modules/PARKING/plans", """{"planIds":[$id]}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@.id == $id)].modules[*]").value("PARKING"))
        send("PUT", "/api/platform/modules/PARKING/plans", """{"planIds":[]}""")
            .andExpect(jsonPath("$[?(@.id == $id)].modules[*]").isEmpty)
        // Core modules are in every plan already.
        send("PUT", "/api/platform/modules/VISITOR/plans", """{"planIds":[$id]}""").andExpect(status().isBadRequest)
    }

    @Test
    fun `a module made core leaves the plans that listed it, and is no longer limited`() {
        val id = idOf(send("POST", "/api/platform/plans", plan("G${(1000..9999).random()}", """["GOVERNANCE"]""")))

        send("PUT", "/api/platform/modules/GOVERNANCE", module("Meetings", false, "GOVERNANCE", "COMMUNITY"))
            .andExpect(status().isOk)
        assertEquals(emptySet(), planRepository.findById(id)!!.moduleList)
        assertNull(catalog.paidModuleOf("GOVERNANCE.MEETING.CREATE"))
    }
}
