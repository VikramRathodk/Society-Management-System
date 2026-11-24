package org.devvikram.societymanagement.subscription.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

// Paid modules a plan may include; core modules (sign-in, structure, residents, visitors, notices,
// complaints, staff) are in every plan. ALL also covers modules added later.
enum class PlanModule { MAINTENANCE, FINANCE, POLICIES, GOVERNANCE, PARKING, ONLINE_PAYMENTS, ALL }

@Entity
@Table(name = "plan")
class Plan(
    @Column(nullable = false)
    var code: String,

    @Column(nullable = false)
    var name: String,

    var description: String?,

    // The price per society for a period, covering `includedFlats` flats (all of them when null).
    @Column(name = "price_monthly", nullable = false)
    var priceMonthly: BigDecimal,

    @Column(name = "price_yearly", nullable = false)
    var priceYearly: BigDecimal,

    @Column(name = "included_flats")
    var includedFlats: Int?,

    // Per flat beyond the included ones, per period.
    @Column(name = "extra_flat_monthly")
    var extraFlatMonthly: BigDecimal?,

    @Column(name = "extra_flat_yearly")
    var extraFlatYearly: BigDecimal?,

    // The most flats a society on the plan may have (null: no limit).
    @Column(name = "max_flats")
    var maxFlats: Int?,

    // Comma-separated PlanModule names.
    @Column(nullable = false)
    var modules: String,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(nullable = false)
    var active: Boolean = true

    @Column(name = "sort_order", nullable = false)
    var sortOrder: Int = 0

    // Shown as "Most popular"; at most one plan.
    @Column(nullable = false)
    var featured: Boolean = false

    // The recommended plan for a society from this many flats (the highest one not above its count).
    @Column(name = "recommended_from_flats", nullable = false)
    var recommendedFromFlats: Int = 1

    // The platform's cut of each online maintenance payment, in percent (module 16).
    @Column(name = "online_payment_commission_percent", nullable = false, precision = 5, scale = 2)
    var onlinePaymentCommissionPercent: BigDecimal = BigDecimal.ZERO.setScale(2)

    @Column(name = "updated_at")
    var updatedAt: Instant? = null

    fun price(cycle: BillingCycle): BigDecimal = if (cycle == BillingCycle.MONTHLY) priceMonthly else priceYearly

    fun extraFlatRate(cycle: BillingCycle): BigDecimal? = if (cycle == BillingCycle.MONTHLY) extraFlatMonthly else extraFlatYearly

    // Flats beyond the included ones.
    fun extraFlats(flats: Int): Int = includedFlats?.let { (flats - it).coerceAtLeast(0) } ?: 0

    fun fits(flats: Int): Boolean = maxFlats == null || flats <= maxFlats!!

    val moduleSet: Set<PlanModule>
        get() = modules.split(',').mapNotNull { m -> PlanModule.entries.firstOrNull { it.name == m.trim() } }.toSet()

    fun includes(module: PlanModule) = PlanModule.ALL in moduleSet || module in moduleSet
}

enum class BillingCycle { MONTHLY, YEARLY }

// ACTIVE → PAST_DUE (an invoice overdue) → SUSPENDED (unpaid after the grace period) → ACTIVE when
// paid; CANCELLED when the society leaves.
enum class SubscriptionStatus { ACTIVE, PAST_DUE, SUSPENDED, CANCELLED }

@Entity
@Table(name = "subscription")
class Subscription(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "plan_id", nullable = false)
    var planId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var cycle: BillingCycle,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: SubscriptionStatus,

    @Column(name = "current_period_start", nullable = false)
    var currentPeriodStart: LocalDate,

    @Column(name = "current_period_end", nullable = false)
    var currentPeriodEnd: LocalDate,

    @Column(name = "next_invoice_on", nullable = false)
    var nextInvoiceOn: LocalDate,

    @Column(name = "created_by")
    var createdBy: Long?,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "pending_plan_id")
    var pendingPlanId: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(name = "pending_cycle")
    var pendingCycle: BillingCycle? = null

    @Column(name = "billing_contact_id")
    var billingContactId: Long? = null

    @Column(name = "discount_percent", nullable = false)
    var discountPercent: Int = 0

    @Column(name = "discount_periods_left", nullable = false)
    var discountPeriodsLeft: Int = 0

    @Column(name = "cancelled_at")
    var cancelledAt: Instant? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null
}

// What happened to a subscription.
enum class SubscriptionEventKind {
    STARTED, PLAN_CHANGE_SCHEDULED, PLAN_CHANGED, CYCLE_CHANGED, STATUS_CHANGED, DISCOUNT, CONTACT_CHANGED,
    CHANGE_REQUESTED, CANCELLED,
}

@Entity
@Table(name = "subscription_event")
class SubscriptionEvent(
    @Column(name = "subscription_id", nullable = false)
    var subscriptionId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var kind: SubscriptionEventKind,

    @Column(name = "from_value")
    var fromValue: String?,

    @Column(name = "to_value")
    var toValue: String?,

    var note: String?,

    @Column(name = "created_by")
    var createdBy: Long?,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}
