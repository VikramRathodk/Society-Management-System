package org.devvikram.societymanagement.user.repository

import org.devvikram.societymanagement.user.model.EmailConfirmation
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface EmailConfirmationRepository : JpaRepository<EmailConfirmation, Long> {
    @EntityGraph(attributePaths = ["user"])
    fun findByTokenHash(tokenHash: String): EmailConfirmation?

    fun countByUserIdAndCreatedAtAfter(userId: Long, after: Instant): Long

    // The newest link not yet used or expired: the address waiting to be confirmed.
    @Query(
        "select c from EmailConfirmation c where c.user.id = :userId and c.usedAt is null and c.expiresAt > :now " +
            "order by c.createdAt desc limit 1"
    )
    fun findOpen(@Param("userId") userId: Long, @Param("now") now: Instant): EmailConfirmation?

    // Links not yet used (open or expired), to close when a new one replaces them.
    fun findByUserIdAndUsedAtIsNull(userId: Long): List<EmailConfirmation>
}
