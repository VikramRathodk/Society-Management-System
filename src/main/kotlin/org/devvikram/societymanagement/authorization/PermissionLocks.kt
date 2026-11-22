package org.devvikram.societymanagement.authorization

// Codes a society can never add or remove for a role or a person: platform and system work, the
// society's subscription, and the permission-editing codes themselves (so delegation can't be passed
// down a chain). Ignored if one ever reaches the adjustment tables.
object PermissionLocks {
    private val lockedPrefixes = listOf(
        "SYSTEM.",
        "PLATFORM.",
        "COMPLEX.",
        "SOCIETY.SUBSCRIPTION.",
        "SOCIETY.PERMISSION.",
        "SOCIETY.APPLICATION.",
    )
    private val lockedCodes = setOf(
        Permissions.SOCIETY_SETTINGS_CREATE,
        Permissions.SOCIETY_SETTINGS_DELETE,
    )

    fun isLocked(code: String): Boolean = code in lockedCodes || lockedPrefixes.any { code.startsWith(it) }
}
