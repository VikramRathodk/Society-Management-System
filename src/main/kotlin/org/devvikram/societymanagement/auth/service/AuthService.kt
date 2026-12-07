package org.devvikram.societymanagement.auth.service

import org.devvikram.societymanagement.common.Phones

import org.devvikram.societymanagement.auth.security.JwtService
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.user.model.User
import org.devvikram.societymanagement.user.model.UserRole
import org.devvikram.societymanagement.user.repository.UserRepository
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.stereotype.Service

data class LoginResult(
    val token: String,
    val user: User,
    val roles: List<UserRole>,
    val access: Access,
)

@Service
class AuthService(
    private val authenticationManager: AuthenticationManager,
    private val userRepository: UserRepository,
    private val userRoleRepository: UserRoleRepository,
    private val jwtService: JwtService,
    private val accessService: AccessService,
) {
    fun login(typed: String, password: String): LoginResult {
        // "+91 98765 43210" finds the account 9876543210; a number stored before that rule is found as typed.
        val phone = Phones.forLookup(typed).takeIf { userRepository.findByPhone(it) != null } ?: typed.trim()
        // Throws BadCredentialsException on mismatch/unknown user, DisabledException if deactivated.
        authenticationManager.authenticate(UsernamePasswordAuthenticationToken(phone, password))
        val user = userRepository.findByPhone(phone)
            ?: throw NoSuchElementException("User $phone not found")
        val roles = userRoleRepository.findByUserId(user.id!!)
        return LoginResult(
            token = jwtService.generateToken(user),
            user = user,
            roles = roles,
            access = accessService.accessFor(user.id!!, roles.map { it.toGrant() }),
        )
    }
}
