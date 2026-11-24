package org.devvikram.societymanagement.payment.service

import org.devvikram.societymanagement.common.exception.ConflictException
import org.devvikram.societymanagement.common.razorpay.HttpRazorpayClient
import org.devvikram.societymanagement.common.razorpay.LinkedAccountRequest
import org.devvikram.societymanagement.common.razorpay.RazorpayApiException
import org.devvikram.societymanagement.common.razorpay.RazorpayClient
import org.devvikram.societymanagement.common.razorpay.RazorpayWebhookHandler
import org.devvikram.societymanagement.common.razorpay.RouteProductStatus
import org.devvikram.societymanagement.common.razorpay.SettlementAccount
import org.devvikram.societymanagement.common.razorpay.StakeholderRequest
import org.devvikram.societymanagement.payment.model.PaymentAccount
import org.devvikram.societymanagement.payment.model.PaymentAccountStatus
import org.devvikram.societymanagement.payment.repository.PaymentAccountRepository
import org.devvikram.societymanagement.society.service.SocietySettingKeys
import org.devvikram.societymanagement.society.service.SocietySettingsService
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Instant

// The secretary's "Enable online payments" form. The PANs and the bank account number go to Razorpay only.
data class PaymentAccountForm(
    val legalName: String,
    val businessType: String,
    val pan: String,
    val contactName: String,
    val email: String,
    val phone: String,
    // The authorised signatory's own PAN, when Razorpay asks for it.
    val signatoryPan: String?,
    val street1: String,
    val street2: String?,
    val city: String,
    val state: String,
    val postalCode: String,
    val accountNumber: String,
    val ifsc: String,
    val beneficiaryName: String,
)

// A society's linked account changed status (for the secretary's push).
data class PaymentAccountStatusChanged(val societyId: Long, val status: PaymentAccountStatus, val reason: String?)

