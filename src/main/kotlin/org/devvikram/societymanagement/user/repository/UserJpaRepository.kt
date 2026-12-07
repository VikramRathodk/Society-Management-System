package org.devvikram.societymanagement.user.repository

import org.devvikram.societymanagement.user.model.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface UserJpaRepository : JpaRepository<User, Long> {
    fun findByPhone(phone: String): User?

    // Another account that has already confirmed this address (case-insensitive).
    @Query(
        "select count(u) > 0 from User u where lower(u.email) = lower(:email) and u.emailVerifiedAt is not null " +
            "and u.id <> :userId"
    )
    fun confirmedBySomeoneElse(@Param("email") email: String, @Param("userId") userId: Long): Boolean

    // The account that has confirmed this address (at most one, by the unique index).
    @Query("select u from User u where lower(u.email) = lower(:email) and u.emailVerifiedAt is not null")
    fun findByConfirmedEmail(@Param("email") email: String): User?

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.fcmToken = null where u.fcmToken in :tokens")
    fun clearFcmTokens(@Param("tokens") tokens: Collection<String>): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.fcmToken = null where u.fcmToken in :tokens and u.id <> :exceptId")
    fun clearFcmTokensExcept(@Param("tokens") tokens: Collection<String>, @Param("exceptId") exceptId: Long): Int

    // Straight to SQL so the database's cascade (user_role) and foreign keys (history) decide,
    // not whatever the persistence context happens to hold.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from User u where u.id = :id")
    fun deleteDirectly(@Param("id") id: Long): Int
}
