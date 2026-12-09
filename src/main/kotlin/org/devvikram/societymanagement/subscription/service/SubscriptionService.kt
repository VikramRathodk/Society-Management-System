package org.devvikram.societymanagement.subscription.service

import org.devvikram.societymanagement.catalog.service.ModuleBecameCore
import org.devvikram.societymanagement.catalog.service.ModuleCatalog
import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.exception.PaymentRequiredException
import org.devvikram.societymanagement.society.model.SocietyStatus
import org.devvikram.societymanagement.society.repository.FlatRepository
import org.devvikram.societymanagement.society.service.SocietyService
import org.devvikram.societymanagement.society.service.SocietyWentLive
import org.devvikram.societymanagement.subscription.model.BillingCycle
import org.devvikram.societymanagement.subscription.model.Plan
import org.devvikram.societymanagement.subscription.model.Subscription
import org.devvikram.societymanagement.subscription.model.SubscriptionEvent
import org.devvikram.societymanagement.subscription.model.SubscriptionEventKind
import org.devvikram.societymanagement.subscription.model.SubscriptionStatus
import org.devvikram.societymanagement.subscription.repository.PlanRepository
import org.devvikram.societymanagement.subscription.repository.SubscriptionEventRepository
import org.devvikram.societymanagement.subscription.repository.SubscriptionRepository
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class PlanInput(
    val code: String,
    val name: String,
    val description: String? = null,
    val priceMonthly: BigDecimal,
    val priceYearly: BigDecimal,
    val includedFlats: Int? = null,
    val extraFlatMonthly: BigDecimal? = null,
    val extraFlatYearly: BigDecimal? = null,
    val maxFlats: Int? = null,
    val modules: Set<String> = emptySet(),
    val active: Boolean = true,
    val sortOrder: Int = 0,
    val featured: Boolean = false,
    val recommendedFromFlats: Int = 1,
    val onlinePaymentCommissionPercent: BigDecimal = BigDecimal.ZERO,
)

// What a plan costs a society with this many flats, per month and per year (before GST).
data class PlanQuote(
    val plan: Plan,
    val flats: Int,
    val extraFlats: Int,
    // False when the society has more flats than the plan allows.
    val fits: Boolean,
    val monthly: BigDecimal,
    val yearly: BigDecimal,
)

// Every active plan's cost for a flat count, and the one recommended for it.
data class PlanRecommendation(val flats: Int, val quotes: List<PlanQuote>, val recommended: Plan?)

// A subscription with its plans, flat count, the charge for a period at today's numbers, and history.
data class SubscriptionView(
    val subscription: Subscription,
    val plan: Plan,
    val pendingPlan: Plan?,
    val flats: Int,
    val chargePerPeriod: BigDecimal,
    val events: List<SubscriptionEvent>,
)

