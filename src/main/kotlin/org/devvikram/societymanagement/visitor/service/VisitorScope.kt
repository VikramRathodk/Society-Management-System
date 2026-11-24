package org.devvikram.societymanagement.visitor.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.visitor.model.VisitorStatus
import org.devvikram.societymanagement.visitor.repository.VisitorSearch
import org.springframework.security.access.AccessDeniedException
import java.time.Instant

// The part of a society's gate log the caller may see, shared by the visitor list and the dashboard
// counts so the two can't disagree:
//  - flat-tied roles (residents): their own flat(s);
//  - society-wide roles without VISITOR.HISTORY.VIEW (guards): entries they logged or still active;
//  - society-wide roles with history (committee and above): everything.
// Requires VISITOR.ENTRY.VIEW in the society; asking for someone else's flat is refused.
fun visitorSearchFor(
    access: Access,
    societyId: Long,
    status: VisitorStatus? = null,
    flatId: Long? = null,
    loggedFrom: Instant? = null,
    loggedTo: Instant? = null,
    page: Int = 0,
    size: Int = 20,
): VisitorSearch {
    access.requireIn(Permissions.VISITOR_ENTRY_VIEW, societyId)
    val societyWide = access.canSocietyWide(Permissions.VISITOR_ENTRY_VIEW, societyId)
    val flatIds = if (societyWide) {
        flatId?.let { setOf(it) }
    } else {
        val own = access.flatsWith(Permissions.VISITOR_ENTRY_VIEW)
        if (flatId != null && flatId !in own) throw AccessDeniedException("You can only see visitors of your own flat")
        flatId?.let { setOf(it) } ?: own
    }
    val guardView = societyWide && !access.canSocietyWide(Permissions.VISITOR_HISTORY_VIEW, societyId)
    return VisitorSearch(
        societyId = societyId,
        flatIds = flatIds,
        status = status,
        loggedByOrActive = if (guardView) access.userId else null,
        loggedFrom = loggedFrom,
        loggedTo = loggedTo,
        page = page.coerceAtLeast(0),
        size = size.coerceIn(1, 100),
    )
}
