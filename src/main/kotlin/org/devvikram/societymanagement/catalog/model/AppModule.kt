package org.devvikram.societymanagement.catalog.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

// The groups modules are shown in (the web sidebar's headings, docs/MODULES.md).
enum class ModuleCategory(val label: String) {
    FOUNDATION("Foundation"),
    SOCIETY_SETUP("Society setup"),
    GATE_SECURITY("Gate & security"),
    COMMUNITY("Community"),
    MONEY("Money"),
    FACILITIES_OPERATIONS("Facilities & operations"),
    INSIGHTS("Insights"),
    PLATFORM("Platform"),
}

enum class ModuleStatus { BUILT, PARTIAL, NOT_STARTED }

// One of the product's modules (V52). Paid modules work only when the society's plan includes them
// (plan_module); core ones are in every plan.
@Entity
@Table(name = "app_module")
class AppModule(
    @Column(nullable = false, unique = true)
    var number: Short,

    // Also what plans list (plan_module.module_code), e.g. MAINTENANCE.
    @Column(nullable = false, unique = true, length = 30)
    var code: String,

    @Column(nullable = false, length = 80)
    var name: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var category: ModuleCategory,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ModuleStatus,

    // The backend package; null until the module is built.
    @Column(name = "package_name", length = 40)
    var packageName: String? = null,

    @Column(nullable = false)
    var paid: Boolean = false,

    // The first part of the module's permission codes (MAINTENANCE.BILL.VIEW → MAINTENANCE), so a permission
    // can be traced to its module. Set for the paid modules, which the subscription gate needs.
    @Column(name = "permission_prefix", unique = true, length = 30)
    var permissionPrefix: String? = null,

    @Column(length = 500)
    var description: String? = null,

    @Column(name = "sort_order", nullable = false)
    var sortOrder: Short = 0,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Short? = null

    @Column(name = "updated_at")
    var updatedAt: Instant? = null
}
