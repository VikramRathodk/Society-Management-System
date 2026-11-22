package org.devvikram.societymanagement.payment.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

// SUBMITTED: the Razorpay calls are under way (or one failed and the form wasn't resubmitted yet: FAILED);
// UNDER_REVIEW → ACTIVATED, or NEEDS_CLARIFICATION (the secretary corrects and resubmits), as Razorpay's
// product.route.* webhooks say. SUSPENDED: by the platform (or Razorpay); no new online payments.
enum class PaymentAccountStatus { SUBMITTED, UNDER_REVIEW, NEEDS_CLARIFICATION, ACTIVATED, FAILED, SUSPENDED }

// A society's Razorpay Route linked account: where its residents' online payments are transferred to.
// The bank account number and PAN are never kept, only enough to recognise them.
@Entity
@Table(name = "payment_linked_account")
class PaymentAccount(
    @Column(name = "society_id", nullable = false) var societyId: Long,
    @Column(name = "legal_name", nullable = false) var legalName: String,
    @Column(name = "business_type", nullable = false) var businessType: String,
    @Column(name = "contact_name", nullable = false) var contactName: String,
    @Column(nullable = false) var email: String,
    @Column(nullable = false) var phone: String,
    @Column(nullable = false) var street1: String,
    var street2: String?,
    @Column(nullable = false) var city: String,
    @Column(nullable = false) var state: String,
    @Column(name = "postal_code", nullable = false) var postalCode: String,
    @Column(name = "pan_masked", nullable = false) var panMasked: String,
    @Column(name = "bank_last4", nullable = false) var bankLast4: String,
    @Column(nullable = false) var ifsc: String,
    @Column(name = "beneficiary_name", nullable = false) var beneficiaryName: String,
    @Column(name = "submitted_by", nullable = false) var submittedBy: Long,
    @Column(name = "submitted_at", nullable = false) var submittedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "razorpay_account_id")
    var razorpayAccountId: String? = null

    @Column(name = "stakeholder_id")
    var stakeholderId: String? = null

    @Column(name = "product_id")
    var productId: String? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: PaymentAccountStatus = PaymentAccountStatus.SUBMITTED

    var reason: String? = null

    // One per line.
    var requirements: String? = null

    @Column(name = "activated_at")
    var activatedAt: Instant? = null

    @Column(name = "suspended_by")
    var suspendedBy: Long? = null

    @Column(name = "suspended_at")
    var suspendedAt: Instant? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null

    val requirementList: List<String> get() = requirements?.lines()?.filter { it.isNotBlank() }.orEmpty()
}
