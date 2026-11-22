package org.devvikram.societymanagement.maintenance.controller

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.RequiresPermission
import org.devvikram.societymanagement.maintenance.model.FlatCharge
import org.devvikram.societymanagement.maintenance.model.FlatChargeKind
import org.devvikram.societymanagement.maintenance.model.FlatChargeStatus
import org.devvikram.societymanagement.maintenance.service.FlatChargeService
import org.devvikram.societymanagement.maintenance.service.NewFlatCharge
import org.devvikram.societymanagement.society.service.FlatService
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.time.Instant

data class AddFlatChargeRequest(
    @field:NotNull val flatId: Long?,
    @field:NotBlank val description: String?,
    @field:NotNull val amount: BigDecimal?,
)

data class CancelFlatChargeRequest(@field:NotBlank val reason: String?)

data class FlatChargeResponse(
    val id: Long,
    val flatId: Long,
    val flat: String,
    val description: String,
    val amount: BigDecimal,
    val kind: FlatChargeKind,
    // PARKING for a fine or overstay; null when added by hand.
    val source: String?,
    val status: FlatChargeStatus,
    val billId: Long?,
    val createdAt: Instant,
    val cancelReason: String?,
)

// One-off charges waiting for a flat's next maintenance bill: whoever issues bills (MAINTENANCE.BILL.CREATE,
// treasurer and above) sees them, adds one by hand and cancels one that isn't billed yet. Other modules
// (parking fines, visitor overstay) add theirs through FlatChargeService.
@RestController
class FlatChargeController(
    private val chargeService: FlatChargeService,
    private val flatService: FlatService,
    private val accessService: AccessService,
) {
    @GetMapping("/api/societies/{societyId}/maintenance/flat-charges")
    @RequiresPermission(Permissions.MAINTENANCE_BILL_CREATE)
    fun list(@PathVariable societyId: Long, @RequestParam(required = false) status: FlatChargeStatus?): List<FlatChargeResponse> {
        requireSocietyWide(societyId)
        return respond(chargeService.ofSociety(societyId, status))
    }

    @PostMapping("/api/societies/{societyId}/maintenance/flat-charges")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.MAINTENANCE_BILL_CREATE)
    fun add(@PathVariable societyId: Long, @Valid @RequestBody request: AddFlatChargeRequest): FlatChargeResponse {
        val access = requireSocietyWide(societyId)
        if (flatService.societyIdOf(request.flatId!!) != societyId) throw NoSuchElementException("Flat ${request.flatId} not found")
        val charge = chargeService.add(
            NewFlatCharge(request.flatId, request.description!!, request.amount!!, FlatChargeKind.OTHER),
            access.userId,
        )
        return respond(listOf(charge)).single()
    }

    @PostMapping("/api/maintenance/flat-charges/{id}/cancel")
    @RequiresPermission(Permissions.MAINTENANCE_BILL_CREATE)
    fun cancel(@PathVariable id: Long, @Valid @RequestBody request: CancelFlatChargeRequest): FlatChargeResponse {
        val access = requireSocietyWide(chargeService.get(id).societyId)
        return respond(listOf(chargeService.cancel(id, request.reason!!, access.userId))).single()
    }

    private fun respond(charges: List<FlatCharge>): List<FlatChargeResponse> {
        val labels = charges.map { it.flatId }.toSet().associateWith { flatService.labelOf(it) }
        return charges.map {
            FlatChargeResponse(
                it.id!!, it.flatId, labels.getValue(it.flatId), it.description, it.amount, it.kind, it.source,
                it.status, it.billId, it.createdAt, it.cancelReason,
            )
        }
    }

    private fun requireSocietyWide(societyId: Long): Access {
        val access = accessService.current()
        if (!access.canSocietyWide(Permissions.MAINTENANCE_BILL_CREATE, societyId)) {
            throw AccessDeniedException("Missing permission: ${Permissions.MAINTENANCE_BILL_CREATE} for this society")
        }
        return access
    }
}
