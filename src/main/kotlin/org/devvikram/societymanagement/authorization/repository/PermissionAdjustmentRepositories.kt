package org.devvikram.societymanagement.authorization.repository

import org.devvikram.societymanagement.authorization.model.PermissionChangeLog
import org.devvikram.societymanagement.authorization.model.SocietyRolePermission
import org.devvikram.societymanagement.authorization.model.UserPermissionOverride
import org.springframework.data.jpa.repository.JpaRepository

interface SocietyRolePermissionJpaRepository : JpaRepository<SocietyRolePermission, Long> {
    fun findBySocietyId(societyId: Long): List<SocietyRolePermission>
    fun findBySocietyIdAndRoleCode(societyId: Long, roleCode: String): List<SocietyRolePermission>
}

interface UserPermissionOverrideJpaRepository : JpaRepository<UserPermissionOverride, Long> {
    fun findByUserId(userId: Long): List<UserPermissionOverride>
    fun findBySocietyIdAndUserId(societyId: Long, userId: Long): List<UserPermissionOverride>
}

interface PermissionChangeLogJpaRepository : JpaRepository<PermissionChangeLog, Long> {
    fun findBySocietyIdOrderByChangedAtDescIdDesc(societyId: Long): List<PermissionChangeLog>
}