// Each society's Razorpay Route linked account, set up without the platform: the form creates the account,
// its stakeholder and its Route product with the settlement bank account, one Razorpay call each. Every id is
// saved as soon as it comes back, so a setup that failed halfway resumes from the failed call when the form is
// sent again. Razorpay then reviews it and says how it went through the product.route.* webhooks.
@Service
class PaymentAccountService(
    private val repository: PaymentAccountRepository,
    private val client: RazorpayClient,
    private val settings: SocietySettingsService,
    private val events: ApplicationEventPublisher,
) : RazorpayWebhookHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    fun find(societyId: Long): PaymentAccount? = repository.findBySociety(societyId)

    fun all(): List<PaymentAccount> = repository.findAll().sortedByDescending { it.submittedAt }

    // Residents may pay online: the account is activated and the society switched online payments on.
    fun accepting(societyId: Long): Boolean =
        find(societyId)?.status == PaymentAccountStatus.ACTIVATED &&
            settings.boolean(societyId, SocietySettingKeys.ONLINE_PAYMENTS_ENABLED)

    // The Razorpay account to transfer a society's payments to, when it may take them.
    fun activeAccountId(societyId: Long): String? =
        find(societyId)?.takeIf { it.status == PaymentAccountStatus.ACTIVATED }?.razorpayAccountId

    // Creates the linked account, or resumes / corrects it. Not one transaction: each step is kept as it
    // succeeds. A refusal by Razorpay leaves the account FAILED with Razorpay's reason (answered, not thrown,
    // so the form shows it).
    fun submit(societyId: Long, form: PaymentAccountForm, userId: Long): PaymentAccount {
        val clean = validate(form)
        val existing = repository.findBySociety(societyId)
        if (existing?.status == PaymentAccountStatus.SUSPENDED) {
            throw ConflictException("Online payments are suspended for this society by the platform${existing.reason?.let { ": $it" } ?: ""}")
        }
        var account = repository.save(apply(existing, societyId, clean, userId))

        val request = LinkedAccountRequest(
            referenceId = "society-$societyId",
            email = clean.email,
            phone = clean.phone,
            legalBusinessName = clean.legalName,
            businessType = clean.businessType,
            contactName = clean.contactName,
            pan = clean.pan,
            street1 = clean.street1,
            street2 = clean.street2,
            city = clean.city,
            state = clean.state,
            postalCode = clean.postalCode,
        )
        try {
            val accountId = account.razorpayAccountId
            if (accountId == null) {
                account.razorpayAccountId = client.createLinkedAccount(request)
                account = repository.save(account)
            } else if (existing != null) {
                client.updateLinkedAccount(accountId, request)
            }
            if (account.stakeholderId == null) {
                account.stakeholderId = client.createStakeholder(
                    account.razorpayAccountId!!, StakeholderRequest(clean.contactName, clean.email, clean.phone, clean.signatoryPan),
                )
                account = repository.save(account)
            }
            if (account.productId == null) {
                account.productId = client.requestRouteProduct(account.razorpayAccountId!!).productId
                account = repository.save(account)
            }
            val product = client.updateRouteProduct(
                account.razorpayAccountId!!, account.productId!!, SettlementAccount(clean.accountNumber, clean.ifsc, clean.beneficiaryName),
            )
            account = record(account, product.activationStatus, product.requirements)
        } catch (e: RuntimeException) {
            // Razorpay refused a step, or the platform has no Razorpay keys yet (ConflictException).
            if (e !is RazorpayApiException && e !is ConflictException) throw e
            log.info("Razorpay refused the linked account of society {}: {}", societyId, e.message)
            account.status = PaymentAccountStatus.FAILED
            val field = (e as? RazorpayApiException)?.field
            account.reason = (field?.let { "$it: " } ?: "").plus(e.message).take(500)
            account.updatedAt = Instant.now()
            account = repository.save(account)
            events.publishEvent(PaymentAccountStatusChanged(societyId, account.status, account.reason))
        }
        return account
    }

    // The platform stops (or lets again) a society's online payments.
    @Transactional
    fun suspend(societyId: Long, reason: String, userId: Long): PaymentAccount {
        require(reason.isNotBlank()) { "A reason is required" }
        val account = repository.findBySociety(societyId) ?: throw NoSuchElementException("Society $societyId has no linked account")
        if (account.status == PaymentAccountStatus.SUSPENDED) throw ConflictException("Already suspended")
        account.status = PaymentAccountStatus.SUSPENDED
        account.reason = reason.trim().take(500)
        account.suspendedBy = userId
        account.suspendedAt = Instant.now()
        account.updatedAt = Instant.now()
        events.publishEvent(PaymentAccountStatusChanged(societyId, account.status, account.reason))
        return repository.save(account)
    }

    // Back to ACTIVATED if Razorpay had activated it, otherwise to review (the next webhook settles it).
    @Transactional
    fun resume(societyId: Long): PaymentAccount {
        val account = repository.findBySociety(societyId) ?: throw NoSuchElementException("Society $societyId has no linked account")
        if (account.status != PaymentAccountStatus.SUSPENDED) throw ConflictException("Online payments aren't suspended")
        account.status = if (account.activatedAt != null) PaymentAccountStatus.ACTIVATED else PaymentAccountStatus.UNDER_REVIEW
        account.reason = null
        account.suspendedBy = null
        account.suspendedAt = null
        account.updatedAt = Instant.now()
        events.publishEvent(PaymentAccountStatusChanged(societyId, account.status, null))
        return repository.save(account)
    }

    // product.route.* for one of our linked accounts (found by product id, then account id); null otherwise.
    override fun handle(type: String, event: JsonNode): String? {
        if (!type.startsWith("product.route.")) return null
        val product = event.path("payload").path("merchant_product").path("entity")
        val productId = product.path("id").asString("")
        val accountId = event.path("account_id").asString("").ifEmpty {
            product.path("merchant_id").asString("").takeIf { it.isNotEmpty() }?.let { "acc_$it" } ?: ""
        }
        val account = productId.takeIf { it.isNotEmpty() }?.let(repository::findByProductId)
            ?: accountId.takeIf { it.isNotEmpty() }?.let(repository::findByRazorpayAccountId)
            ?: return null
        if (account.status == PaymentAccountStatus.SUSPENDED) return "suspended by the platform; ignored"
        val status = product.path("activation_status").asString("").ifEmpty { type.removePrefix("product.route.") }
        val updated = record(account, status, HttpRazorpayClient.requirements(product))
        return "society ${updated.societyId}: ${updated.status}"
    }

    // Razorpay's activation status onto ours; told to the secretary when it changes.
    private fun record(account: PaymentAccount, activationStatus: String, requirements: List<String>): PaymentAccount {
        val status = when (activationStatus) {
            "activated" -> PaymentAccountStatus.ACTIVATED
            "needs_clarification" -> PaymentAccountStatus.NEEDS_CLARIFICATION
            "suspended" -> PaymentAccountStatus.SUSPENDED
            "rejected" -> PaymentAccountStatus.FAILED
            else -> PaymentAccountStatus.UNDER_REVIEW
        }
        val changed = status != account.status
        account.status = status
        account.requirements = requirements.joinToString("\n").ifEmpty { null }
        account.reason = when (status) {
            PaymentAccountStatus.FAILED -> "Razorpay rejected the account"
            PaymentAccountStatus.SUSPENDED -> "Suspended by Razorpay"
            else -> null
        }
        if (status == PaymentAccountStatus.ACTIVATED && account.activatedAt == null) account.activatedAt = Instant.now()
        account.updatedAt = Instant.now()
        val saved = repository.save(account)
        if (changed) events.publishEvent(PaymentAccountStatusChanged(saved.societyId, saved.status, saved.reason ?: saved.requirementList.joinToString("; ").ifEmpty { null }))
        return saved
    }

    private fun apply(existing: PaymentAccount?, societyId: Long, f: PaymentAccountForm, userId: Long): PaymentAccount {
        val account = existing ?: PaymentAccount(
            societyId = societyId, legalName = f.legalName, businessType = f.businessType, contactName = f.contactName,
            email = f.email, phone = f.phone, street1 = f.street1, street2 = f.street2, city = f.city, state = f.state,
            postalCode = f.postalCode, panMasked = mask(f.pan), bankLast4 = f.accountNumber.takeLast(4), ifsc = f.ifsc,
            beneficiaryName = f.beneficiaryName, submittedBy = userId,
        )
        if (existing != null) {
            // The email and business type can't change on Razorpay once the account exists.
            account.legalName = f.legalName
            account.contactName = f.contactName
            account.phone = f.phone
            account.street1 = f.street1
            account.street2 = f.street2
            account.city = f.city
            account.state = f.state
            account.postalCode = f.postalCode
            account.panMasked = mask(f.pan)
            account.bankLast4 = f.accountNumber.takeLast(4)
            account.ifsc = f.ifsc
            account.beneficiaryName = f.beneficiaryName
            account.submittedBy = userId
            account.submittedAt = Instant.now()
            account.updatedAt = Instant.now()
        }
        account.status = PaymentAccountStatus.SUBMITTED
        account.reason = null
        return account
    }

    private fun validate(f: PaymentAccountForm): PaymentAccountForm {
        fun text(value: String, what: String, max: Int): String {
            val v = value.trim()
            require(v.isNotEmpty()) { "$what is required" }
            require(v.length <= max) { "$what is at most $max characters" }
            return v
        }
        val pan = f.pan.trim().uppercase()
        require(PAN.matches(pan)) { "The society's PAN looks wrong (10 characters, like AAAAA9999A)" }
        val signatoryPan = f.signatoryPan?.trim()?.uppercase()?.ifEmpty { null }
        require(signatoryPan == null || PAN.matches(signatoryPan)) { "The signatory's PAN looks wrong (10 characters, like AAAAA9999A)" }
        val phone = f.phone.filter(Char::isDigit).takeLast(10)
        require(phone.length == 10) { "The phone number needs 10 digits" }
        val email = f.email.trim().lowercase()
        require(EMAIL.matches(email)) { "The email address looks wrong" }
        val postal = f.postalCode.trim()
        require(Regex("[1-9][0-9]{5}").matches(postal)) { "The PIN code needs 6 digits" }
        val accountNumber = f.accountNumber.filter { !it.isWhitespace() }
        require(Regex("[0-9]{9,18}").matches(accountNumber)) { "The bank account number needs 9 to 18 digits" }
        val ifsc = f.ifsc.trim().uppercase()
        require(Regex("[A-Z]{4}0[A-Z0-9]{6}").matches(ifsc)) { "The IFSC looks wrong (11 characters, like HDFC0001234)" }
        val businessType = f.businessType.trim().lowercase()
        require(businessType in BUSINESS_TYPES) { "The business type is one of ${BUSINESS_TYPES.joinToString()}" }
        return PaymentAccountForm(
            legalName = text(f.legalName, "The legal name", 200),
            businessType = businessType,
            pan = pan,
            contactName = text(f.contactName, "The contact name", 100),
            email = email,
            phone = phone,
            signatoryPan = signatoryPan,
            street1 = text(f.street1, "The address", 200),
            street2 = f.street2?.trim()?.ifEmpty { null }?.take(200),
            city = text(f.city, "The city", 100),
            state = text(f.state, "The state", 100),
            postalCode = postal,
            accountNumber = accountNumber,
            ifsc = ifsc,
            beneficiaryName = text(f.beneficiaryName, "The account holder's name", 120),
        )
    }

    companion object {
        private val PAN = Regex("[A-Z]{5}[0-9]{4}[A-Z]")
        private val EMAIL = Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")

        // Razorpay's business types; a housing society is usually "society".
        val BUSINESS_TYPES = listOf(
            "society", "trust", "ngo", "partnership", "private_limited", "public_limited", "llp",
            "proprietorship", "not_yet_registered", "other",
        )

        fun mask(pan: String) = "******" + pan.takeLast(4)
    }
}
