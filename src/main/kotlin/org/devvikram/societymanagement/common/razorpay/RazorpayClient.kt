package org.devvikram.societymanagement.common.razorpay

import org.devvikram.societymanagement.common.exception.ConflictException
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// Razorpay refused a call (4xx/5xx), with its own description of why.
class RazorpayApiException(message: String, val field: String? = null) : RuntimeException(message)

// A Route linked account: the society's own Razorpay account that payments are transferred to.
data class LinkedAccountRequest(
    // Ours, so Razorpay refuses a second account for the same society.
    val referenceId: String,
    val email: String,
    val phone: String,
    val legalBusinessName: String,
    val businessType: String,
    val contactName: String,
    val pan: String,
    val street1: String,
    val street2: String?,
    val city: String,
    val state: String,
    val postalCode: String,
)

data class StakeholderRequest(val name: String, val email: String, val phone: String, val pan: String?)

data class SettlementAccount(val accountNumber: String, val ifsc: String, val beneficiaryName: String)

// What Razorpay says about the Route product of a linked account: its activation status
// (requested, needs_clarification, under_review, activated, suspended, rejected …) and, when it needs more,
// what to fix.
data class RouteProductStatus(val productId: String, val activationStatus: String, val requirements: List<String>)

// A payment as Razorpay has it: amounts in paise; fee and tax (GST on the fee) once captured.
data class GatewayPayment(val id: String, val orderId: String?, val status: String, val amount: Long, val fee: Long?, val tax: Long?)

// Razorpay's API, as far as the platform needs it. A port so tests use a fake; the account calls have
// defaults so a fake for platform invoices only needs `createOrder`.
interface RazorpayClient {
    // Answers Razorpay's order id.
    fun createOrder(amountPaise: Long, receipt: String, notes: Map<String, String>): String

    // Route linked-account onboarding (v2 accounts API), one call per step; each answers Razorpay's id.
    fun createLinkedAccount(request: LinkedAccountRequest): String = unsupported()
    // Corrections after Razorpay asked for them (the email and business type can't change).
    fun updateLinkedAccount(accountId: String, request: LinkedAccountRequest): Unit = unsupported()
    fun createStakeholder(accountId: String, request: StakeholderRequest): String = unsupported()
    fun requestRouteProduct(accountId: String): RouteProductStatus = unsupported()
    fun updateRouteProduct(accountId: String, productId: String, settlement: SettlementAccount): RouteProductStatus = unsupported()

    // Residents' online payments: a payment's fee, and moving part of a captured payment to a linked
    // account (answers the transfer id).
    fun fetchPayment(paymentId: String): GatewayPayment = unsupported()
    fun createTransfer(paymentId: String, accountId: String, amountPaise: Long, notes: Map<String, String>): String = unsupported()
    // Refunds part or all of a captured payment; `reverseTransfers` also takes back what was transferred from
    // it to linked accounts. Answers the refund id.
    fun refund(paymentId: String, amountPaise: Long, reverseTransfers: Boolean, notes: Map<String, String>): String = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException("Not supported by this Razorpay client")
}

