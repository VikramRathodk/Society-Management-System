package org.devvikram.societymanagement.maintenance.model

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

// Decides the income ledger the charge credits.
enum class FlatChargeKind { PARKING_FINE, VISITOR_OVERSTAY, OTHER }

// PENDING waits for the flat's next bill; BILLED is on one (back to PENDING if that cycle is cancelled).
enum class FlatChargeStatus { PENDING, BILLED, CANCELLED }

// A one-off amount a flat owes, added as a line to its next maintenance bill.
@Entity
@Table(name = "maintenance_flat_charge")
class FlatCharge(
    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "flat_id", nullable = false)
    var flatId: Long,

    @Column(nullable = false)
    var description: String,

    @Column(nullable = false, precision = 12, scale = 2)
    var amount: BigDecimal,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var kind: FlatChargeKind,

    // The module that raised it (e.g. PARKING) and its record; null for one added by hand.
    var source: String?,

    @Column(name = "source_id")
    var sourceId: Long?,

    @Column(name = "created_by")
    var createdBy: Long?,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: FlatChargeStatus = FlatChargeStatus.PENDING

    @Column(name = "bill_id")
    var billId: Long? = null

    @Column(name = "cancelled_by")
    var cancelledBy: Long? = null

    @Column(name = "cancelled_at")
    var cancelledAt: Instant? = null

    @Column(name = "cancel_reason")
    var cancelReason: String? = null
}
