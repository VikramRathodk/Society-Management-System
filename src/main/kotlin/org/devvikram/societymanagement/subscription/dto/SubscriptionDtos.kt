package org.devvikram.societymanagement.subscription.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.devvikram.societymanagement.subscription.model.BillingCycle
import org.devvikram.societymanagement.subscription.model.Plan
import org.devvikram.societymanagement.subscription.model.SubscriptionEventKind
import org.devvikram.societymanagement.subscription.model.SubscriptionStatus
import org.devvikram.societymanagement.subscription.service.PlanInput
import org.devvikram.societymanagement.subscription.service.PlanRecommendation
import org.devvikram.societymanagement.subscription.service.SubscriptionView
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class PlanRequest(
    @field:NotBlank val code: String?,
    @field:NotBlank val name: String?,
    val description: String? = null,
    // The price per society for a period, covering `includedFlats` flats (any number when null).
    @field:NotNull val priceMonthly: BigDecimal?,
    @field:NotNull val priceYearly: BigDecimal?,
    val includedFlats: Int? = null,
    // Per flat beyond the included ones.
    val extraFlatMonthly: BigDecimal? = null,
    val extraFlatYearly: BigDecimal? = null,
    val maxFlats: Int? = null,
    // Paid module codes (see GET /api/modules), or ALL for every paid module including later ones.
    val modules: Set<String> = emptySet(),
    val active: Boolean = true,
    val sortOrder: Int = 0,
    val featured: Boolean = false,
    val recommendedFromFlats: Int = 1,
    // The platform's cut of each online maintenance payment (0–100%).
    val onlinePaymentCommissionPercent: BigDecimal = BigDecimal.ZERO,
) {
    fun toInput() = PlanInput(
        code = code!!, name = name!!, description = description,
        priceMonthly = priceMonthly!!, priceYearly = priceYearly!!,
        includedFlats = includedFlats, extraFlatMonthly = extraFlatMonthly, extraFlatYearly = extraFlatYearly,
        maxFlats = maxFlats, modules = modules, active = active, sortOrder = sortOrder,
        featured = featured, recommendedFromFlats = recommendedFromFlats,
        onlinePaymentCommissionPercent = onlinePaymentCommissionPercent,
    )
}

// The plans that include a paid module (the Modules page).
data class ModulePlansRequest(val planIds: List<Long> = emptyList())

data class PlanResponse(
    val id: Long,
    val code: String,
    val name: String,
    val description: String?,
    val priceMonthly: BigDecimal,
    val priceYearly: BigDecimal,
    val includedFlats: Int?,
    val extraFlatMonthly: BigDecimal?,
    val extraFlatYearly: BigDecimal?,
    val maxFlats: Int?,
    val modules: Set<String>,
    val active: Boolean,
    val sortOrder: Int,
    val featured: Boolean,
    val recommendedFromFlats: Int,
    val onlinePaymentCommissionPercent: BigDecimal,
) {
    companion object {
        fun from(p: Plan) = PlanResponse(
            id = p.id!!, code = p.code, name = p.name, description = p.description,
            priceMonthly = p.priceMonthly, priceYearly = p.priceYearly,
            includedFlats = p.includedFlats, extraFlatMonthly = p.extraFlatMonthly, extraFlatYearly = p.extraFlatYearly,
            maxFlats = p.maxFlats, modules = p.moduleList, active = p.active, sortOrder = p.sortOrder,
            featured = p.featured, recommendedFromFlats = p.recommendedFromFlats,
            onlinePaymentCommissionPercent = p.onlinePaymentCommissionPercent,
        )
    }
}

// A plan's cost for a flat count (before GST); `fits` is false when the plan allows fewer flats.
data class PlanQuoteResponse(
    val plan: PlanResponse,
    val flats: Int,
    val extraFlats: Int,
    val fits: Boolean,
    val monthly: BigDecimal,
    val yearly: BigDecimal,
    val recommended: Boolean,
)

