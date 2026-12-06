package org.devvikram.societymanagement.auth.security

import jakarta.servlet.DispatcherType
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.web.servlet.HandlerExceptionResolver

@Configuration
@EnableWebSecurity
class SecurityConfig(
    private val jwtAuthFilter: JwtAuthFilter,
    // Filter-chain failures happen outside the DispatcherServlet, so @RestControllerAdvice never sees them.
    // Routing them through the resolver lets GlobalExceptionHandler render the same ErrorResponse body.
    @Qualifier("handlerExceptionResolver") private val exceptionResolver: HandlerExceptionResolver,
) {

    @Bean
    fun filterChain(http: HttpSecurity): SecurityFilterChain {
        http
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests {
                it.requestMatchers("/api/auth/**").permitAll()
                // Invitation links: whoever holds the link may open, accept or decline it. A token, if
                // sent, is still read, so a logged-in user accepts onto their own account.
                it.requestMatchers("/api/invitations/token/**").permitAll()
                // Email confirmation links, opened signed out as often as not; the token is the proof.
                it.requestMatchers(HttpMethod.POST, "/api/email-confirmations/confirm").permitAll()
                // Registering a society from the public site, and checking on a registration.
                it.requestMatchers("/api/society-applications/public", "/api/society-applications/public/**").permitAll()
                // Public, read-only facts for the landing page (the plans on offer).
                it.requestMatchers(HttpMethod.GET, "/api/public/**").permitAll()
                // Payment gateway webhooks: trusted only through their signature, checked by the handler.
                it.requestMatchers("/api/webhooks/**").permitAll()
                // Uptime checks: only the bare UP/DOWN status is exposed (see management.* properties).
                it.requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                // The container's internal forward to /error (unmapped path, uncaught 500) carries no token;
                // without this it is re-authorized and every such error reaches the client as a 401.
                // The original request was already authorized before it got here.
                it.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                it.anyRequest().authenticated()
            }
            .exceptionHandling {
                // Missing/invalid/expired token → 401 (the default Http403ForbiddenEntryPoint answered 403)
                it.authenticationEntryPoint { request, response, ex ->
                    exceptionResolver.resolveException(request, response, null, ex)
                }
                it.accessDeniedHandler { request, response, ex ->
                    exceptionResolver.resolveException(request, response, null, ex)
                }
            }
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter::class.java)
        return http.build()
    }

    @Bean
    fun authenticationManager(config: AuthenticationConfiguration): AuthenticationManager = config.authenticationManager
}
