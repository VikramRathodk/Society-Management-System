package org.devvikram.societymanagement.onboarding.service

import org.devvikram.societymanagement.common.Phones

import org.devvikram.societymanagement.user.model.ResidentType

// Which columns (1-based) hold what. Wing, type and email are optional: without a wing column the flat cell
// may say "A-101", a missing type means owner, and with an email the invitation link is emailed too.
data class SheetColumns(
    val flat: Int, val name: Int, val phone: Int, val wing: Int? = null, val type: Int? = null, val email: Int? = null,
) {
    fun validate() {
        val all = listOfNotNull(flat, name, phone, wing, type, email)
        require(all.all { it in 1..50 }) { "Columns are numbered 1 to 50" }
        require(all.size == all.toSet().size) { "Each column can be used for one thing only" }
    }
}

// A line of the sheet as written (cells trimmed, blanks as null). `row` is the file's line number.
data class SheetRow(
    val row: Int, val wing: String?, val flat: String?, val name: String?, val phone: String?, val type: String?,
    val email: String? = null,
)

// Pure rules for reading a residents sheet, unit-tested on their own. The first line is the header.
object ResidentSheet {
    const val MAX_ROWS = 2000

    private val FLAT = listOf("flatno", "flatnumber", "flat", "unit", "apartment", "door", "houseno", "roomno")
    private val WING = listOf("wing", "building", "tower", "block", "bldg")
    private val NAME = listOf("name", "resident", "member", "occupant")
    private val PHONE = listOf("mobile", "phone", "contact", "whatsapp", "cell")
    private val EMAIL = listOf("email", "mail")
    private val TYPE = listOf("type", "ownertenant", "ownership", "occupancy", "relation", "category", "status")

    // Matches the header's names; null when flat, name and phone can't all be found.
    fun guess(header: List<String>): SheetColumns? {
        val keys = header.map { it.lowercase().filter(Char::isLetter) }
        val taken = mutableSetOf<Int>()
        fun find(words: List<String>): Int? {
            for (word in words) {
                val index = keys.indices.firstOrNull { it !in taken && keys[it].contains(word) } ?: continue
                taken += index
                return index + 1
            }
            return null
        }
        // Most specific first: "Wing name" is the wing and "Owner/Tenant" the type, not the name; "Contact
        // email" is the email, not the phone.
        val email = find(EMAIL)
        val phone = find(PHONE)
        val wing = find(WING)
        val type = find(TYPE)
        val flat = find(FLAT)
        val name = find(NAME)
        return if (flat != null && name != null && phone != null) SheetColumns(flat, name, phone, wing, type, email) else null
    }

    fun rows(records: List<List<String>>, columns: SheetColumns): List<SheetRow> {
        fun cell(cells: List<String>, column: Int?) = column?.let { cells.getOrNull(it - 1)?.trim()?.ifEmpty { null } }
        val rows = records.withIndex().drop(1)
            .filter { (_, cells) -> cells.any { it.isNotBlank() } }
            .map { (index, cells) ->
                SheetRow(
                    row = index + 1,
                    wing = cell(cells, columns.wing),
                    flat = cell(cells, columns.flat),
                    name = cell(cells, columns.name),
                    phone = cell(cells, columns.phone),
                    type = cell(cells, columns.type),
                    email = cell(cells, columns.email),
                )
            }
        require(rows.isNotEmpty()) { "The sheet has no residents below its header" }
        require(rows.size <= MAX_ROWS) { "At most $MAX_ROWS residents in one sheet" }
        return rows
    }

    // The account form (Phones), so "+91 98765-43210" in the sheet matches the account 9876543210.
    fun phone(text: String?): String? = Phones.normalize(text)

    // Blank means owner; null when the text isn't one we know.
    fun residentType(text: String?): ResidentType? {
        val key = text?.lowercase()?.filter(Char::isLetter) ?: return ResidentType.OWNER
        return when (key) {
            "", "owner", "o", "self", "landlord", "own" -> ResidentType.OWNER
            "tenant", "t", "rent", "rented", "renter", "lessee" -> ResidentType.TENANT
            "family", "f", "familymember", "member", "spouse", "son", "daughter", "father", "mother", "wife", "husband" -> ResidentType.FAMILY
            else -> null
        }
    }

    // "A-101", "A/101", "A 101", "A101" → wing A, flat 101. A flat on its own has no wing.
    fun splitFlat(text: String): Pair<String?, String> {
        Regex("""^\s*(.+?)\s*[-/ ]\s*(\S+)\s*$""").find(text)?.let { return it.groupValues[1] to it.groupValues[2] }
        // Up to three letters run into the number: "A101", "BW12".
        Regex("""^\s*([A-Za-z]{1,3})(\d{1,6})\s*$""").find(text)?.let { return it.groupValues[1] to it.groupValues[2] }
        return null to text.trim()
    }
}
