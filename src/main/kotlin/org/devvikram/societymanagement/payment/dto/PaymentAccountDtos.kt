package org.devvikram.societymanagement.payment.dto

import jakarta.validation.constraints.NotBlank
import org.devvikram.societymanagement.payment.model.PaymentAccount
import org.devvikram.societymanagement.payment.model.PaymentAccountStatus
import org.devvikram.societymanagement.payment.service.PaymentAccountForm
import java.time.Instant

data class PaymentAccountRequest(
    @field:NotBlank val legalName: String?,
    val businessType: String? = "society",
    @field:NotBlank val pan: String?,
    @field:NotBlank val contactName: String?,
    @field:NotBlank val email: String?,
    @field:NotBlank val phone: String?,
    val signatoryPan: String? = null,
    @field:NotBlank val street1: String?,
    val street2: String? = null,
    @field:NotBlank val city: String?,
    @field:NotBlank val state: String?,
    @field:NotBlank val postalCode: String?,
    @field:NotBlank val accountNumber: String?,
    @field:NotBlank val ifsc: String?,
    @field:NotBlank val beneficiaryName: String?,
) {
    fun toForm() = PaymentAccountForm(
        legalName = legalName!!, businessType = businessType ?: "society", pan = pan!!, contactName = contactName!!,
        email = email!!, phone = phone!!, signatoryPan = signatoryPan, street1 = street1!!, street2 = street2,
        city = city!!, state = state!!, postalCode = postalCode!!, accountNumber = accountNumber!!, ifsc = ifsc!!,
        beneficiaryName = beneficiaryName!!,
    )
}

data class SuspendRequest(@field:NotBlank val reason: String?)

// The society's online payments: whether set up (status null: never), what Razorpay still needs, and whether
// residents can pay now. Only masked details; the Razorpay id is for the platform.
data class PaymentAccountResponse(
    val societyId: Long,
    val societyName: String?,
    val status: PaymentAccountStatus?,
    val reason: String?,
    val requirements: List<String>,
    val legalName: String?,
    val businessType: String?,
    val contactName: String?,
    val email: String?,
    val phone: String?,
    val street1: String?,
    val street2: String?,
    val city: String?,
    val state: String?,
    val postalCode: String?,
    val panMasked: String?,
    val bankLast4: String?,
    val ifsc: String?,
    val beneficiaryName: String?,
    val razorpayAccountId: String?,
    val submittedAt: Instant?,
    val activatedAt: Instant?,
    val suspendedAt: Instant?,
    // The society's "Residents can pay online" setting.
    val enabled: Boolean,
    // Activated and enabled: residents see "Pay online".
    val accepting: Boolean,
) {
    companion object {
        fun from(societyId: Long, a: PaymentAccount?, enabled: Boolean, platform: Boolean, societyName: String? = null) = PaymentAccountResponse(
            societyId = societyId,
            societyName = societyName,
            status = a?.status,
            reason = a?.reason,
            requirements = a?.requirementList.orEmpty(),
            legalName = a?.legalName,
            businessType = a?.businessType,
            contactName = a?.contactName,
            email = a?.email,
            phone = a?.phone,
            street1 = a?.street1,
            street2 = a?.street2,
            city = a?.city,
            state = a?.state,
            postalCode = a?.postalCode,
            panMasked = a?.panMasked,
            bankLast4 = a?.bankLast4,
            ifsc = a?.ifsc,
            beneficiaryName = a?.beneficiaryName,
            razorpayAccountId = a?.razorpayAccountId?.takeIf { platform },
            submittedAt = a?.submittedAt,
            activatedAt = a?.activatedAt,
            suspendedAt = a?.suspendedAt,
            enabled = enabled,
            accepting = enabled && a?.status == PaymentAccountStatus.ACTIVATED,
        )
    }
}
