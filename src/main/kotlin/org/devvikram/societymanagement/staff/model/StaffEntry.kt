package org.devvikram.societymanagement.staff.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

// One visit through the gate: in, and later out (by a guard, or by the end-of-day job).
@Entity
@Table(name = "staff_entry")
class StaffEntry(
    @Column(name = "staff_id", nullable = false)
    var staffId: Long,

    @Column(name = "society_id", nullable = false)
    var societyId: Long,

    @Column(name = "in_at", nullable = false)
    var inAt: Instant,

    @Column(name = "in_by", nullable = false)
    var inBy: Long,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "out_at")
    var outAt: Instant? = null

    @Column(name = "out_by")
    var outBy: Long? = null

    @Column(name = "auto_checkout", nullable = false)
    var autoCheckout: Boolean = false

    val open: Boolean get() = outAt == null
}
