package org.devvikram.societymanagement.parking.service

import jakarta.persistence.EntityManager
import org.devvikram.societymanagement.parking.model.RequestStatus
import org.devvikram.societymanagement.parking.model.SlotPurpose
import org.devvikram.societymanagement.parking.model.VehicleType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// Resident slots of one vehicle type right now (active slots only).
data class SlotOccupancy(val vehicleType: VehicleType, val slots: Long, val allotted: Long, val waiting: Long) {
    val free: Long get() = (slots - allotted).coerceAtLeast(0)
}

data class ParkingOccupancy(val resident: List<SlotOccupancy>, val visitorSlots: Long, val visitorSlotsInUse: Long)

// Numbers for the Stats page (reporting); the caller checks PARKING.ADMIN.VIEW society-wide.
@Service
@Transactional(readOnly = true)
class ParkingStats(private val entityManager: EntityManager) {

    fun occupancy(societyId: Long): ParkingOccupancy {
        val slots = countBy(
            "select s.vehicleType, count(s) from ParkingSlot s " +
                "where s.societyId = :s and s.active = true and s.purpose = :resident group by s.vehicleType",
            societyId, "resident" to SlotPurpose.RESIDENT,
        )
        val allotted = countBy(
            "select s.vehicleType, count(a) from ParkingAllotment a, ParkingSlot s " +
                "where a.slotId = s.id and s.societyId = :s and s.active = true and s.purpose = :resident " +
                "and a.toDate is null group by s.vehicleType",
            societyId, "resident" to SlotPurpose.RESIDENT,
        )
        val waiting = countBy(
            "select r.vehicleType, count(r) from ParkingRequest r where r.societyId = :s and r.status = :waiting group by r.vehicleType",
            societyId, "waiting" to RequestStatus.WAITING,
        )
        val visitorSlots = single(
            "select count(s) from ParkingSlot s where s.societyId = :s and s.active = true and s.purpose = :visitor",
            societyId, "visitor" to SlotPurpose.VISITOR,
        )
        val visitorInUse = single(
            "select count(p) from VisitorParking p where p.societyId = :s and p.toAt is null",
            societyId,
        )
        return ParkingOccupancy(
            resident = VehicleType.entries.map { type ->
                SlotOccupancy(type, slots[type] ?: 0, allotted[type] ?: 0, waiting[type] ?: 0)
            },
            visitorSlots = visitorSlots,
            visitorSlotsInUse = visitorInUse,
        )
    }

    private fun countBy(jpql: String, societyId: Long, vararg params: Pair<String, Any>): Map<VehicleType, Long> {
        val query = entityManager.createQuery(jpql, Array<Any>::class.java).setParameter("s", societyId)
        params.forEach { (name, value) -> query.setParameter(name, value) }
        return query.resultList.associate { it[0] as VehicleType to it[1] as Long }
    }

    private fun single(jpql: String, societyId: Long, vararg params: Pair<String, Any>): Long {
        val query = entityManager.createQuery(jpql, java.lang.Long::class.java).setParameter("s", societyId)
        params.forEach { (name, value) -> query.setParameter(name, value) }
        return query.singleResult.toLong()
    }
}
