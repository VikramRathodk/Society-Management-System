package org.devvikram.societymanagement.common.razorpay

import jakarta.annotation.PostConstruct
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// The platform's Razorpay keys (deployment settings: RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET,
// RAZORPAY_WEBHOOK_SECRET), shared by platform invoices (subscription) and residents' online payments
// (payment, through Route). Test keys in dev; with `app.razorpay.mode=live` the backend refuses to start
// without all three.
@Component
class RazorpaySettings(
    @Value("\${app.razorpay.key-id:}") keyId: String,
    @Value("\${app.razorpay.key-secret:}") keySecret: String,
    @Value("\${app.razorpay.webhook-secret:}") webhookSecret: String,
    @Value("\${app.razorpay.mode:test}") val mode: String,
    // The business profile Route linked accounts are created with (confirm with Razorpay for housing
    // societies).
    @Value("\${app.razorpay.route.category:housing}") val routeCategory: String,
    @Value("\${app.razorpay.route.subcategory:facility_management}") val routeSubcategory: String,
) {
    val keyId = keyId.trim()
    val keySecret = keySecret.trim()
    val webhookSecret = webhookSecret.trim()

    // Orders, checkout and the account API need the key pair; the webhook its own secret.
    val configured: Boolean get() = keyId.isNotEmpty() && keySecret.isNotEmpty()

    @PostConstruct
    fun validate() {
        if (mode == "live") {
            check(configured && webhookSecret.isNotEmpty()) {
                "app.razorpay.mode=live needs RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET and RAZORPAY_WEBHOOK_SECRET"
            }
            check(keyId.startsWith("rzp_live_")) { "app.razorpay.mode=live needs a live key (rzp_live_…)" }
        } else if (configured) {
            LoggerFactory.getLogger(javaClass).info("Razorpay in test mode with key {}", keyId)
        }
    }

    // Razorpay's signatures: hex HMAC-SHA256. Checkout signs "orderId|paymentId" with the key secret; a
    // webhook signs its raw body with the webhook secret.
    fun checkoutSignatureValid(orderId: String, paymentId: String, signature: String): Boolean =
        keySecret.isNotEmpty() && same(hmac(keySecret, "$orderId|$paymentId"), signature)

    fun webhookSignatureValid(body: String, signature: String?): Boolean =
        webhookSecret.isNotEmpty() && signature != null && same(hmac(webhookSecret, body), signature)

    companion object {
        fun hmac(secret: String, data: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
            return mac.doFinal(data.toByteArray()).joinToString("") { "%02x".format(it) }
        }

        // Constant time, so a forger learns nothing from how long a refusal takes.
        private fun same(expected: String, given: String) = MessageDigest.isEqual(expected.toByteArray(), given.trim().lowercase().toByteArray())
    }
}
