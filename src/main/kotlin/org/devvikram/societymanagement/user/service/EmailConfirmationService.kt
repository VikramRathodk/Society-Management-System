package org.devvikram.societymanagement.user.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.exception.TooManyRequestsException
import org.devvikram.societymanagement.user.model.EmailConfirmation
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.repository.EmailConfirmationRepository
import org.devvikram.societymanagement.user.repository.UserRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64

// Where an account's email stands: the address on the account, whether it is confirmed, and a new address
// waiting for its link to be opened (a change of a confirmed email; the confirmed one stays until then).
data class EmailStatus(val email: String?, val confirmed: Boolean, val pendingEmail: String?)

// Mailed after the transaction commits (EmailConfirmationEmails).
data class EmailConfirmationMail(val to: String, val name: String, val confirmUrl: String, val change: Boolean)

// Proves that a person can read the email on their account. The account works without it (login is the
// phone); a confirmed email is what may later sign in and receive password resets. A link is valid for
// 7 days and once; a new link replaces the open ones. Only the token's SHA-256 is stored.
@Service
class EmailConfirmationService(
    private val confirmations: EmailConfirmationRepository,
    private val userRepository: UserRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    @Value("\${app.web-base-url}") private val webBaseUrl: String,
) {
    // For a new account, or one whose email is not yet confirmed: makes `email` (or the account's own) the
    // account's address and returns the link that confirms it, for the caller to put in its own mail.
    // Null when there is nothing to confirm. Runs in the caller's transaction.
    @Transactional
    fun linkFor(user: User, email: String?): String? {
        if (user.emailVerifiedAt != null) return null
        val address = clean(email) ?: clean(user.email) ?: return null
        user.email = address
        return url(issue(user, address))
    }

    // Opening the link. Signed in or not: the token alone is the proof.
    @Transactional
    fun confirm(token: String): EmailStatus {
        val link = confirmations.findByTokenHash(hash(token.trim()))
            ?: throw NoSuchElementException("This confirmation link is not valid. Check that you copied all of it.")
        val user = link.user
        val now = clock.instant()
        if (link.usedAt != null) {
            // Opened twice (a mail scanner, a second click): fine when that address is the confirmed one.
            if (user.emailVerifiedAt != null && user.email.equals(link.email, ignoreCase = true)) return status(user)
            throw ConflictException("This link was replaced by a newer one. Use the latest email, or send a new link.")
        }
        if (!now.isBefore(link.expiresAt)) throw ConflictException("This link has expired. Send a new one.")
        requireFree(link.email, user.id!!)
        user.email = link.email
        user.emailVerifiedAt = now
        link.usedAt = now
        userRepository.save(user)
        return status(user)
    }

    // Sends the link again: to the address waiting for confirmation, else to the account's unconfirmed one.
    @Transactional
    fun resend(userId: Long): EmailStatus {
        val user = getUser(userId)
        val target = confirmations.findOpen(userId, clock.instant())?.email
            ?: user.email?.takeIf { user.emailVerifiedAt == null }
            ?: throw IllegalArgumentException(
                if (user.email == null) "Add an email address first" else "Your email is already confirmed"
            )
        send(user, target)
        return status(user)
    }

    // A new address. An unconfirmed one is simply replaced. A confirmed one stays on the account until the
    // new one is confirmed; asking for the confirmed address again cancels the change.
    @Transactional
    fun changeEmail(userId: Long, email: String): EmailStatus {
        val user = getUser(userId)
        val address = requireNotNull(clean(email)) { "Enter an email address" }
        if (user.emailVerifiedAt != null && user.email.equals(address, ignoreCase = true)) {
            closeOpen(userId, clock.instant())
            return status(user)
        }
        requireFree(address, userId)
        if (user.emailVerifiedAt == null) user.email = address
        send(user, address)
        return status(user)
    }

    // The account's email removed (a profile edit to blank): nothing left to confirm.
    @Transactional
    fun clearEmail(userId: Long) {
        val user = getUser(userId)
        user.email = null
        user.emailVerifiedAt = null
        closeOpen(userId, clock.instant())
    }

    // The platform vouches for the address (e.g. confirmed on a call) when the person cannot open the link.
    @Transactional
    fun markConfirmed(userId: Long): EmailStatus {
        val user = getUser(userId)
        val email = user.email ?: throw IllegalArgumentException("${user.name} has no email address")
        if (user.emailVerifiedAt == null) {
            requireFree(email, userId)
            val now = clock.instant()
            user.emailVerifiedAt = now
            closeOpen(userId, now)
            userRepository.save(user)
        }
        return status(user)
    }

    @Transactional(readOnly = true)
    fun status(userId: Long): EmailStatus = status(getUser(userId))

    private fun status(user: User): EmailStatus {
        val confirmed = user.emailVerifiedAt != null
        // Only a change of a confirmed address is "pending"; an unconfirmed address is the account's own.
        val pending = if (confirmed) {
            confirmations.findOpen(user.id!!, clock.instant())?.email?.takeUnless { it.equals(user.email, ignoreCase = true) }
        } else null
        return EmailStatus(user.email, confirmed, pending)
    }

    private fun send(user: User, address: String) {
        val now = clock.instant()
        if (confirmations.countByUserIdAndCreatedAtAfter(user.id!!, now.minus(Duration.ofHours(1))) >= LINKS_PER_HOUR) {
            throw TooManyRequestsException("You can send $LINKS_PER_HOUR links an hour. Check your spam folder, or try again later.")
        }
        val link = url(issue(user, address))
        events.publishEvent(EmailConfirmationMail(address, user.name, link, change = user.emailVerifiedAt != null))
    }

    private fun issue(user: User, address: String): String {
        val now = clock.instant()
        closeOpen(user.id!!, now)
        val token = newToken()
        confirmations.save(EmailConfirmation(user, address, hash(token), now, now.plus(VALID_FOR)))
        return token
    }

    // Through the entities, not a bulk update, so links already loaded in this transaction see it too.
    private fun closeOpen(userId: Long, now: Instant) =
        confirmations.findByUserIdAndUsedAtIsNull(userId).forEach { it.usedAt = now }

    private fun requireFree(email: String, userId: Long) {
        if (userRepository.emailConfirmedBySomeoneElse(email, userId)) {
            throw ConflictException("Another account has already confirmed $email. Use a different address.")
        }
    }

    private fun getUser(id: Long): User =
        userRepository.findById(id) ?: throw NoSuchElementException("User $id not found")

    private fun url(token: String) = "$webBaseUrl/confirm-email/$token"

    private fun clean(email: String?): String? = email?.trim()?.ifEmpty { null }

    companion object {
        val VALID_FOR: Duration = Duration.ofDays(7)
        const val LINKS_PER_HOUR = 3L
        private val random = SecureRandom()

        // 32 random bytes, URL-safe (43 characters).
        private fun newToken(): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

        private fun hash(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
