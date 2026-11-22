package org.devvikram.societymanagement.parking.repository

import jakarta.persistence.LockModeType
import org.devvikram.societymanagement.parking.model.Vehicle
import org.devvikram.societymanagement.parking.model.VehicleStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

interface VehicleRepository {
    fun save(vehicle: Vehicle): Vehicle
    fun findById(id: Long): Vehicle?
    fun lock(id: Long): Vehicle?
    // By number.
    fun findBySociety(societyId: Long): List<Vehicle>
    // Newest first.
    fun findByFlat(flatId: Long): List<Vehicle>
    fun findLiveByNumber(societyId: Long, number: String): Vehicle?
    // Live vehicles whose number contains the text (already normalised), at most 20.
    fun searchLive(societyId: Long, text: String): List<Vehicle>
    fun findBySlot(slotId: Long): List<Vehicle>
    // The next sticker number of the society, counting from 1.
    fun nextSticker(societyId: Long): Int
}

interface VehicleJpaRepository : JpaRepository<Vehicle, Long> {
    fun findBySocietyIdOrderByRegistrationNumberAsc(societyId: Long): List<Vehicle>

    fun findByFlatIdOrderByCreatedAtDescIdDesc(flatId: Long): List<Vehicle>

    fun findBySocietyIdAndRegistrationNumberAndStatusIn(societyId: Long, number: String, statuses: Collection<VehicleStatus>): Vehicle?

    @Query(
        "SELECT v FROM Vehicle v WHERE v.societyId = :societyId AND v.status IN :statuses " +
            "AND v.registrationNumber LIKE CONCAT('%', :text, '%') ORDER BY v.registrationNumber"
    )
    fun search(societyId: Long, text: String, statuses: Collection<VehicleStatus>): List<Vehicle>

    fun findBySlotId(slotId: Long): List<Vehicle>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Vehicle v WHERE v.id = :id")
    fun findLocked(id: Long): Vehicle?

    // One atomic step, so two approvals never get the same number. Run as a query (not @Modifying) so
    // the RETURNING value comes back.
    @Query(
        value = "INSERT INTO parking_sticker_counter (society_id, last_value) VALUES (:societyId, 1) " +
            "ON CONFLICT (society_id) DO UPDATE SET last_value = parking_sticker_counter.last_value + 1 RETURNING last_value",
        nativeQuery = true,
    )
    fun bumpSticker(societyId: Long): Int
}

@Repository
class VehicleRepositoryImpl(private val jpa: VehicleJpaRepository) : VehicleRepository {
    private val live = listOf(VehicleStatus.PENDING, VehicleStatus.APPROVED)

    override fun save(vehicle: Vehicle): Vehicle = jpa.saveAndFlush(vehicle)

    override fun findById(id: Long): Vehicle? = jpa.findById(id).orElse(null)

    override fun lock(id: Long): Vehicle? = jpa.findLocked(id)

    override fun findBySociety(societyId: Long): List<Vehicle> = jpa.findBySocietyIdOrderByRegistrationNumberAsc(societyId)

    override fun findByFlat(flatId: Long): List<Vehicle> = jpa.findByFlatIdOrderByCreatedAtDescIdDesc(flatId)

    override fun findLiveByNumber(societyId: Long, number: String): Vehicle? =
        jpa.findBySocietyIdAndRegistrationNumberAndStatusIn(societyId, number, live)

    override fun searchLive(societyId: Long, text: String): List<Vehicle> = jpa.search(societyId, text, live).take(20)

    override fun findBySlot(slotId: Long): List<Vehicle> = jpa.findBySlotId(slotId)

    override fun nextSticker(societyId: Long): Int = jpa.bumpSticker(societyId)
}
