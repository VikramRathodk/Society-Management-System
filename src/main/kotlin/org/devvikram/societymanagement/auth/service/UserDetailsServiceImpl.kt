package org.devvikram.societymanagement.auth.service

import org.devvikram.societymanagement.authorization.AuthenticatedUser
import org.devvikram.societymanagement.user.model.UserRole
import org.devvikram.societymanagement.user.repository.UserRepository
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.stereotype.Service

// "Username" is the users.phone column — there is no self-signup/separate username field.
@Service
class UserDetailsServiceImpl(
    private val userRepository: UserRepository,
    private val userRoleRepository: UserRoleRepository,
) : UserDetailsService {
    override fun loadUserByUsername(phone: String): UserDetails {
        val user = userRepository.findByPhone(phone)
            ?: throw UsernameNotFoundException("No user with phone $phone")
        return details(user)
    }

    // For a sign-in token: null when the password changed after the token was issued, so it no longer works.
    // Compared in whole seconds, as the token records them.
    fun loadForToken(phone: String, issuedAt: java.time.Instant?): UserDetails? {
        val user = userRepository.findByPhone(phone) ?: throw UsernameNotFoundException("No user with phone $phone")
        val changed = user.passwordChangedAt
        if (changed != null && (issuedAt == null || issuedAt.epochSecond < changed.epochSecond)) return null
        return details(user)
    }

    private fun details(user: org.devvikram.societymanagement.user.model.User): UserDetails {
        return AuthenticatedUser(
            id = user.id!!,
            phone = user.phone,
            passwordHash = user.passwordHash,
            active = user.isActive,
            grants = userRoleRepository.findByUserId(user.id!!).map(UserRole::toGrant),
        )
    }
}
