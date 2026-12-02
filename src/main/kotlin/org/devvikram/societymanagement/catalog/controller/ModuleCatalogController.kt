package org.devvikram.societymanagement.catalog.controller

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.catalog.model.AppModule
import org.devvikram.societymanagement.catalog.model.ModuleCategory
import org.devvikram.societymanagement.catalog.model.ModuleStatus
import org.devvikram.societymanagement.catalog.service.ModuleCatalog
import org.devvikram.societymanagement.catalog.service.ModuleInput
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class ModuleResponse(
    val number: Int,
    val code: String,
    val name: String,
    val category: ModuleCategory,
    val categoryLabel: String,
    val status: ModuleStatus,
    val paid: Boolean,
    val description: String?,
    // For the super admin's Modules page; null for everyone else.
    val permissionPrefix: String?,
    val sortOrder: Int?,
    val updatedAt: Instant?,
) {
    companion object {
        fun from(m: AppModule, platform: Boolean) = ModuleResponse(
            number = m.number.toInt(),
            code = m.code,
            name = m.name,
            category = m.category,
            categoryLabel = m.category.label,
            status = m.status,
            paid = m.paid,
            description = m.description,
            permissionPrefix = if (platform) m.permissionPrefix else null,
            sortOrder = if (platform) m.sortOrder.toInt() else null,
            updatedAt = if (platform) m.updatedAt else null,
        )
    }
}

data class ModuleRequest(
    @field:NotBlank @field:Size(max = 80) val name: String,
    @field:NotNull val category: ModuleCategory?,
    @field:NotNull val status: ModuleStatus?,
    val paid: Boolean = false,
    @field:Size(max = 30) val permissionPrefix: String? = null,
    @field:Size(max = 500) val description: String? = null,
    val sortOrder: Int = 0,
) {
    fun toInput() = ModuleInput(name, category!!, status!!, paid, permissionPrefix, description, sortOrder)
}

data class NewModuleRequest(
    @field:Positive val number: Int,
    @field:NotBlank @field:Size(max = 30) val code: String,
    @field:NotNull @field:Valid val module: ModuleRequest?,
)

// The module catalog. Reading: anyone signed in, or anyone at all through /api/public/modules (the landing
// page's pricing).
// Changing: the platform (PLATFORM.BILLING.UPDATE, since what is paid decides what plans sell). Which plans
// include a module is set in the subscription module: PUT /api/platform/modules/{code}/plans.
@RestController
class ModuleCatalogController(
    private val catalog: ModuleCatalog,
    private val accessService: AccessService,
) {
    @GetMapping("/api/modules")
    fun modules(): List<ModuleResponse> {
        val platform = accessService.current().canOnPlatform(Permissions.PLATFORM_BILLING_VIEW)
        return catalog.modules().map { ModuleResponse.from(it, platform) }
    }

    // Public (the landing page's pricing cards and comparison): names and what is paid, nothing internal.
    @GetMapping("/api/public/modules")
    fun publicModules(): List<ModuleResponse> = catalog.modules().map { ModuleResponse.from(it, platform = false) }

    @PostMapping("/api/platform/modules")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: NewModuleRequest): ModuleResponse {
        accessService.current().requireOnPlatform(Permissions.PLATFORM_BILLING_UPDATE)
        return ModuleResponse.from(catalog.create(request.number, request.code, request.module!!.toInput()), platform = true)
    }

    @PutMapping("/api/platform/modules/{code}")
    fun update(@PathVariable code: String, @Valid @RequestBody request: ModuleRequest): ModuleResponse {
        accessService.current().requireOnPlatform(Permissions.PLATFORM_BILLING_UPDATE)
        return ModuleResponse.from(catalog.update(code, request.toInput()), platform = true)
    }
}