@Component
class HttpRazorpayClient(
    private val settings: RazorpaySettings,
    private val jsonMapper: JsonMapper,
    builder: RestClient.Builder,
) : RazorpayClient {
    private val rest = builder.baseUrl("https://api.razorpay.com").build()

    override fun createOrder(amountPaise: Long, receipt: String, notes: Map<String, String>): String {
        if (!settings.configured) throw ConflictException("Online payment isn't set up yet. Pay by bank transfer or UPI and tell the platform.")
        val response = call("POST", "/v1/orders", mapOf("amount" to amountPaise, "currency" to "INR", "receipt" to receipt.take(40), "notes" to notes))
        return response.path("id").asString("").ifEmpty { throw IllegalStateException("Razorpay answered without an order id") }
    }

    override fun createLinkedAccount(request: LinkedAccountRequest): String {
        val body = mapOf(
            "email" to request.email,
            "type" to "route",
            "reference_id" to request.referenceId,
            "business_type" to request.businessType,
        ) + accountDetails(request)
        return id(call("POST", "/v2/accounts", body), "account")
    }

    override fun updateLinkedAccount(accountId: String, request: LinkedAccountRequest) {
        call("PATCH", "/v2/accounts/$accountId", accountDetails(request))
    }

    private fun accountDetails(request: LinkedAccountRequest): Map<String, Any> =
        mapOf(
            "phone" to request.phone,
            "legal_business_name" to request.legalBusinessName,
            "contact_name" to request.contactName,
            "profile" to mapOf(
                "category" to settings.routeCategory,
                "subcategory" to settings.routeSubcategory,
                "addresses" to mapOf(
                    "registered" to listOfNotNull(
                        "street1" to request.street1,
                        request.street2?.let { "street2" to it },
                        "city" to request.city,
                        "state" to request.state.uppercase(),
                        "postal_code" to request.postalCode,
                        "country" to "IN",
                    ).toMap()
                ),
            ),
            "legal_info" to mapOf("pan" to request.pan),
        )

    override fun createStakeholder(accountId: String, request: StakeholderRequest): String {
        val body = buildMap<String, Any> {
            put("name", request.name)
            put("email", request.email)
            put("phone", mapOf("primary" to request.phone))
            request.pan?.let { put("kyc", mapOf("pan" to it)) }
        }
        return id(call("POST", "/v2/accounts/$accountId/stakeholders", body), "stakeholder")
    }

    override fun requestRouteProduct(accountId: String): RouteProductStatus =
        product(call("POST", "/v2/accounts/$accountId/products", mapOf("product_name" to "route", "tnc_accepted" to true)))

    override fun updateRouteProduct(accountId: String, productId: String, settlement: SettlementAccount): RouteProductStatus {
        val body = mapOf(
            "settlements" to mapOf(
                "account_number" to settlement.accountNumber,
                "ifsc_code" to settlement.ifsc,
                "beneficiary_name" to settlement.beneficiaryName,
            ),
            "tnc_accepted" to true,
        )
        return product(call("PATCH", "/v2/accounts/$accountId/products/$productId", body))
    }

    override fun fetchPayment(paymentId: String): GatewayPayment = payment(call("GET", "/v1/payments/$paymentId", null))

    override fun createTransfer(paymentId: String, accountId: String, amountPaise: Long, notes: Map<String, String>): String {
        val body = mapOf(
            "transfers" to listOf(
                mapOf("account" to accountId, "amount" to amountPaise, "currency" to "INR", "notes" to notes, "on_hold" to false)
            )
        )
        val items = call("POST", "/v1/payments/$paymentId/transfers", body).path("items")
        val first = if (items.size() > 0) items.get(0).path("id").asString("") else ""
        return first.ifEmpty { throw IllegalStateException("Razorpay answered without a transfer id") }
    }

    override fun refund(paymentId: String, amountPaise: Long, reverseTransfers: Boolean, notes: Map<String, String>): String {
        val body = buildMap<String, Any> {
            put("amount", amountPaise)
            put("notes", notes)
            if (reverseTransfers) put("reverse_all", 1)
        }
        return id(call("POST", "/v1/payments/$paymentId/refund", body), "refund")
    }

    private fun call(method: String, path: String, body: Any?): JsonNode {
        if (!settings.configured) throw ConflictException("Razorpay isn't set up on the platform yet. Ask the platform to add its Razorpay keys.")
        val spec = rest.method(org.springframework.http.HttpMethod.valueOf(method))
            .uri(path)
            .headers { it.setBasicAuth(settings.keyId, settings.keySecret) }
        if (body != null) spec.contentType(MediaType.APPLICATION_JSON).body(body)
        val text = spec
            .retrieve()
            .onStatus(HttpStatusCode::isError) { _, response ->
                val error = runCatching { jsonMapper.readTree(response.body.readAllBytes()).path("error") }.getOrNull()
                val description = error?.path("description")?.asString("")?.ifEmpty { null } ?: "Razorpay answered ${response.statusCode.value()}"
                throw RazorpayApiException(description, error?.path("field")?.asString("")?.ifEmpty { null })
            }
            .body(String::class.java)
        return jsonMapper.readTree(text ?: "{}")
    }

    private fun id(node: JsonNode, what: String): String =
        node.path("id").asString("").ifEmpty { throw IllegalStateException("Razorpay answered without a $what id") }

    private fun product(node: JsonNode) = RouteProductStatus(
        productId = id(node, "product"),
        activationStatus = node.path("activation_status").asString(""),
        requirements = requirements(node),
    )

    companion object {
        // A payment entity (the API's, or a webhook's payload.payment.entity).
        fun payment(node: JsonNode) = GatewayPayment(
            id = node.path("id").asString(""),
            orderId = node.path("order_id").asString("").ifEmpty { null },
            status = node.path("status").asString(""),
            amount = node.path("amount").asLong(0),
            fee = node.path("fee").takeIf { it.isNumber }?.asLong(),
            tax = node.path("tax").takeIf { it.isNumber }?.asLong(),
        )

        // "settlements.account_number: document_not_valid" for each open requirement.
        fun requirements(node: JsonNode): List<String> {
            val list = node.path("requirements")
            return (0 until list.size()).map { i ->
                val r = list.get(i)
                listOf(r.path("field_reference").asString(""), r.path("reason_code").asString(""))
                    .filter { it.isNotEmpty() }.joinToString(": ")
            }.filter { it.isNotEmpty() }
        }
    }
}
