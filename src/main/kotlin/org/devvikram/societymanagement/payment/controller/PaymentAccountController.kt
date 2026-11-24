package org.devvikram.societymanagement.payment.controller

import jakarta.validation.Valid
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.payment.dto.PaymentAccountRequest
import org.devvikram.societymanagement.payment.dto.PaymentAccountResponse
import org.devvikram.societymanagement.payment.dto.SuspendRequest
import org.devvikram.societymanagement.payment.service.PaymentAccountService
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

// Enabling online payments. The society: COMMITTEE and above see the status (PAYMENT.ACCOUNT.VIEW), the
// SECRETARY sends the form (PAYMENT.ACCOUNT.MANAGE); POST and PUT are the same form (create, resume, correct).
// Both are part of the ONLINE_PAYMENTS plan module (402 outside it). The platform sees every society's
// account and may suspend or resume one (PLATFORM.BILLING.VIEW / UPDATE).
@RestController
class PaymentAccountController(
    private val service: PaymentAccountService,
    private val settings: SocietySettingsService,
    private val societyService: SocietyService,
    private val accessService: AccessService,
) {
    @GetMapping("/api/societies/{societyId}/payment-account")
    fun get(@PathVariable societyId: Long): PaymentAccountResponse {
        val access = society(Permissions.PAYMENT_ACCOUNT_VIEW, societyId)
        return view(societyId, access)
    }

    @PostMapping("/api/societies/{societyId}/payment-account")
    fun submit(@PathVariable societyId: Long, @Valid @RequestBody request: PaymentAccountRequest): PaymentAccountResponse {
        val access = society(Permissions.PAYMENT_ACCOUNT_MANAGE, societyId)
        societyService.getById(societyId)
        service.submit(societyId, request.toForm(), access.userId)
        return view(societyId, access)
    }

    @PutMapping("/api/societies/{societyId}/payment-account")
    fun resubmit(@PathVariable societyId: Long, @Valid @RequestBody request: PaymentAccountRequest): PaymentAccountResponse =
        submit(societyId, request)

    @GetMapping("/api/platform/payment-accounts")
    fun all(): List<PaymentAccountResponse> {
        platform(Permissions.PLATFORM_BILLING_VIEW)
        val names = societyService.getAll().associate { it.id!! to it.name }
        return service.all().map {
            PaymentAccountResponse.from(it.societyId, it, enabled(it.societyId), platform = true, societyName = names[it.societyId])
        }
    }

    @PostMapping("/api/platform/payment-accounts/{societyId}/suspend")
    fun suspend(@PathVariable societyId: Long, @Valid @RequestBody request: SuspendRequest): PaymentAccountResponse {
        val access = platform(Permissions.PLATFORM_BILLING_UPDATE)
        service.suspend(societyId, request.reason!!, access.userId)
        return view(societyId, access)
    }

    @PostMapping("/api/platform/payment-accounts/{societyId}/resume")
    fun resume(@PathVariable societyId: Long): PaymentAccountResponse {
        val access = platform(Permissions.PLATFORM_BILLING_UPDATE)
        service.resume(societyId)
        return view(societyId, access)
    }

    private fun view(societyId: Long, access: Access) = PaymentAccountResponse.from(
        societyId, service.find(societyId), enabled(societyId), platform = access.canOnPlatform(Permissions.PLATFORM_BILLING_VIEW),
    )

    private fun enabled(societyId: Long) = settings.boolean(societyId, SocietySettingKeys.ONLINE_PAYMENTS_ENABLED)

    private fun society(permission: String, societyId: Long): Access {
        val access = accessService.current()
        if (!access.canSocietyWide(permission, societyId)) throw AccessDeniedException("Missing permission: $permission for this society")
        return access
    }

    private fun platform(permission: String): Access {
        val access = accessService.current()
        access.requireOnPlatform(permission)
        return access
    }
}
