package org.devvikram.societymanagement.onboarding.repository

import org.devvikram.societymanagement.onboarding.model.ApplicationStatus
import org.devvikram.societymanagement.onboarding.model.SocietyApplication
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.util.Optional

// The reviewer is fetched with the registration wherever one is shown: responses carry the reviewer's name
// and are built after the transaction ends (open-in-view is off), so a lazy reviewer failed there.
interface SocietyApplicationJpaRepository : JpaRepository<SocietyApplication, Long> {
    fun existsByApplicantPhoneAndStatus(phone: String, status: ApplicationStatus): Boolean
    fun countByCreatedIpAndCreatedAtAfter(ip: String, after: Instant): Long

    @EntityGraph(attributePaths = ["reviewedBy"])
    fun findByStatusOrderByCreatedAtDesc(status: ApplicationStatus): List<SocietyApplication>

    @EntityGraph(attributePaths = ["reviewedBy"])
    fun findAllByOrderByCreatedAtDesc(): List<SocietyApplication>

    @EntityGraph(attributePaths = ["reviewedBy"])
    override fun findById(id: Long): Optional<SocietyApplication>

    fun findByIdAndApplicantPhone(id: Long, phone: String): SocietyApplication?
}
