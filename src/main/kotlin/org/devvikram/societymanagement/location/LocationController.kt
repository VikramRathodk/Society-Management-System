package org.devvikram.societymanagement.location

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class StateResponse(val code: String, val name: String, val unionTerritory: Boolean)

// Reference data for address forms (V50): India's states and union territories, and their main cities.
// Public (GET /api/public/**), so the society registration form can use it before anyone signs in. Read
// straight from the two reference tables: there is nothing to edit, so no entities.
@RestController
class LocationController(private val jdbc: JdbcClient) {

    // States first, then union territories, each alphabetically.
    @GetMapping("/api/public/locations/states")
    fun states(): List<StateResponse> =
        jdbc.sql("SELECT code, name, union_territory FROM india_state ORDER BY union_territory, name")
            .query { rs, _ -> StateResponse(rs.getString("code"), rs.getString("name"), rs.getBoolean("union_territory")) }
            .list()

    // The main cities of one state, by its code (e.g. MH); empty for an unknown code.
    @GetMapping("/api/public/locations/cities")
    fun cities(@RequestParam state: String): List<String> =
        jdbc.sql(
            """
            SELECT c.name FROM india_city c JOIN india_state s ON s.id = c.state_id
            WHERE s.code = :state ORDER BY c.name
            """.trimIndent()
        )
            .param("state", state.trim().uppercase())
            .query { rs, _ -> rs.getString("name") }
            .list()
}
