package org.devvikram.societymanagement.authorization

// Called by the user module when a person no longer holds any role in a society: their own permission
// adjustments there are dropped (and recorded), so coming back later starts from the role defaults.
fun interface PermissionCleanup {
    fun forgetMember(societyId: Long, userId: Long)
}
