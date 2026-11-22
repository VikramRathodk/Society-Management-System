package org.devvikram.societymanagement.authorization.service

import org.devvikram.societymanagement.authorization.Access
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.authorization.model.PermissionEffect
import org.devvikram.societymanagement.authorization.model.PermissionPreset
import org.devvikram.societymanagement.authorization.model.PresetItem
import org.devvikram.societymanagement.authorization.repository.PermissionPresetJpaRepository
import org.devvikram.societymanagement.common.exception.ConflictException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class PresetInput(
    val name: String,
    val description: String? = null,
    val grant: Set<String> = emptySet(),
    val revoke: Set<String> = emptySet(),
)

data class PresetView(
    val id: Long,
    val societyId: Long,
    val name: String,
    val description: String?,
    val grant: Set<String>,
    val revoke: Set<String>,
    val createdBy: Long?,
)

// A society's named sets of person adjustments. Anyone who may view permissions sees them; editors
// (SOCIETY.PERMISSION.UPDATE) keep them. A preset may hold codes its author lacks: applying it is
// where the ceiling is checked (SocietyPermissionService.applyPreset).
@Service
class PermissionPresetService(
    private val presets: PermissionPresetJpaRepository,
    private val permissions: SocietyPermissionService,
) {
    @Transactional(readOnly = true)
    fun list(access: Access, societyId: Long): List<PresetView> {
        access.requireIn(Permissions.SOCIETY_PERMISSION_VIEW, societyId)
        return presets.findBySocietyIdOrderByNameAsc(societyId).map(::view)
    }

    @Transactional
    fun create(access: Access, societyId: Long, input: PresetInput): PresetView {
        access.requireIn(Permissions.SOCIETY_PERMISSION_UPDATE, societyId)
        val name = validate(input)
        if (presets.existsBySocietyIdAndNameIgnoreCase(societyId, name)) throw ConflictException("A preset named $name already exists")
        val preset = PermissionPreset(societyId = societyId, name = name, description = clean(input.description), createdBy = access.userId)
        preset.items.addAll(items(input))
        return view(presets.save(preset))
    }

    @Transactional
    fun update(access: Access, presetId: Long, input: PresetInput): PresetView {
        val preset = find(presetId)
        access.requireIn(Permissions.SOCIETY_PERMISSION_UPDATE, preset.societyId)
        val name = validate(input)
        if (!name.equals(preset.name, ignoreCase = true) && presets.existsBySocietyIdAndNameIgnoreCase(preset.societyId, name)) {
            throw ConflictException("A preset named $name already exists")
        }
        preset.name = name
        preset.description = clean(input.description)
        preset.items.clear()
        preset.items.addAll(items(input))
        return view(presets.save(preset))
    }

    // People it was applied to keep their adjustments (only the link to the preset goes).
    @Transactional
    fun delete(access: Access, presetId: Long) {
        val preset = find(presetId)
        access.requireIn(Permissions.SOCIETY_PERMISSION_UPDATE, preset.societyId)
        presets.delete(preset)
    }

    private fun find(id: Long) = presets.findById(id).orElseThrow { NoSuchElementException("Preset $id not found") }

    private fun validate(input: PresetInput): String {
        val name = input.name.trim()
        require(name.isNotEmpty() && name.length <= 100) { "Name is required (at most 100 characters)" }
        require((input.description?.length ?: 0) <= 500) { "Description must be at most 500 characters" }
        require(input.grant.isNotEmpty() || input.revoke.isNotEmpty()) { "A preset needs at least one permission" }
        permissions.validateCodes(input.grant, input.revoke)
        return name
    }

    private fun items(input: PresetInput) =
        input.grant.map { PresetItem(it, PermissionEffect.GRANT) } + input.revoke.map { PresetItem(it, PermissionEffect.REVOKE) }

    private fun clean(text: String?) = text?.trim()?.ifEmpty { null }

    private fun view(p: PermissionPreset) = PresetView(
        id = p.id!!,
        societyId = p.societyId,
        name = p.name,
        description = p.description,
        grant = p.granted.toSortedSet(),
        revoke = p.revoked.toSortedSet(),
        createdBy = p.createdBy,
    )
}
