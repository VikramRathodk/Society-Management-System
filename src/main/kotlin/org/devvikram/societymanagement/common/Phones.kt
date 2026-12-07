package org.devvikram.societymanagement.common

// The one rule for the phone number an account signs in with. An Indian mobile is kept as its 10 digits
// (it must start with 6–9), however it was typed: "98765 43210", "+91 98765-43210", "919876543210" and
// "09876543210" are all 9876543210. A number from elsewhere keeps its + and 10–14 digits.
object Phones {
    const val MESSAGE = "Enter a 10-digit mobile number, or one from another country starting with + and its code"

    private val indianMobile = Regex("^[6-9][0-9]{9}$")

    // Null when the text isn't a mobile number we accept.
    fun normalize(text: String?): String? {
        val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.any { it.isLetter() }) return null // e.g. 9.87654321E+09 from a spreadsheet
        val plus = raw.startsWith("+")
        val digits = raw.filter(Char::isDigit)
        val indian = when {
            plus && digits.length == 12 && digits.startsWith("91") -> digits.substring(2)
            plus -> return if (digits.length in 10..14) "+$digits" else null
            digits.length == 10 -> digits
            digits.length == 12 && digits.startsWith("91") -> digits.substring(2)
            digits.length == 11 && digits.startsWith("0") -> digits.substring(1)
            else -> return null
        }
        return indian.takeIf(indianMobile::matches)
    }

    // For a new account, invitation or registration: the normalized number, or a 400 saying what is wrong.
    fun require(text: String?): String = normalize(text) ?: throw IllegalArgumentException(MESSAGE)

    // For finding an existing account (sign-in, checking a registration): the normalized number, or the
    // text as typed for numbers stored before this rule.
    fun forLookup(text: String): String = normalize(text) ?: text.trim()
}
