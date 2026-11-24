package org.devvikram.societymanagement.visitor.repository

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.visitor.model.VisitorEntry
import org.devvikram.societymanagement.visitor.model.VisitorStatus
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class VisitorEntryRepositoryImpl(
    private val visitorEntryJpaRepository: VisitorEntryJpaRepository,
    private val entityManager: EntityManager,
) : VisitorEntryRepository {
    override fun save(entry: VisitorEntry): VisitorEntry = visitorEntryJpaRepository.save(entry)

    override fun findById(id: Long): VisitorEntry? = visitorEntryJpaRepository.findWithDetailsById(id)

    // Built per call so each optional filter is either in the query or absent — no "(:x is null or ...)"
    // tricks. Newest first; id breaks ties between entries logged in the same instant.
    override fun search(search: VisitorSearch): List<VisitorEntry> {
        if (search.flatIds?.isEmpty() == true) return emptyList()
        val query = entityManager.createQuery(
            "select e from VisitorEntry e join fetch e.society join fetch e.flat f join fetch f.wing join fetch e.loggedBy " +
                "left join fetch e.respondedBy where ${filters(search)} " +
                "order by e.loggedAt desc, e.id desc",
            VisitorEntry::class.java,
        )
        bind(search) { name, value -> query.setParameter(name, value) }
        return query.setFirstResult(search.page * search.size).setMaxResults(search.size).resultList
    }

    override fun count(search: VisitorSearch): Long {
        if (search.flatIds?.isEmpty() == true) return 0
        val query = entityManager.createQuery(
            "select count(e) from VisitorEntry e where ${filters(search)}",
            java.lang.Long::class.java,
        )
        bind(search) { name, value -> query.setParameter(name, value) }
        return query.singleResult.toLong()
    }

    // The where clause shared by search and count; bind sets exactly the parameters it uses.
    private fun filters(search: VisitorSearch): String = buildList {
        add("e.society.id = :societyId")
        if (search.flatIds != null) add("e.flat.id in :flatIds")
        if (search.status != null) add("e.status = :status")
        if (search.loggedByOrActive != null) add("(e.loggedBy.id = :viewerId or e.status in :activeStatuses)")
        if (search.loggedFrom != null) add("e.loggedAt >= :loggedFrom")
        if (search.loggedTo != null) add("e.loggedAt < :loggedTo")
    }.joinToString(" and ")

    private fun bind(search: VisitorSearch, set: (String, Any) -> Unit) {
        set("societyId", search.societyId)
        search.flatIds?.let { set("flatIds", it) }
        search.status?.let { set("status", it) }
        search.loggedByOrActive?.let {
            set("viewerId", it)
            set("activeStatuses", VisitorStatus.ACTIVE)
        }
        search.loggedFrom?.let { set("loggedFrom", it) }
        search.loggedTo?.let { set("loggedTo", it) }
    }

    override fun respond(id: Long, decision: VisitorStatus, responder: User, asOverride: Boolean, at: Instant): Boolean =
        visitorEntryJpaRepository.respond(id, VisitorStatus.PENDING, decision, responder, asOverride, at) == 1

    override fun markEntered(id: Long, at: Instant): Boolean =
        visitorEntryJpaRepository.markEntered(id, VisitorStatus.APPROVED, VisitorStatus.ENTERED, at) == 1

    override fun markExited(id: Long, at: Instant): Boolean =
        visitorEntryJpaRepository.markExited(id, VisitorStatus.ENTERED, VisitorStatus.EXITED, at) == 1

    override fun delete(entry: VisitorEntry) = visitorEntryJpaRepository.delete(entry)
}
