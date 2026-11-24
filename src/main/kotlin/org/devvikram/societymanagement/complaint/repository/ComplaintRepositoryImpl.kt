package org.devvikram.societymanagement.complaint.repository

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.complaint.model.Complaint
import org.devvikram.societymanagement.complaint.model.ComplaintStatus
import org.devvikram.societymanagement.user.model.User
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class ComplaintRepositoryImpl(
    private val complaintJpaRepository: ComplaintJpaRepository,
    private val entityManager: EntityManager,
) : ComplaintRepository {
    override fun save(complaint: Complaint): Complaint = complaintJpaRepository.save(complaint)

    override fun findById(id: Long): Complaint? = complaintJpaRepository.findWithDetailsById(id)

    // Built per call so each optional filter is either in the query or absent. Newest first; id breaks
    // ties between complaints raised in the same instant.
    override fun search(search: ComplaintSearch): List<Complaint> {
        if (search.flatIds?.isEmpty() == true) return emptyList()
        val query = entityManager.createQuery(
            "select c from Complaint c join fetch c.society join fetch c.flat f join fetch f.wing join fetch c.raisedBy " +
                "left join fetch c.updatedBy where ${filters(search)} " +
                "order by c.createdAt desc, c.id desc",
            Complaint::class.java,
        )
        bind(search) { name, value -> query.setParameter(name, value) }
        return query.setFirstResult(search.page * search.size).setMaxResults(search.size).resultList
    }

    override fun count(search: ComplaintSearch): Long {
        if (search.flatIds?.isEmpty() == true) return 0
        val query = entityManager.createQuery(
            "select count(c) from Complaint c where ${filters(search)}",
            java.lang.Long::class.java,
        )
        bind(search) { name, value -> query.setParameter(name, value) }
        return query.singleResult.toLong()
    }

    // The where clause shared by search and count; bind sets exactly the parameters it uses.
    private fun filters(search: ComplaintSearch): String = buildList {
        add("c.society.id = :societyId")
        if (search.flatIds != null) add("c.flat.id in :flatIds")
        if (search.status != null) add("c.status = :status")
        if (search.category != null) add("c.category = :category")
        if (search.createdFrom != null) add("c.createdAt >= :createdFrom")
        if (search.createdTo != null) add("c.createdAt < :createdTo")
    }.joinToString(" and ")

    private fun bind(search: ComplaintSearch, set: (String, Any) -> Unit) {
        set("societyId", search.societyId)
        search.flatIds?.let { set("flatIds", it) }
        search.status?.let { set("status", it) }
        search.category?.let { set("category", it) }
        search.createdFrom?.let { set("createdFrom", it) }
        search.createdTo?.let { set("createdTo", it) }
    }

    override fun changeStatus(id: Long, from: Set<ComplaintStatus>, to: ComplaintStatus, by: User, at: Instant): Boolean =
        complaintJpaRepository.changeStatus(id, from, to, by, at) == 1

    override fun delete(complaint: Complaint) {
        complaintJpaRepository.deleteDirectly(complaint.id!!)
    }
}