data class PlanRecommendationResponse(
    val flats: Int,
    val recommendedPlanId: Long?,
    val quotes: List<PlanQuoteResponse>,
) {
    companion object {
        fun from(r: PlanRecommendation) = PlanRecommendationResponse(
            flats = r.flats,
            recommendedPlanId = r.recommended?.id,
            quotes = r.quotes.map {
                PlanQuoteResponse(PlanResponse.from(it.plan), it.flats, it.extraFlats, it.fits, it.monthly, it.yearly, it.plan.id == r.recommended?.id)
            },
        )
    }
}

data class StartSubscriptionRequest(val planId: Long? = null, val cycle: BillingCycle = BillingCycle.MONTHLY)

data class ChangePlanRequest(val planId: Long? = null, val cycle: BillingCycle? = null, val note: String? = null)

data class DiscountRequest(@field:NotNull val percent: Int?, @field:NotNull val periods: Int?, val note: String? = null)

data class BillingContactRequest(@field:NotNull val userId: Long?)

data class CancelSubscriptionRequest(@field:NotBlank val note: String?)

data class StartAllResponse(val started: Int)

data class SubscriptionEventResponse(
    val kind: SubscriptionEventKind,
    val from: String?,
    val to: String?,
    val note: String?,
    val by: Long?,
    val at: Instant,
)

data class SubscriptionResponse(
    val societyId: Long,
    val societyName: String?,
    val plan: PlanResponse,
    val cycle: BillingCycle,
    val status: SubscriptionStatus,
    val currentPeriodStart: LocalDate,
    val currentPeriodEnd: LocalDate,
    val nextInvoiceOn: LocalDate,
    // Applies from the next period.
    val pendingPlan: PlanResponse?,
    val pendingCycle: BillingCycle?,
    val billingContactId: Long?,
    val discountPercent: Int,
    val discountPeriodsLeft: Int,
    val flats: Int,
    // Flats beyond the ones the next period's plan includes (charged at its extra-flat rate).
    val extraFlats: Int,
    // One period at today's flat count, with the next period's plan and cycle (before discount and tax).
    val chargePerPeriod: BigDecimal,
    val cancelledAt: Instant?,
    val events: List<SubscriptionEventResponse>,
) {
    companion object {
        fun from(v: SubscriptionView, societyName: String?) = SubscriptionResponse(
            societyId = v.subscription.societyId,
            societyName = societyName,
            plan = PlanResponse.from(v.plan),
            cycle = v.subscription.cycle,
            status = v.subscription.status,
            currentPeriodStart = v.subscription.currentPeriodStart,
            currentPeriodEnd = v.subscription.currentPeriodEnd,
            nextInvoiceOn = v.subscription.nextInvoiceOn,
            pendingPlan = v.pendingPlan?.let(PlanResponse::from),
            pendingCycle = v.subscription.pendingCycle,
            billingContactId = v.subscription.billingContactId,
            discountPercent = v.subscription.discountPercent,
            discountPeriodsLeft = v.subscription.discountPeriodsLeft,
            flats = v.flats,
            extraFlats = (v.pendingPlan ?: v.plan).extraFlats(v.flats),
            chargePerPeriod = v.chargePerPeriod,
            cancelledAt = v.subscription.cancelledAt,
            events = v.events.map { SubscriptionEventResponse(it.kind, it.fromValue, it.toValue, it.note, it.createdBy, it.createdAt) },
        )
    }
}

// What the society's members' app needs to know: which paid modules to show, and whether to show the
// "suspended — pay invoice …" banner. Without billing, everything is on.
data class SubscriptionAccessResponse(
    val billing: Boolean,
    val status: SubscriptionStatus?,
    val planName: String?,
    // The paid modules the society may use (ALL expanded); core modules are always on.
    val modules: Set<String>,
    val readOnly: Boolean,
    val overdueInvoiceId: Long?,
    val overdueInvoiceNumber: String?,
    val overdueBalance: BigDecimal?,
    val overdueSince: LocalDate?,
)
