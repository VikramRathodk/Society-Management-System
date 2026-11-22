package org.devvikram.societymanagement.user.service

import org.devvikram.societymanagement.authorization.service.MemberPermissionsChanged
import kotlin.test.Test
import kotlin.test.assertEquals

class PermissionNotificationListenerTest {

    @Test
    fun `summary names what was added and removed, three at most each`() {
        val event = MemberPermissionsChanged(
            societyId = 1,
            userId = 2,
            granted = setOf("NOTICE.POST.CREATE", "VISITOR.ENTRY.EXPORT", "FINANCE.VOUCHER.VIEW", "FINANCE.ACCOUNT.VIEW"),
            revoked = setOf("COMPLAINT.RESOLUTION.APPROVE"),
            changedBy = 3,
        )
        assertEquals(
            "Added: Finance account view, Finance voucher view, Notice post create and 1 more. Removed: Complaint resolution approve.",
            PermissionNotificationListener.summary(event),
        )
    }
}
