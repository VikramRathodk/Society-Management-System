package org.devvikram.societymanagement.user.service

import org.devvikram.societymanagement.common.Phones
import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.exception.TooManyRequestsException
import org.devvikram.societymanagement.user.model.PasswordReset
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.repository.PasswordResetRepository
import org.devvikram.societymanagement.user.repository.UserRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

// Mailed after the transaction commits (PasswordResetEmails).
sealed interface PasswordMail {
    val to: String
    val name: String
}
data class PasswordResetMail(override val to: String, override val name: String, val resetUrl: String) : PasswordMail
data class PasswordChangedMail(override val to: String, override val name: String) : PasswordMail

// "Forgot password?": a link to the account's confirmed email, valid 30 minutes and once. Asking always
// gets the same answer, so nobody can learn whether a number or address has an account. Without a confirmed
// email there is nothing to send; the person asks their secretary (who can set a new password).
@Service
class PasswordResetService(
    private val resets: PasswordResetRepository,
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    @Value("\${app.web-base-url}") private val webBaseUrl: String,
) {
    // Requests per network address in the last hour, kept in memory (one backend). Counted whether or not an
    // account matched, so the limit itself gives nothing away.
    private val byAddress = ConcurrentHashMap<String, ArrayDeque<Instant>>()

    // `login` is the phone number or the confirmed email. Answers nothing about the account either way.
    @Transactional
    fun request(login: String, address: String?) {
        val now = clock.instant()
        address?.let { limitAddress(it, now) }
        val user = find(login.trim()) ?: return
        val to = user.email?.takeIf { user.emailVerifiedAt != null && user.isActive } ?: return
        // Too many for this account: quietly send nothing more (the links already sent still work).
        if (resets.countByUserIdAndCreatedAtAfter(user.id!!, now.minus(Duration.ofHours(1))) >= LINKS_PER_HOUR) return
        close(user.id!!, now)
        val token = newToken()
        resets.save(PasswordReset(user, hash(token), now, now.plus(VALID_FOR)))
        events.publishEvent(PasswordResetMail(to, user.name, "$webBaseUrl/reset-password/$token"))
    }

    // Opening the link and choosing a new password. Every session signed in before this stops working.
    @Transactional
    fun reset(token: String, newPassword: String) {
        val link = resets.findByTokenHash(hash(token.trim()))
            ?: throw NoSuchElementException("This reset link is not valid. Check that you copied all of it, or ask for a new one.")
        val now = clock.instant()
        if (link.usedAt != null) throw ConflictException("This link was already used or replaced by a newer one. Ask for a new one.")
        if (!now.isBefore(link.expiresAt)) throw ConflictException("This link has expired (links work for 30 minutes). Ask for a new one.")
        val user = link.user
        if (!user.isActive) throw ConflictException("This account is deactivated. Contact your society's secretary.")
        user.passwordHash = passwordEncoder.encode(newPassword)!!
        user.passwordChangedAt = now
        close(user.id!!, now)
        userRepository.save(user)
        user.email?.takeIf { user.emailVerifiedAt != null }?.let { events.publishEvent(PasswordChangedMail(it, user.name)) }
    }

    private fun find(login: String): User? =
        if ('@' in login) userRepository.findByConfirmedEmail(login)
        else userRepository.findByPhone(Phones.forLookup(login))

    private fun limitAddress(address: String, now: Instant) {
        val since = now.minus(Duration.ofHours(1))
        val times = byAddress.computeIfAbsent(address) { ArrayDeque() }
        synchronized(times) {
            while (times.isNotEmpty() && times.first().isBefore(since)) times.removeFirst()
            if (times.size >= REQUESTS_PER_ADDRESS_PER_HOUR) {
                throw TooManyRequestsException("Too many requests from this network. Try again in an hour.")
            }
            times.addLast(now)
        }
    }

    // Through the entities, so links already loaded in this transaction see it too.
    private fun close(userId: Long, now: Instant) = resets.findByUserIdAndUsedAtIsNull(userId).forEach { it.usedAt = now }

    companion object {
        val VALID_FOR: Duration = Duration.ofMinutes(30)
        const val LINKS_PER_HOUR = 3L
        const val REQUESTS_PER_ADDRESS_PER_HOUR = 10
        private val random = SecureRandom()

        // 32 random bytes, URL-safe (43 characters).
        private fun newToken(): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

        private fun hash(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
