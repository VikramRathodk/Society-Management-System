package org.devvikram.societymanagement.user.repository

import org.devvikram.societymanagement.user.model.PasswordReset
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface PasswordResetRepository : JpaRepository<PasswordReset, Long> {
    @EntityGraph(attributePaths = ["user"])
    fun findByTokenHash(tokenHash: String): PasswordReset?

    fun countByUserIdAndCreatedAtAfter(userId: Long, after: Instant): Long

    // Links not yet used, to close when a new one is sent or the password is reset.
    fun findByUserIdAndUsedAtIsNull(userId: Long): List<PasswordReset>
}
