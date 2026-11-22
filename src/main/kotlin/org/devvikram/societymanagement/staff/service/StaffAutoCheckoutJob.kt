package org.devvikram.societymanagement.staff.service

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

// Every few minutes (`app.staff.auto-checkout-interval`, default 10 minutes), checks out staff still
// inside after their society's `staffAutoCheckoutTime`, at that time, so attendance never shows someone
// in for a week.
@Component
class StaffAutoCheckoutJob(
    private val gateService: StaffGateService,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${app.staff.auto-checkout-interval:PT10M}", initialDelayString = "PT2M")
    fun run() {
        try {
            val closed = gateService.autoCheckout(clock.instant())
            if (closed > 0) log.info("Checked out {} staff entr{} automatically", closed, if (closed == 1) "y" else "ies")
        } catch (e: Exception) {
            log.warn("Staff auto check-out run failed", e)
        }
    }
}