// Plans, each society's subscription, and changes to it. Invoices and the billing run come
// later; this keeps the dates they will use (current period, next invoice).
@Service
class SubscriptionService(
    private val planRepository: PlanRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val eventRepository: SubscriptionEventRepository,
    private val societyService: SocietyService,
    private val flatRepository: FlatRepository,
    private val userRoleRepository: UserRoleRepository,
    private val moduleCatalog: ModuleCatalog,
    private val clock: Clock,
    @Value("\${app.report.zone}") private val zone: ZoneId,
    // Off: no subscription starts by itself (platform billing not switched on yet).
    @Value("\${app.billing.enabled:false}") private val billingEnabled: Boolean,
    @Value("\${app.billing.default-plan:FREE}") private val defaultPlanCode: String,
) {
    fun today(): LocalDate = LocalDate.now(clock.withZone(zone))

    // ---- Plans ----

    fun plans(): List<Plan> = planRepository.findAll()

    fun plan(id: Long): Plan = planRepository.findById(id) ?: throw NoSuchElementException("Plan $id not found")

    @Transactional
    fun createPlan(input: PlanInput): Plan {
        val code = cleanCode(input.code)
        if (planRepository.findByCode(code) != null) throw ConflictException("There is already a plan $code")
        validate(input)
        if (input.featured) unfeatureOthers(null)
        return planRepository.save(
            Plan(
                code = code,
                name = input.name.trim(),
                description = input.description?.trim()?.ifEmpty { null },
                priceMonthly = money(input.priceMonthly),
                priceYearly = money(input.priceYearly),
                includedFlats = input.includedFlats,
                extraFlatMonthly = input.extraFlatMonthly?.let(::money),
                extraFlatYearly = input.extraFlatYearly?.let(::money),
                maxFlats = input.maxFlats,
            ).apply {
                setModules(this, input.modules)
                active = input.active
                sortOrder = input.sortOrder
                featured = input.featured
                recommendedFromFlats = input.recommendedFromFlats
                onlinePaymentCommissionPercent = input.onlinePaymentCommissionPercent.setScale(2, java.math.RoundingMode.HALF_UP)
            }
        )
    }

    // Featuring a plan takes the badge off the one that had it.
    private fun unfeatureOthers(keepId: Long?) {
        planRepository.findAll().filter { it.featured && it.id != keepId }.forEach {
            it.featured = false
            it.updatedAt = Instant.now()
            planRepository.save(it)
        }
    }

    // Prices apply to invoices issued from now on; invoices already issued keep theirs.
    @Transactional
    fun updatePlan(id: Long, input: PlanInput): Plan {
        val plan = plan(id)
        val code = cleanCode(input.code)
        planRepository.findByCode(code)?.takeIf { it.id != id }?.let { throw ConflictException("There is already a plan $code") }
        validate(input)
        if (input.featured) unfeatureOthers(id)
        plan.code = code
        plan.name = input.name.trim()
        plan.description = input.description?.trim()?.ifEmpty { null }
        plan.priceMonthly = money(input.priceMonthly)
        plan.priceYearly = money(input.priceYearly)
        plan.includedFlats = input.includedFlats
        plan.extraFlatMonthly = input.extraFlatMonthly?.let(::money)
        plan.extraFlatYearly = input.extraFlatYearly?.let(::money)
        plan.maxFlats = input.maxFlats
        setModules(plan, input.modules)
        plan.active = input.active
        plan.sortOrder = input.sortOrder
        plan.featured = input.featured
        plan.onlinePaymentCommissionPercent = input.onlinePaymentCommissionPercent.setScale(2, java.math.RoundingMode.HALF_UP)
        plan.recommendedFromFlats = input.recommendedFromFlats
        plan.updatedAt = Instant.now()
        return planRepository.save(plan)
    }

    // The charge for one period of this plan and cycle for this many flats: the plan's price, plus each flat
    // beyond the included ones at the extra-flat rate.
    fun charge(plan: Plan, cycle: BillingCycle, flats: Int): BigDecimal {
        val extra = plan.extraFlatRate(cycle)?.multiply(BigDecimal(plan.extraFlats(flats))) ?: BigDecimal.ZERO
        return plan.price(cycle).add(extra).setScale(2, RoundingMode.HALF_UP)
    }

    // ---- Recommendation ----

    // Every active plan's cost for this many flats, and the recommended one: among plans that fit, the one
    // with the highest "recommended from" not above the count.
    fun recommend(flats: Int): PlanRecommendation {
        require(flats in 1..100_000) { "The number of flats is from 1 to 100,000" }
        val quotes = planRepository.findAll().filter { it.active }.sortedBy { it.sortOrder }.map { plan ->
            PlanQuote(
                plan = plan,
                flats = flats,
                extraFlats = plan.extraFlats(flats),
                fits = plan.fits(flats),
                monthly = charge(plan, BillingCycle.MONTHLY, flats),
                yearly = charge(plan, BillingCycle.YEARLY, flats),
            )
        }
        // Ties: the featured plan, then the one listed first.
        val recommended = quotes.filter { it.fits && it.plan.recommendedFromFlats <= flats }
            .sortedWith(
                compareByDescending<PlanQuote> { it.plan.recommendedFromFlats }
                    .thenByDescending { it.plan.featured }
                    .thenBy { it.plan.sortOrder }
                    .thenBy { it.plan.id }
            )
            .firstOrNull()?.plan
        return PlanRecommendation(flats, quotes, recommended)
    }

    // The recommendation for the society's flats today (at least one flat, so an empty society still gets one).
    fun recommendFor(societyId: Long): PlanRecommendation = recommend(flatCount(societyId).coerceAtLeast(1))

    // ---- Flat limit ----

    // Adding flats past the plan's limit is refused (societies without a subscription are never limited).
    fun checkRoomForFlats(societyId: Long, adding: Int) {
        val subscription = subscriptionRepository.findBySociety(societyId) ?: return
        if (subscription.status == SubscriptionStatus.CANCELLED) return
        val plan = plan(subscription.planId)
        val max = plan.maxFlats ?: return
        val after = flatCount(societyId) + adding
        if (after > max) {
            throw PaymentRequiredException(
                "The ${plan.name} plan is for up to $max flats; this would make $after. Upgrade the plan from the Subscription page to add more."
            )
        }
    }

    // ---- Starting ----

    // Whether societies are billed: off, every module is free and no subscription starts.
    val enabled: Boolean get() = billingEnabled

    // A society that goes live gets its subscription once billing is switched on: the plan chosen at go-live,
    // else the Free plan when it fits, else the plan recommended for its flats.
    @EventListener
    fun onWentLive(event: SocietyWentLive) {
        if (!billingEnabled) return
        if (subscriptionRepository.findBySociety(event.societyId) != null) return
        val plan = event.planId?.let(::plan) ?: startingPlan(event.societyId) ?: return
        start(event.societyId, plan, if (event.yearly) BillingCycle.YEARLY else BillingCycle.MONTHLY, null)
    }

    // Before going live with a chosen plan: it must be on offer and fit the society's flats, so going live
    // never half-happens. Nothing to check while billing is off (no subscription starts).
    fun checkChoice(societyId: Long, planId: Long) {
        if (!billingEnabled) return
        val plan = plan(planId)
        require(plan.active) { "The plan ${plan.name} isn't offered any more" }
        checkFlats(societyId, plan)
    }

    // Starts a live society's subscription (also how existing societies get theirs when billing begins):
    // the given plan, or the starting plan for its size.
    @Transactional
    fun startSubscription(societyId: Long, planId: Long?, cycle: BillingCycle, userId: Long?): Subscription {
        val society = societyService.getById(societyId)
        if (society.status != SocietyStatus.LIVE) throw ConflictException("${society.name} isn't live yet; its subscription starts when it goes live")
        if (subscriptionRepository.findBySociety(societyId) != null) throw ConflictException("${society.name} already has a subscription")
        val plan = planId?.let(::plan) ?: startingPlan(societyId)
            ?: throw IllegalStateException("No active plan fits ${society.name}'s flats")
        return start(societyId, plan, cycle, userId)
    }

    // Every live society without a subscription starts on its starting plan; answers how many.
    @Transactional
    fun startAll(userId: Long): Int {
        val started = societyService.getAll()
            .filter { it.status == SocietyStatus.LIVE && subscriptionRepository.findBySociety(it.id!!) == null }
            .mapNotNull { society -> startingPlan(society.id!!)?.let { society to it } }
        started.forEach { (society, plan) -> start(society.id!!, plan, BillingCycle.MONTHLY, userId) }
        return started.size
    }

    // The default plan (Free) when the society's flats fit it, otherwise the plan recommended for them.
    private fun startingPlan(societyId: Long): Plan? {
        val default = planRepository.findByCode(defaultPlanCode)?.takeIf { it.active }
        val flats = flatCount(societyId)
        val max = default?.maxFlats
        if (default != null && (max == null || flats <= max)) return default
        return recommendFor(societyId).recommended
    }

    private fun start(societyId: Long, plan: Plan, cycle: BillingCycle, userId: Long?): Subscription {
        require(plan.active) { "The plan ${plan.name} isn't offered any more" }
        checkFlats(societyId, plan)
        val today = today()
        val periodEnd = periodEnd(today, cycle)
        val subscription = subscriptionRepository.save(
            Subscription(
                societyId = societyId,
                planId = plan.id!!,
                cycle = cycle,
                status = SubscriptionStatus.ACTIVE,
                currentPeriodStart = today,
                currentPeriodEnd = periodEnd,
                // The first period is invoiced today (a free plan issues no invoice).
                nextInvoiceOn = today,
                createdBy = userId,
            )
        )
        record(subscription, SubscriptionEventKind.STARTED, null, "${plan.code} ${cycle.name}", null, userId)
        return subscription
    }

    // ---- Changes ----

    // Off a free plan (a period that costs nothing) at once, with the first paid period due today;
    // otherwise from the next period (the next invoice uses it).
    @Transactional
    fun changePlan(societyId: Long, planId: Long?, cycle: BillingCycle?, userId: Long): Subscription {
        val subscription = lock(societyId)
        requireOpen(subscription)
        require(planId != null || cycle != null) { "Choose a plan, a billing cycle, or both" }
        val newPlan = planId?.let(::plan)
        newPlan?.let {
            require(it.active) { "The plan ${it.name} isn't offered any more" }
            checkFlats(societyId, it)
        }
        val fromText = "${plan(subscription.planId).code} ${subscription.cycle}"
        val onFreePlan = charge(plan(subscription.planId), subscription.cycle, flatCount(societyId)).signum() == 0
        if (onFreePlan && subscription.status == SubscriptionStatus.ACTIVE) {
            newPlan?.let { subscription.planId = it.id!! }
            cycle?.let { subscription.cycle = it }
            subscription.pendingPlanId = null
            subscription.pendingCycle = null
            subscription.nextInvoiceOn = today()
            subscription.updatedAt = Instant.now()
            subscriptionRepository.save(subscription)
            record(subscription, SubscriptionEventKind.PLAN_CHANGED, fromText, "${plan(subscription.planId).code} ${subscription.cycle}", null, userId)
        } else {
            subscription.pendingPlanId = newPlan?.id?.takeIf { it != subscription.planId }
            subscription.pendingCycle = cycle?.takeIf { it != subscription.cycle }
            subscription.updatedAt = Instant.now()
            subscriptionRepository.save(subscription)
            val to = "${(subscription.pendingPlanId?.let(::plan) ?: plan(subscription.planId)).code} ${subscription.pendingCycle ?: subscription.cycle}"
            record(subscription, SubscriptionEventKind.PLAN_CHANGE_SCHEDULED, fromText, to, "From ${subscription.nextInvoiceOn}", userId)
        }
        return subscription
    }

    // A percentage off the next invoices.
    @Transactional
    fun setDiscount(societyId: Long, percent: Int, periods: Int, note: String?, userId: Long): Subscription {
        require(percent in 0..100) { "The discount is a percentage from 0 to 100" }
        require(periods in 0..120) { "The discount lasts 0 to 120 periods" }
        val subscription = lock(societyId)
        requireOpen(subscription)
        val from = "${subscription.discountPercent}% × ${subscription.discountPeriodsLeft}"
        subscription.discountPercent = if (periods == 0) 0 else percent
        subscription.discountPeriodsLeft = if (percent == 0) 0 else periods
        subscription.updatedAt = Instant.now()
        subscriptionRepository.save(subscription)
        record(subscription, SubscriptionEventKind.DISCOUNT, from, "${subscription.discountPercent}% × ${subscription.discountPeriodsLeft}", cleanNote(note), userId)
        return subscription
    }

    // The person invoices and reminders go to: someone with a society-wide role in the society.
    @Transactional
    fun setBillingContact(societyId: Long, contactId: Long, userId: Long): Subscription {
        val subscription = lock(societyId)
        val roles = userRoleRepository.findByUserId(contactId)
        require(roles.any { it.society?.id == societyId && it.flat == null && it.user.isActive }) {
            "The billing contact must be an active member of the society's committee or staff"
        }
        val from = subscription.billingContactId?.toString()
        subscription.billingContactId = contactId
        subscription.updatedAt = Instant.now()
        subscriptionRepository.save(subscription)
        record(subscription, SubscriptionEventKind.CONTACT_CHANGED, from, contactId.toString(), null, userId)
        return subscription
    }

    // The society asks the platform for another plan or cycle; the super admin decides.
    @Transactional
    fun requestChange(societyId: Long, planId: Long?, cycle: BillingCycle?, note: String?, userId: Long): Subscription {
        val subscription = lock(societyId)
        requireOpen(subscription)
        require(planId != null || cycle != null) { "Choose a plan, a billing cycle, or both" }
        val to = "${(planId?.let(::plan) ?: plan(subscription.planId)).code} ${cycle ?: subscription.cycle}"
        record(subscription, SubscriptionEventKind.CHANGE_REQUESTED, "${plan(subscription.planId).code} ${subscription.cycle}", to, cleanNote(note), userId)
        return subscription
    }

    @Transactional
    fun cancel(societyId: Long, note: String, userId: Long): Subscription {
        val subscription = lock(societyId)
        requireOpen(subscription)
        val from = subscription.status.name
        subscription.status = SubscriptionStatus.CANCELLED
        subscription.cancelledAt = Instant.now()
        subscription.updatedAt = Instant.now()
        subscriptionRepository.save(subscription)
        record(subscription, SubscriptionEventKind.CANCELLED, from, SubscriptionStatus.CANCELLED.name, requireNotNull(cleanNote(note)) { "Say why" }, userId)
        return subscription
    }

    // ---- Reads ----

    @Transactional(readOnly = true)
    fun view(societyId: Long): SubscriptionView? {
        val subscription = subscriptionRepository.findBySociety(societyId) ?: return null
        val plan = plan(subscription.planId)
        val flats = flatCount(societyId)
        return SubscriptionView(
            subscription = subscription,
            plan = plan,
            pendingPlan = subscription.pendingPlanId?.let(::plan),
            flats = flats,
            chargePerPeriod = charge(subscription.pendingPlanId?.let(::plan) ?: plan, subscription.pendingCycle ?: subscription.cycle, flats),
            events = eventRepository.findBySubscription(subscription.id!!),
        )
    }

    @Transactional(readOnly = true)
    fun all(): List<SubscriptionView> = subscriptionRepository.findAll().mapNotNull { view(it.societyId) }

    // The paid modules the society may use now (core modules are always allowed); null without billing.
    fun modulesOf(societyId: Long): Set<String>? {
        val subscription = subscriptionRepository.findBySociety(societyId) ?: return null
        val plan = plan(subscription.planId)
        return moduleCatalog.paidCodes().filter(plan::includes).toSet()
    }

    // The Modules page: which plans include this paid module. Plans with "everything" include it anyway and
    // are left alone.
    @Transactional
    fun setModulePlans(code: String, planIds: Set<Long>): List<Plan> {
        val module = moduleCatalog.byCode(code) ?: throw NoSuchElementException("Module $code not found")
        require(module.paid) { "${module.name} is in every plan; make it a paid module first" }
        val unknown = planIds - planRepository.findAll().mapNotNull { it.id }.toSet()
        require(unknown.isEmpty()) { "No plan ${unknown.sorted().joinToString()}" }
        planRepository.findAll().filter { !it.allModules }.forEach { plan ->
            val wanted = plan.id in planIds
            if (wanted != (module.code in plan.moduleCodes)) {
                if (wanted) plan.moduleCodes.add(module.code) else plan.moduleCodes.remove(module.code)
                plan.updatedAt = Instant.now()
                planRepository.save(plan)
            }
        }
        return planRepository.findAll()
    }

    // A module that is no longer paid is in every plan, so plans stop listing it (in the same transaction).
    @EventListener
    fun onModuleBecameCore(event: ModuleBecameCore) {
        planRepository.findAll().filter { event.code in it.moduleCodes }.forEach { plan ->
            plan.moduleCodes.remove(event.code)
            plan.updatedAt = Instant.now()
            planRepository.save(plan)
        }
    }

    // A plan's modules from a request: paid module codes from the catalog, or ALL for every one (including
    // modules added later). Core modules are in every plan, so naming one is a mistake worth reporting.
    private fun setModules(plan: Plan, requested: Set<String>) {
        val codes = requested.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
        val paid = moduleCatalog.paidCodes()
        val unknown = codes - paid - Plan.ALL_MODULES
        require(unknown.isEmpty()) { "Not a paid module: ${unknown.sorted().joinToString()}" }
        plan.allModules = Plan.ALL_MODULES in codes
        plan.moduleCodes.clear()
        plan.moduleCodes.addAll(codes - Plan.ALL_MODULES)
    }

    fun flatCount(societyId: Long): Int = flatRepository.findBySocietyId(societyId).size

    // ---- Helpers ----

    // The last day of a period starting on `start`.
    fun periodEnd(start: LocalDate, cycle: BillingCycle): LocalDate = when (cycle) {
        BillingCycle.MONTHLY -> start.plusMonths(1).minusDays(1)
        BillingCycle.YEARLY -> start.plusYears(1).minusDays(1)
    }

    private fun lock(societyId: Long): Subscription =
        subscriptionRepository.lockBySociety(societyId) ?: throw NoSuchElementException("Society $societyId has no subscription")

    private fun requireOpen(subscription: Subscription) {
        if (subscription.status == SubscriptionStatus.CANCELLED) throw ConflictException("The subscription is cancelled")
    }

    private fun checkFlats(societyId: Long, plan: Plan) {
        val max = plan.maxFlats ?: return
        val flats = flatCount(societyId)
        require(flats <= max) { "The plan ${plan.name} is for up to $max flats; the society has $flats" }
    }

    private fun record(subscription: Subscription, kind: SubscriptionEventKind, from: String?, to: String?, note: String?, userId: Long?) {
        eventRepository.save(SubscriptionEvent(subscription.id!!, kind, from, to, note, userId))
    }

    private fun validate(input: PlanInput) {
        require(input.name.isNotBlank() && input.name.trim().length <= 100) { "A plan needs a name of at most 100 characters" }
        listOfNotNull(input.priceMonthly, input.priceYearly, input.extraFlatMonthly, input.extraFlatYearly).forEach {
            require(it >= BigDecimal.ZERO && it < BigDecimal(100_000)) { "Prices are from 0 to 99,999.99 rupees" }
        }
        require(input.maxFlats == null || input.maxFlats > 0) { "Max flats must be positive (or empty for no limit)" }
        require(input.includedFlats == null || input.includedFlats > 0) { "Included flats must be positive (or empty for any number)" }
        require(input.recommendedFromFlats > 0) { "\"Recommended from\" is at least 1 flat" }
        require(input.onlinePaymentCommissionPercent >= BigDecimal.ZERO && input.onlinePaymentCommissionPercent <= BigDecimal(100)) {
            "The online payment commission is 0 to 100%"
        }
        // Flats beyond the included ones must either cost something or not be allowed.
        val extraAllowed = input.includedFlats != null && (input.maxFlats == null || input.maxFlats > input.includedFlats)
        require(!extraAllowed || (input.extraFlatMonthly != null && input.extraFlatYearly != null)) {
            "Set the price per extra flat (monthly and yearly), or limit the plan to its included flats"
        }
        require((input.description?.length ?: 0) <= 1000) { "The description can be at most 1,000 characters" }
    }

    private fun cleanCode(code: String): String {
        val clean = code.trim().uppercase()
        require(Regex("[A-Z][A-Z0-9_]{1,29}").matches(clean)) { "A plan code is 2–30 letters, digits or _ starting with a letter" }
        return clean
    }

    private fun cleanNote(note: String?): String? {
        val clean = note?.trim()?.ifEmpty { null } ?: return null
        require(clean.length <= 500) { "The note can be at most 500 characters" }
        return clean
    }

    private fun money(value: BigDecimal) = value.setScale(2, RoundingMode.HALF_UP)
}
