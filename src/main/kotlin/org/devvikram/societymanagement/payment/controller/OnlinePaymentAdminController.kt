package org.devvikram.societymanagement.payment.controller

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.common.export.Csv
import org.devvikram.societymanagement.common.export.ReportRange
import org.devvikram.societymanagement.payment.model.GatewayRefund
import org.devvikram.societymanagement.payment.model.GatewayRefundKind
import org.devvikram.societymanagement.payment.model.GatewayRefundStatus
import org.devvikram.societymanagement.payment.service.GatewayRefundService
import org.devvikram.societymanagement.payment.service.OnlinePaymentReport
import org.devvikram.societymanagement.payment.service.OnlinePaymentRow
import org.devvikram.societymanagement.payment.service.TransferService
import org.springframework.beans.factory.annotation.Value
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class GatewayRefundRequest(@field:NotBlank val reason: String?)

data class GatewayRefundResponse(
    val id: Long,
    val societyId: Long,
    val onlineOrderId: Long,
    val maintenancePaymentId: Long?,
    val kind: GatewayRefundKind,
    val amount: BigDecimal,
    val reason: String,
    val status: GatewayRefundStatus,
    val error: String?,
    val requestedBy: Long,
    val requestedAt: Instant,
    val decidedBy: Long?,
    val decidedAt: Instant?,
    val decisionReason: String?,
) {
    companion object {
        fun from(r: GatewayRefund) = GatewayRefundResponse(
            r.id!!, r.societyId, r.onlineOrderId, r.maintenancePaymentId, r.kind, r.amount, r.reason, r.status, r.error,
            r.requestedBy, r.requestedAt, r.decidedBy, r.decidedAt, r.decisionReason,
        )
    }
}

// The society's online payments (COMMITTEE and above: PAYMENT.ONLINE.VIEW / EXPORT) and refunds through the
// gateway (SECRETARY: PAYMENT.REFUND.CREATE, also for approving someone else's); the platform's lists of
// payments that couldn't be recorded and transfers that need a hand (PLATFORM.BILLING.VIEW / UPDATE).
@RestController
class OnlinePaymentAdminController(
    private val report: OnlinePaymentReport,
    private val refunds: GatewayRefundService,
    private val transfers: TransferService,
    private val accessService: AccessService,
    @Value("\${app.report.zone}") private val reportZone: ZoneId,
) {
    @GetMapping("/api/societies/{societyId}/online-payments")
    fun list(
        @PathVariable societyId: Long,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ): List<OnlinePaymentRow> {
        society(Permissions.PAYMENT_ONLINE_VIEW, societyId)
        val today = LocalDate.now(reportZone)
        val range = ReportRange.of(from ?: today.minusDays(30), to ?: today, reportZone)
        return report.ofSociety(societyId, range.start, range.endExclusive)
    }

    @GetMapping("/api/societies/{societyId}/online-payments/export")
    fun export(
        @PathVariable societyId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate,
    ): ResponseEntity<ByteArray> {
        society(Permissions.PAYMENT_ONLINE_EXPORT, societyId)
        val range = ReportRange.of(from, to, reportZone)
        val rows = report.ofSociety(societyId, range.start, range.endExclusive)
        ReportRange.requireWithinLimit(rows.size)
        val csv = Csv.write(
            listOf(
                "paid_at", "flat", "payer", "receipt_number", "gateway_payment_id", "dues", "convenience_fee", "fee_mode",
                "gateway_fee", "commission", "transfer_amount", "transfer_status", "refund_status", "status", "problem",
            ),
            rows.map {
                listOf(
                    range.format(it.paidAt), it.flatLabel, it.payerName, it.receiptNumber, it.gatewayPaymentId, it.dues,
                    it.convenienceFee, it.feeMode, it.gatewayFee, it.commission, it.transferAmount, it.transferStatus,
                    it.refundStatus, it.status, it.problem,
                )
            },
        )
        return Csv.download("online-payments-$societyId-$from-to-$to.csv", csv)
    }

    @GetMapping("/api/societies/{societyId}/gateway-refunds")
    fun refundsOf(@PathVariable societyId: Long): List<GatewayRefundResponse> {
        society(Permissions.PAYMENT_ONLINE_VIEW, societyId)
        return refunds.ofSociety(societyId).map(GatewayRefundResponse::from)
    }

    @PostMapping("/api/societies/{societyId}/maintenance/payments/{paymentId}/gateway-refund")
    fun refundPayment(@PathVariable societyId: Long, @PathVariable paymentId: Long, @Valid @RequestBody request: GatewayRefundRequest): GatewayRefundResponse {
        val access = society(Permissions.PAYMENT_REFUND_CREATE, societyId)
        return GatewayRefundResponse.from(refunds.refundPayment(societyId, paymentId, request.reason!!, access.userId))
    }

    @PostMapping("/api/societies/{societyId}/online-orders/{orderId}/refund")
    fun refundOrder(@PathVariable societyId: Long, @PathVariable orderId: Long, @Valid @RequestBody request: GatewayRefundRequest): GatewayRefundResponse {
        val access = society(Permissions.PAYMENT_REFUND_CREATE, societyId)
        return GatewayRefundResponse.from(refunds.refundOrder(societyId, orderId, request.reason!!, access.userId))
    }

    @PostMapping("/api/gateway-refunds/{id}/approve")
    fun approve(@PathVariable id: Long): GatewayRefundResponse {
        val access = society(Permissions.PAYMENT_REFUND_CREATE, refunds.get(id).societyId)
        return GatewayRefundResponse.from(refunds.approve(id, access.userId))
    }

    @PostMapping("/api/gateway-refunds/{id}/reject")
    fun reject(@PathVariable id: Long, @Valid @RequestBody request: GatewayRefundRequest): GatewayRefundResponse {
        val access = society(Permissions.PAYMENT_REFUND_CREATE, refunds.get(id).societyId)
        return GatewayRefundResponse.from(refunds.reject(id, access.userId, request.reason!!))
    }

    // ---- Platform ----

    @GetMapping("/api/platform/online-payments/problems")
    fun problems(): List<OnlinePaymentRow> {
        platform(Permissions.PLATFORM_BILLING_VIEW)
        return report.problems()
    }

    @GetMapping("/api/platform/payment-transfers")
    fun stuck(): List<OnlinePaymentRow> {
        platform(Permissions.PLATFORM_BILLING_VIEW)
        return report.stuckTransfers()
    }

    @PostMapping("/api/platform/payment-transfers/{id}/retry")
    fun retry(@PathVariable id: Long): Map<String, Any> {
        platform(Permissions.PLATFORM_BILLING_UPDATE)
        transfers.retry(id)
        return mapOf("id" to id, "status" to transfers.attempt(id).name)
    }

    @PostMapping("/api/platform/online-orders/{orderId}/refund")
    fun platformRefund(@PathVariable orderId: Long, @Valid @RequestBody request: GatewayRefundRequest): GatewayRefundResponse {
        val access = platform(Permissions.PLATFORM_BILLING_UPDATE)
        return GatewayRefundResponse.from(refunds.refundOrder(null, orderId, request.reason!!, access.userId))
    }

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
