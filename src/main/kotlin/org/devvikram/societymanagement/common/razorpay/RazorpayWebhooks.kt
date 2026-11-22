package org.devvikram.societymanagement.common.razorpay

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.slf4j.LoggerFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.Instant

// A webhook delivery with a valid signature, kept once per event id.
@Entity
@Table(name = "razorpay_webhook_event")
class RazorpayWebhookEvent(
    @Column(name = "event_id", nullable = false) var eventId: String,
    @Column(nullable = false) var type: String,
    @Column(nullable = false) var payload: String,
    @Column(name = "received_at", nullable = false) var receivedAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    var outcome: String? = null

    @Column(name = "processed_at")
    var processedAt: Instant? = null
}

interface RazorpayWebhookEventRepository {
    fun save(event: RazorpayWebhookEvent): RazorpayWebhookEvent
    fun existsByEventId(eventId: String): Boolean
}

interface RazorpayWebhookEventJpaRepository : JpaRepository<RazorpayWebhookEvent, Long> {
    fun existsByEventId(eventId: String): Boolean
}

@Repository
class RazorpayWebhookEventRepositoryImpl(private val jpa: RazorpayWebhookEventJpaRepository) : RazorpayWebhookEventRepository {
    override fun save(event: RazorpayWebhookEvent): RazorpayWebhookEvent = jpa.saveAndFlush(event)
    override fun existsByEventId(eventId: String): Boolean = jpa.existsByEventId(eventId)
}

// One module's share of Razorpay's events: platform invoices (subscription) and residents' payments and
// linked accounts (payment). Answers what was done, or null when the event isn't this module's (an order
// or account it doesn't know), so the next handler gets it.
interface RazorpayWebhookHandler {
    fun handle(type: String, event: JsonNode): String?
}

// Razorpay's single webhook for the platform's account: refused unless signed with the webhook secret;
// each event handled once (by its id) and kept with what was done.
@Service
class RazorpayWebhookService(
    private val settings: RazorpaySettings,
    private val repository: RazorpayWebhookEventRepository,
    private val handlers: List<RazorpayWebhookHandler>,
    private val jsonMapper: JsonMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun receive(body: String, signature: String?, eventIdHeader: String?): String {
        require(settings.webhookSignatureValid(body, signature)) { "Invalid webhook signature" }
        val eventId = eventIdHeader?.trim()?.ifEmpty { null } ?: sha256(body)
        if (repository.existsByEventId(eventId)) return "duplicate"
        val root = jsonMapper.readTree(body)
        val type = root.path("event").asString("")
        val event = repository.save(RazorpayWebhookEvent(eventId, type.ifEmpty { "unknown" }, body))
        val outcome = try {
            handlers.firstNotNullOfOrNull { it.handle(type, root) } ?: "ignored"
        } catch (e: RuntimeException) {
            log.warn("Razorpay webhook {} ({}) failed", eventId, type, e)
            "error: ${e.message}"
        }
        event.outcome = outcome.take(500)
        event.processedAt = Instant.now()
        repository.save(event)
        return outcome
    }

    private fun sha256(body: String): String =
        MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
}

// Public (Razorpay calls it) and trusted only through its signature: 400 on a bad signature; otherwise 200
// with what was done, so Razorpay stops retrying.
@RestController
class RazorpayWebhookController(private val webhooks: RazorpayWebhookService) {
    @PostMapping("/api/webhooks/razorpay")
    fun webhook(
        @RequestBody body: String,
        @RequestHeader("X-Razorpay-Signature", required = false) signature: String?,
        @RequestHeader("X-Razorpay-Event-Id", required = false) eventId: String?,
    ): Map<String, String> = mapOf("outcome" to webhooks.receive(body, signature, eventId))
}
