package org.devvikram.societymanagement.payment.controller

import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Digits
import jakarta.validation.constraints.NotBlank
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.payment.service.MaintenanceCheckout
import org.devvikram.societymanagement.payment.service.MaintenanceCheckoutService
import org.devvikram.societymanagement.payment.service.OnlineCapture
import org.devvikram.societymanagement.payment.service.OnlineQuote
import org.devvikram.societymanagement.society.service.FlatService
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal

// Any amount up to the dues (default: all of it); this bill first, optionally.
data class OnlineAmountRequest(
    @field:DecimalMin("0.01") @field:Digits(integer = 10, fraction = 2) val amount: BigDecimal? = null,
    val billId: Long? = null,
)

data class OnlineVerifyRequest(
    @field:NotBlank val orderId: String?,
    @field:NotBlank val paymentId: String?,
    @field:NotBlank val signature: String?,
)

// accepting false: the society doesn't take online payments (not set up, switched off, or nothing owed);
// the web then shows only the offline ways to pay.
data class OnlineOptionsResponse(val accepting: Boolean, val quote: OnlineQuote?)

// Paying a flat's maintenance online: its residents (PAYMENT.ONLINE.CREATE on the flat), COMMITTEE and above
// for any flat. Part of the ONLINE_PAYMENTS plan module (402 outside it); still allowed while the
// subscription is suspended (the money is the society's).
@RestController
class MaintenanceOnlinePaymentController(
    private val checkout: MaintenanceCheckoutService,
    private val flatService: FlatService,
    private val accessService: AccessService,
) {
    @GetMapping("/api/flats/{flatId}/online-payments/options")
    fun options(@PathVariable flatId: Long): OnlineOptionsResponse {
        val societyId = payer(flatId).second
        val quote = checkout.options(societyId, flatId)
        return OnlineOptionsResponse(quote != null, quote)
    }

    @PostMapping("/api/flats/{flatId}/online-payments/quote")
    fun quote(@PathVariable flatId: Long, @Valid @RequestBody request: OnlineAmountRequest): OnlineQuote {
        val societyId = payer(flatId).second
        return checkout.quote(societyId, flatId, request.amount, request.billId)
    }

    @PostMapping("/api/flats/{flatId}/online-payments/order")
    fun order(@PathVariable flatId: Long, @Valid @RequestBody request: OnlineAmountRequest): MaintenanceCheckout {
        val (access, societyId) = payer(flatId)
        return checkout.order(societyId, flatId, request.amount, request.billId, access.userId)
    }

    // 409 when the payment was taken but can't be recorded as it is (it waits for a refund).
    @PostMapping("/api/flats/{flatId}/online-payments/verify")
    fun verify(@PathVariable flatId: Long, @Valid @RequestBody request: OnlineVerifyRequest): OnlineCapture {
        payer(flatId)
        val result = checkout.verify(flatId, request.orderId!!, request.paymentId!!, request.signature!!)
        result.problem?.let { throw ConflictException(it) }
        return result
    }

    private fun payer(flatId: Long): Pair<Access, Long> {
        val access = accessService.current()
        val societyId = flatService.societyIdOf(flatId)
        if (!access.canOnFlat(Permissions.PAYMENT_ONLINE_CREATE, societyId, flatId)) {
            throw AccessDeniedException("Missing permission: ${Permissions.PAYMENT_ONLINE_CREATE} for this flat")
        }
        return access to societyId
    }
}
