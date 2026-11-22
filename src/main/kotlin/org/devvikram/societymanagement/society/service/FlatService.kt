package org.devvikram.societymanagement.society.service

import org.devvikram.societymanagement.society.model.Flat
import org.devvikram.societymanagement.society.repository.FlatRepository
import org.devvikram.societymanagement.society.repository.WingRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

@Service
class FlatService(
    private val flatRepository: FlatRepository,
    private val wingRepository: WingRepository,
    private val limits: List<FlatLimit>,
) {
    @Transactional
    fun addFlat(wingId: Long, flatNumber: String, areaSqft: BigDecimal? = null): Flat {
        val wing = wingRepository.findById(wingId)
            ?: throw NoSuchElementException("Wing $wingId not found")
        require(flatRepository.findByWingId(wingId).none { it.flatNumber == flatNumber }) {
            "Flat $flatNumber already exists in this wing"
        }
        checkRoom(wing.society.id!!, 1)
        return flatRepository.save(Flat(wing = wing, flatNumber = flatNumber, areaSqft = areaSqft))
    }

    // Whether the society may have `adding` more flats (its plan may cap them).
    fun checkRoom(societyId: Long, adding: Int) {
        if (adding > 0) limits.forEach { it.checkRoom(societyId, adding) }
    }

    fun getById(id: Long): Flat =
        flatRepository.findById(id) ?: throw NoSuchElementException("Flat $id not found")

    // Read inside a transaction: flat.wing and wing.society are lazy and open-in-view is off.
    @Transactional(readOnly = true)
    fun societyIdOf(flatId: Long): Long = getById(flatId).wing.society.id!!

    // "A-101": wing and flat number, as shown to guards and on lists.
    @Transactional(readOnly = true)
    fun labelOf(flatId: Long): String = getById(flatId).let { "${it.wing.name}-${it.flatNumber}" }

    fun listByWing(wingId: Long): List<Flat> = flatRepository.findByWingId(wingId)

    // A null areaSqft leaves the area unchanged.
    @Transactional
    fun updateFlat(id: Long, flatNumber: String, areaSqft: BigDecimal? = null): Flat {
        val flat = getById(id)
        require(flatRepository.findByWingId(flat.wing.id!!).none { it.id != flat.id && it.flatNumber == flatNumber }) {
            "Flat $flatNumber already exists in this wing"
        }
        flat.flatNumber = flatNumber
        areaSqft?.let { flat.areaSqft = it }
        return flatRepository.save(flat)
    }

    @Transactional
    fun deleteFlat(id: Long) {
        getById(id)
        flatRepository.deleteById(id)
    }
}
