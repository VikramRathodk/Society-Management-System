package org.devvikram.societymanagement.authorization

import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.authorization.model.PermissionChange
import org.devvikram.societymanagement.authorization.repository.PermissionChangeLogJpaRepository
import org.devvikram.societymanagement.society.service.FlatService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.WingService
import org.devvikram.societymanagement.subscription.model.BillingCycle
import org.devvikram.societymanagement.subscription.repository.PlanRepository
import org.devvikram.societymanagement.subscription.service.SubscriptionService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.service.AssignRoleCommand
import org.devvikram.societymanagement.user.service.CreateUserCommand
import org.devvikram.societymanagement.user.service.UserService
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Society role and person adjustments (A1). Real local Postgres; @Transactional rolls everything back.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SocietyPermissionIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtService: JwtService
    @Autowired lateinit var userService: UserService
    @Autowired lateinit var societyService: SocietyService
    @Autowired lateinit var wingService: WingService
    @Autowired lateinit var flatService: FlatService
    @Autowired lateinit var accessService: AccessService
    @Autowired lateinit var planRepository: PlanRepository
    @Autowired lateinit var subscriptionService: SubscriptionService
    @Autowired lateinit var changeLog: PermissionChangeLogJpaRepository

    private var societyId = 0L
    private var flatId = 0L
    private var otherFlatId = 0L
    private lateinit var superAdmin: User
    private lateinit var admin: User
    private lateinit var secretary: User
    private lateinit var chairman: User
    private lateinit var committee: User
    private lateinit var guard: User
    private lateinit var resident: User

    private fun randomPhone() = "9${(100000000..999999999).random()}"

    private fun user(roleCode: String, society: Long? = societyId, flat: Long? = null) = userService.createUser(
        CreateUserCommand(
            name = "$roleCode user",
            phone = randomPhone(),
            rawPassword = "secret123",
            role = AssignRoleCommand(roleCode = roleCode, societyId = society, flatId = flat),
        )
    )

    @BeforeEach
    fun setUp() {
        societyId = societyService.createSociety("Permissions Test Society").id!!
        val wing = wingService.addWing(societyId, "A").id!!
        flatId = flatService.addFlat(wing, "101").id!!
        otherFlatId = flatService.addFlat(wing, "102").id!!
        superAdmin = user("SUPER_ADMIN", null)
        admin = user("ADMIN")
        secretary = user("SECRETARY")
        chairman = user("CHAIRMAN")
        committee = user("COMMITTEE")
        guard = user("GUARD")
        resident = user("RESIDENT", flat = flatId)
    }

    private fun call(user: User, method: HttpMethod, path: String, body: String? = null): ResultActions {
        val req = request(method, path).header("Authorization", "Bearer ${jwtService.generateToken(user)}")
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body)
        return mockMvc.perform(req)
    }

    private fun changeRole(by: User, role: String, grant: List<String> = emptyList(), revoke: List<String> = emptyList()) =
        call(by, HttpMethod.PUT, "/api/societies/$societyId/roles/$role/permissions", body(grant, revoke))

    private fun changeMember(by: User, target: User, grant: List<String> = emptyList(), revoke: List<String> = emptyList()) =
        call(by, HttpMethod.PUT, "/api/societies/$societyId/members/${target.id}/permissions", body(grant, revoke))

    private fun body(grant: List<String>, revoke: List<String>) =
        """{"grant":${grant.json()},"revoke":${revoke.json()},"reason":"test"}"""

    private fun List<String>.json() = joinToString(",", "[", "]") { "\"$it\"" }

    private fun accessOf(user: User) = accessService.accessFor(user.id!!, userService.getRoles(user.id!!).map { it.toGrant() })

    private fun postNotice(by: User) =
        call(by, HttpMethod.POST, "/api/societies/$societyId/notices", """{"title":"Water cut"}""")

    // ---- Role layer ----

    @Test
    fun `a role change applies on the next request and does not flow up to inheriting roles`() {
        postNotice(committee).andExpect(status().isCreated)
        changeRole(secretary, "COMMITTEE", revoke = listOf(Permissions.NOTICE_POST_CREATE))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.revoked[0]").value(Permissions.NOTICE_POST_CREATE))
            .andExpect(jsonPath("$.effective", not(hasItem(Permissions.NOTICE_POST_CREATE))))
            .andExpect(jsonPath("$.defaults", hasItem(Permissions.NOTICE_POST_CREATE)))
        postNotice(committee).andExpect(status().isForbidden)
        // CHAIRMAN inherits COMMITTEE but keeps the platform default.
        postNotice(chairman).andExpect(status().isCreated)
        // Another society's committee is untouched.
        val elsewhere = societyService.createSociety("Untouched Society").id!!
        val otherCommittee = user("COMMITTEE", elsewhere)
        assertTrue(accessOf(otherCommittee).can(Permissions.NOTICE_POST_CREATE, elsewhere))
    }

    @Test
    fun `a role can gain a permission and putting the default back clears the adjustment`() {
        assertFalse(accessOf(guard).can(Permissions.NOTICE_POST_CREATE, societyId))
        changeRole(secretary, "GUARD", grant = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isOk)
        assertTrue(accessOf(guard).can(Permissions.NOTICE_POST_CREATE, societyId))
        // A grant already in the default is no adjustment at all.
        changeRole(secretary, "GUARD", grant = listOf(Permissions.VISITOR_ENTRY_CREATE))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.granted").isEmpty)
        assertFalse(accessOf(guard).can(Permissions.NOTICE_POST_CREATE, societyId))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/roles/GUARD/permissions")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.editable").value(false))
    }

    // ---- Person layer ----

    @Test
    fun `the layer closest to the person wins`() {
        changeRole(secretary, "COMMITTEE", revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isOk)
        changeMember(secretary, committee, grant = listOf(Permissions.NOTICE_POST_CREATE))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.added[0]").value(Permissions.NOTICE_POST_CREATE))
            .andExpect(jsonPath("$.fromRole", not(hasItem(Permissions.NOTICE_POST_CREATE))))
            .andExpect(jsonPath("$.effective", hasItem(Permissions.NOTICE_POST_CREATE)))
        postNotice(committee).andExpect(status().isCreated)

        changeRole(secretary, "GUARD", grant = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isOk)
        changeMember(secretary, guard, revoke = listOf(Permissions.NOTICE_POST_CREATE))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.removed[0]").value(Permissions.NOTICE_POST_CREATE))
        postNotice(guard).andExpect(status().isForbidden)
    }

    @Test
    fun `a permission added to a resident works on their own flat only`() {
        val code = Permissions.VISITOR_ENTRY_EXPORT
        assertFalse(accessOf(resident).canOnFlat(code, societyId, flatId))
        changeMember(secretary, resident, grant = listOf(code)).andExpect(status().isOk)
        val access = accessOf(resident)
        assertTrue(access.canOnFlat(code, societyId, flatId))
        assertFalse(access.canOnFlat(code, societyId, otherFlatId))
        assertFalse(access.canSocietyWide(code, societyId))
    }

    @Test
    fun `the change shows in me and in the history`() {
        changeMember(secretary, guard, grant = listOf(Permissions.NOTICE_POST_CREATE), revoke = listOf(Permissions.VISITOR_ENTRY_CREATE))
            .andExpect(status().isOk)
        call(guard, HttpMethod.GET, "/api/users/me")
            .andExpect(jsonPath("$.access.societies[0].permissions", hasItem(Permissions.NOTICE_POST_CREATE)))
            .andExpect(jsonPath("$.access.societies[0].permissions", not(hasItem(Permissions.VISITOR_ENTRY_CREATE))))
        val rows = changeLog.findBySocietyIdOrderByChangedAtDescIdDesc(societyId).filter { it.userId == guard.id }
        assertEquals(
            setOf(PermissionChange.GRANTED to Permissions.NOTICE_POST_CREATE, PermissionChange.REVOKED to Permissions.VISITOR_ENTRY_CREATE),
            rows.map { it.change to it.permissionCode }.toSet(),
        )
        assertTrue(rows.all { it.changedBy == secretary.id && it.reason == "test" })
        // Saving the same again changes nothing and logs nothing.
        changeMember(secretary, guard, grant = listOf(Permissions.NOTICE_POST_CREATE), revoke = listOf(Permissions.VISITOR_ENTRY_CREATE))
            .andExpect(status().isOk)
        assertEquals(2, changeLog.findBySocietyIdOrderByChangedAtDescIdDesc(societyId).count { it.userId == guard.id })
    }

    // ---- Ceiling ----

    @Test
    fun `only lower roles and people, never oneself`() {
        changeRole(secretary, "SECRETARY", revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isForbidden)
        changeRole(secretary, "ADMIN", revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isForbidden)
        changeMember(secretary, admin, revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isForbidden)
        changeMember(secretary, secretary, revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isConflict)
        // The admin outranks the secretary; the platform outranks everyone in the society.
        changeMember(admin, secretary, revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isOk)
        changeRole(superAdmin, "ADMIN", revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isOk)
        // A person holding a role equal to the editor's can't be edited by them.
        userService.assignRole(guard.id!!, AssignRoleCommand(roleCode = "SECRETARY", societyId = societyId))
        changeMember(secretary, guard, revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isForbidden)
        // Platform roles aren't society roles.
        changeRole(superAdmin, "SUPER_ADMIN", revoke = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isBadRequest)
        // Not a member of the society.
        val elsewhere = user("GUARD", societyService.createSociety("Elsewhere").id!!)
        changeMember(secretary, elsewhere, grant = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isNotFound)
    }

    @Test
    fun `chairman and committee may look but not change`() {
        call(committee, HttpMethod.GET, "/api/societies/$societyId/roles/permissions").andExpect(status().isOk)
        call(committee, HttpMethod.GET, "/api/societies/$societyId/members/${guard.id}/permissions")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.editable").value(false))
        call(committee, HttpMethod.GET, "/api/societies/$societyId/permissions/catalog")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[?(@.code == '${Permissions.NOTICE_POST_CREATE}')].canGrant").value(false))
        changeRole(chairman, "GUARD", grant = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isForbidden)
        changeMember(chairman, guard, grant = listOf(Permissions.NOTICE_POST_CREATE)).andExpect(status().isForbidden)
        call(guard, HttpMethod.GET, "/api/societies/$societyId/roles/permissions").andExpect(status().isForbidden)
        call(resident, HttpMethod.GET, "/api/societies/$societyId/members/${guard.id}/permissions").andExpect(status().isForbidden)
    }

    @Test
    fun `an editor can only give what they hold, but may take away what they lack`() {
        changeMember(admin, secretary, revoke = listOf(Permissions.NOTICE_POST_MODERATE)).andExpect(status().isOk)
        changeMember(secretary, guard, grant = listOf(Permissions.NOTICE_POST_MODERATE))
            .andExpect(status().isForbidden)
        changeRole(secretary, "GUARD", grant = listOf(Permissions.NOTICE_POST_MODERATE)).andExpect(status().isForbidden)
        call(secretary, HttpMethod.GET, "/api/societies/$societyId/permissions/catalog")
            .andExpect(jsonPath("$[?(@.code == '${Permissions.NOTICE_POST_MODERATE}')].canGrant").value(false))
            .andExpect(jsonPath("$[?(@.code == '${Permissions.NOTICE_POST_CREATE}')].canGrant").value(true))
        // Removing doesn't need holding it.
        changeRole(secretary, "COMMITTEE", revoke = listOf(Permissions.NOTICE_POST_MODERATE)).andExpect(status().isOk)
    }

    @Test
    fun `locked, unknown and contradictory codes are refused`() {
        changeMember(secretary, guard, grant = listOf(Permissions.SOCIETY_SUBSCRIPTION_VIEW)).andExpect(status().isBadRequest)
        changeMember(secretary, guard, grant = listOf(Permissions.SOCIETY_PERMISSION_VIEW)).andExpect(status().isBadRequest)
        changeRole(superAdmin, "COMMITTEE", grant = listOf(Permissions.SYSTEM_ROLE_VIEW)).andExpect(status().isBadRequest)
        changeMember(secretary, guard, grant = listOf("NOPE.NOT.REAL")).andExpect(status().isBadRequest)
        changeMember(secretary, guard, grant = listOf(Permissions.NOTICE_POST_CREATE), revoke = listOf(Permissions.NOTICE_POST_CREATE))
            .andExpect(status().isBadRequest)
        call(secretary, HttpMethod.GET, "/api/societies/$societyId/permissions/catalog")
            .andExpect(jsonPath("$[?(@.code == '${Permissions.SOCIETY_SUBSCRIPTION_VIEW}')]").isEmpty)
            .andExpect(jsonPath("$[?(@.code == '${Permissions.SOCIETY_PERMISSION_UPDATE}')]").isEmpty)
    }

    @Test
    fun `the plan still decides on top of an added permission`() {
        val accounts = "/api/societies/$societyId/finance/accounts"
        call(guard, HttpMethod.GET, accounts).andExpect(status().isForbidden)
        changeMember(secretary, guard, grant = listOf(Permissions.FINANCE_ACCOUNT_VIEW)).andExpect(status().isOk)
        call(guard, HttpMethod.GET, accounts).andExpect(status().isOk)
        val basic = planRepository.findByCode("BASIC")!!
        subscriptionService.startTrial(societyId, basic.id, BillingCycle.MONTHLY, null)
        call(guard, HttpMethod.GET, accounts).andExpect(status().isPaymentRequired)
    }
}
