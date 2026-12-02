package org.devvikram.societymanagement.catalog.repository

import org.devvikram.societymanagement.catalog.model.AppModule
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface AppModuleRepository {
    // In display order: by category, then sort order.
    fun findAll(): List<AppModule>
    fun findByCode(code: String): AppModule?
    fun findByNumber(number: Short): AppModule?
    fun findByPermissionPrefix(prefix: String): AppModule?
    fun save(module: AppModule): AppModule
}

interface AppModuleJpaRepository : JpaRepository<AppModule, Short> {
    fun findAllByOrderBySortOrderAscIdAsc(): List<AppModule>
    fun findByCode(code: String): AppModule?
    fun findByNumber(number: Short): AppModule?
    fun findByPermissionPrefix(prefix: String): AppModule?
}

@Repository
class AppModuleRepositoryImpl(private val jpa: AppModuleJpaRepository) : AppModuleRepository {
    override fun findAll(): List<AppModule> =
        jpa.findAllByOrderBySortOrderAscIdAsc().sortedBy { it.category.ordinal }

    override fun findByCode(code: String): AppModule? = jpa.findByCode(code)

    override fun findByNumber(number: Short): AppModule? = jpa.findByNumber(number)

    override fun findByPermissionPrefix(prefix: String): AppModule? = jpa.findByPermissionPrefix(prefix)

    override fun save(module: AppModule): AppModule = jpa.saveAndFlush(module)
}
