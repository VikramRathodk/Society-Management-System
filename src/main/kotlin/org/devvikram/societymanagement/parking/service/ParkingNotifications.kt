package org.devvikram.societymanagement.parking.service

import org.devvikram.societymanagement.authorization.AccessService
import org.devvikram.societymanagement.authorization.Permissions
import org.devvikram.societymanagement.notification.PushNotifier
import org.devvikram.societymanagement.parking.model.VehicleType
import org.devvikram.societymanagement.user.repository.UserRepository
import org.devvikram.societymanagement.user.repository.UserRoleRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener
import java.time.LocalDate

// Events carry everything the message needs, so listeners never touch the database for the slot.
data class SlotRequested(val requestId: Long, val societyId: Long, val flatLabel: String, val vehicleType: VehicleType, val position: Int)

data class SlotAllotted(val slotId: Long, val slotNumber: String, val flatId: Long, val from: LocalDate)

data class SlotReleased(val slotId: Long, val slotNumber: String, val flatId: Long, val surrendered: Boolean)

data class RequestRejected(val requestId: Long, val flatId: Long, val vehicleType: VehicleType, val reason: String)

data class VehiclePending(val vehicleId: Long, val societyId: Long, val number: String, val flatLabel: String)

// sticker set: approved; reason set: rejected.
data class VehicleReviewed(val vehicleId: Long, val flatId: Long, val number: String, val sticker: String?, val reason: String?)

// After commit, best-effort: a failed push is logged, never surfaced to whoever acted.
@Component
class ParkingNotificationListener(
    private val userRepository: UserRepository,
    private val userRoleRepository: UserRoleRepository,
    private val accessService: AccessService,
    private val pushNotifier: PushNotifier,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // To everyone who allots slots in the society.
    @TransactionalEventListener
    fun onRequested(event: SlotRequested) = safely("requested", event.requestId) {
        send(
            holders(event.societyId, Permissions.PARKING_SLOT_MANAGE),
            title = "Parking request",
            body = "${event.flatLabel} asks for a ${typeName(event.vehicleType)} slot (number ${event.position} in the queue)",
            data = mapOf("type" to "PARKING_REQUEST_RECEIVED", "requestId" to event.requestId.toString()),
        )
    }

    @TransactionalEventListener
    fun onAllotted(event: SlotAllotted) = safely("allotted", event.slotId) {
        send(
            residentsOf(event.flatId),
            title = "Parking slot allotted",
            body = "Slot ${event.slotNumber} is yours from ${event.from}",
            data = mapOf("type" to "PARKING_ALLOTTED", "slotId" to event.slotId.toString()),
        )
    }

    // The committee took it back; a flat that gave it up itself isn't told.
    @TransactionalEventListener
    fun onReleased(event: SlotReleased) = safely("released", event.slotId) {
        if (event.surrendered) return@safely
        send(
            residentsOf(event.flatId),
            title = "Parking slot released",
            body = "Slot ${event.slotNumber} is no longer allotted to your flat",
            data = mapOf("type" to "PARKING_RELEASED", "slotId" to event.slotId.toString()),
        )
    }

    @TransactionalEventListener
    fun onRejected(event: RequestRejected) = safely("rejected", event.requestId) {
        send(
            residentsOf(event.flatId),
            title = "Parking request not accepted",
            body = "Your ${typeName(event.vehicleType)} slot request: ${event.reason}",
            data = mapOf("type" to "PARKING_REQUEST_REJECTED", "requestId" to event.requestId.toString()),
        )
    }

    // To everyone who approves vehicles in the society.
    @TransactionalEventListener
    fun onVehiclePending(event: VehiclePending) = safely("vehicle pending", event.vehicleId) {
        send(
            holders(event.societyId, Permissions.PARKING_VEHICLE_APPROVE),
            title = "Vehicle to approve",
            body = "${event.number} for flat ${event.flatLabel}",
            data = mapOf("type" to "VEHICLE_PENDING", "vehicleId" to event.vehicleId.toString()),
        )
    }

    @TransactionalEventListener
    fun onVehicleReviewed(event: VehicleReviewed) = safely("vehicle reviewed", event.vehicleId) {
        val approved = event.sticker != null
        send(
            residentsOf(event.flatId),
            title = if (approved) "Vehicle approved" else "Vehicle not approved",
            body = if (approved) "${event.number}: your sticker number is ${event.sticker}" else "${event.number}: ${event.reason}",
            data = mapOf("type" to if (approved) "VEHICLE_APPROVED" else "VEHICLE_REJECTED", "vehicleId" to event.vehicleId.toString()),
        )
    }

    private fun holders(societyId: Long, permission: String): Set<Long> {
        val roles = userRoleRepository.findByUserIds(userRoleRepository.findUserIdsBySocietyIds(listOf(societyId)))
        return roles.groupBy { it.user.id!! }
            .filter { (userId, userRoles) ->
                accessService.accessFor(userId, userRoles.map { it.toGrant() }).canSocietyWide(permission, societyId)
            }
            .keys
    }

    private fun residentsOf(flatId: Long) = userRoleRepository.findByFlatId(flatId).map { it.user.id!! }.toSet()

    private fun typeName(type: VehicleType) = when (type) {
        VehicleType.CAR -> "car"
        VehicleType.BIKE -> "two-wheeler"
        VehicleType.OTHER -> "vehicle"
    }

    private fun send(userIds: Collection<Long>, title: String, body: String, data: Map<String, String>) {
        if (userIds.isEmpty()) return
        val tokens = userRepository.findAllById(userIds).filter { it.isActive }.mapNotNull { it.fcmToken }.distinct()
        if (tokens.isNotEmpty()) pushNotifier.send(tokens, title = title, body = body, data = data)
    }

    private fun safely(what: String, id: Long, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            log.warn("Push notification failed for parking {} {}", what, id, e)
        }
    }
}
