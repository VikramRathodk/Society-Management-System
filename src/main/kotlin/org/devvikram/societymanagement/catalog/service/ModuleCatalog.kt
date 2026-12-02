package org.devvikram.societymanagement.catalog.service

import org.devvikram.societymanagement.catalog.model.AppModule
import org.devvikram.societymanagement.catalog.model.ModuleCategory
import org.devvikram.societymanagement.catalog.model.ModuleStatus
import org.devvikram.societymanagement.catalog.repository.AppModuleRepository
import org.devvikram.societymanagement.common.exception.ConflictException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

// A module as the rest of the backend sees it: a plain snapshot, safe to keep in memory.
data class ModuleInfo(
    val code: String,
    val name: String,
    val paid: Boolean,
    val permissionPrefix: String?,
)

// What the super admin edits. The code is fixed once created (plans and permissions refer to it).
data class ModuleInput(
    val name: String,
    val category: ModuleCategory,
    val status: ModuleStatus,
    val paid: Boolean,
    val permissionPrefix: String?,
    val description: String?,
    val sortOrder: Int,
)

// Published (inside the transaction) when a paid module becomes core: plans stop listing it, since every
// plan now includes it (the subscription module listens).
data class ModuleBecameCore(val code: String)

// The module catalog (app_module), kept in memory: the subscription gate asks about every permission check.
// The super admin's Modules page edits it; each change refreshes the copy.
@Service
class ModuleCatalog(
    private val repository: AppModuleRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Volatile private var snapshot: Snapshot? = null

    private class Snapshot(modules: List<ModuleInfo>) {
        val all = modules
        val byCode = modules.associateBy { it.code }
        val paidByPrefix = modules.filter { it.paid && it.permissionPrefix != null }.associateBy { it.permissionPrefix!! }
    }

    private fun snapshot(): Snapshot =
        snapshot ?: Snapshot(repository.findAll().map(::info)).also { snapshot = it }

    // Every module, in display order (entities, for the API).
    fun modules(): List<AppModule> = repository.findAll()

    fun byCode(code: String): ModuleInfo? = snapshot().byCode[code]

    // The paid module a permission belongs to (MAINTENANCE.BILL.VIEW → Maintenance billing); null for core.
    fun paidModuleOf(permission: String): ModuleInfo? = snapshot().paidByPrefix[permission.substringBefore('.')]

    // The codes of every paid module, which plans choose from.
    fun paidCodes(): Set<String> = snapshot().all.filter { it.paid }.map { it.code }.toSet()

    // A module that isn't built yet (a roadmap entry); it can be made paid and given to plans once it is.
    @Transactional
    fun create(number: Int, code: String, input: ModuleInput): AppModule {
        val clean = code.trim().uppercase()
        require(CODE.matches(clean)) { "A code is capital letters, digits and _ (e.g. AMENITY_BOOKING), up to 30" }
        require(number in 1..Short.MAX_VALUE) { "The number must be positive" }
        if (repository.findByCode(clean) != null) throw ConflictException("There is already a module $clean")
        if (repository.findByNumber(number.toShort()) != null) throw ConflictException("Module number $number is taken")
        val module = AppModule(
            number = number.toShort(),
            code = clean,
            name = "",
            category = input.category,
            status = input.status,
        )
        apply(module, input)
        return save(module)
    }

    @Transactional
    fun update(code: String, input: ModuleInput): AppModule {
        val module = repository.findByCode(code) ?: throw NoSuchElementException("Module $code not found")
        val wasPaid = module.paid
        apply(module, input)
        val saved = save(module)
        if (wasPaid && !saved.paid) events.publishEvent(ModuleBecameCore(saved.code))
        return saved
    }

    private fun apply(module: AppModule, input: ModuleInput) {
        val name = input.name.trim()
        require(name.isNotEmpty() && name.length <= 80) { "Give the module a name (up to 80 characters)" }
        val prefix = input.permissionPrefix?.trim()?.uppercase()?.ifEmpty { null }
        require(prefix == null || PREFIX.matches(prefix)) { "A permission prefix is capital letters and _ (e.g. MAINTENANCE)" }
        // Without a prefix the plan check can't tell which permissions are the module's, so nothing is limited.
        require(!input.paid || prefix != null) { "A paid module needs its permission prefix, so plans can limit it" }
        if (prefix != null) {
            repository.findByPermissionPrefix(prefix)?.takeIf { it.code != module.code }?.let {
                throw ConflictException("${it.name} already uses the permission prefix $prefix")
            }
        }
        module.name = name
        module.category = input.category
        module.status = input.status
        module.paid = input.paid
        module.permissionPrefix = prefix
        module.description = input.description?.trim()?.ifEmpty { null }?.take(500)
        module.sortOrder = input.sortOrder.coerceIn(0, Short.MAX_VALUE.toInt()).toShort()
    }

    private fun save(module: AppModule): AppModule {
        module.updatedAt = clock.instant()
        return repository.save(module).also { refresh() }
    }

    // After the catalog changes.
    fun refresh() {
        snapshot = null
    }

    private fun info(m: AppModule) = ModuleInfo(m.code, m.name, m.paid, m.permissionPrefix)

    private companion object {
        val CODE = Regex("^[A-Z][A-Z0-9_]{1,29}$")
        val PREFIX = Regex("^[A-Z][A-Z_]{1,29}$")
    }
}
