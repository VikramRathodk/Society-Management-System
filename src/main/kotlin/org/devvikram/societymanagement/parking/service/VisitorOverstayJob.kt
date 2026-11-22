package org.devvikram.societymanagement.parking.service

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

// Every few minutes (`app.parking.overstay-interval`, default 10 minutes), tells the guards and the host
// flat about visitors parked past their society's `visitorParkingHours`, once each.
@Component
class VisitorOverstayJob(
    private val visitorParking: VisitorParkingService,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${app.parking.overstay-interval:PT10M}", initialDelayString = "PT3M")
    fun run() {
        try {
            val flagged = visitorParking.notifyOverstays(clock.instant())
            if (flagged > 0) log.info("Flagged {} visitor parking overstay(s)", flagged)
        } catch (e: Exception) {
            log.warn("Visitor overstay run failed", e)
        }
    }
}
