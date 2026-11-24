package org.devvikram.societymanagement.complaint.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.complaint.model.ComplaintCategory
import org.devvikram.societymanagement.complaint.model.ComplaintStatus
import org.devvikram.societymanagement.complaint.repository.ComplaintSearch
import org.springframework.security.access.AccessDeniedException

// The complaints the caller may see in a society, shared by the complaint list and the dashboard counts:
// flat-tied roles (residents) see their own flat(s), society-wide roles see every flat.
// Requires COMPLAINT.TICKET.VIEW in the society; asking for someone else's flat is refused.
fun complaintSearchFor(
    access: Access,
    societyId: Long,
    status: ComplaintStatus? = null,
    category: ComplaintCategory? = null,
    flatId: Long? = null,
    page: Int = 0,
    size: Int = 20,
): ComplaintSearch {
    access.requireIn(Permissions.COMPLAINT_TICKET_VIEW, societyId)
    val flatIds = if (access.canSocietyWide(Permissions.COMPLAINT_TICKET_VIEW, societyId)) {
        flatId?.let { setOf(it) }
    } else {
        val own = access.flatsWith(Permissions.COMPLAINT_TICKET_VIEW)
        if (flatId != null && flatId !in own) throw AccessDeniedException("You can only see complaints of your own flat")
        flatId?.let { setOf(it) } ?: own
    }
    return ComplaintSearch(
        societyId = societyId,
        flatIds = flatIds,
        status = status,
        category = category,
        page = page.coerceAtLeast(0),
        size = size.coerceIn(1, 100),
    )
}
