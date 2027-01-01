package vn.edu.hcmue.nckh.survey;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodic sweep releasing abandoned/overdue survey attempt slots and reserved VND (S4-01).
 * Multi-instance safe via per-attempt row locking with FOR UPDATE SKIP LOCKED.
 */
@Component
public class AttemptExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(AttemptExpiryScheduler.class);
    private static final int SWEEP_BATCH_SIZE = 50;

    private final AttemptExpiryService attemptExpiryService;
    private final boolean enabled;

    public AttemptExpiryScheduler(
            AttemptExpiryService attemptExpiryService,
            @Value("${app.participation.expiry-scheduler-enabled:true}") boolean enabled
    ) {
        this.attemptExpiryService = attemptExpiryService;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${app.participation.expiry-sweep-ms:30000}")
    public void sweepExpiredAttempts() {
        if (!enabled) {
            return;
        }
        try {
            int expiredCount = attemptExpiryService.expireOverdueBatch(SWEEP_BATCH_SIZE);
            if (expiredCount > 0) {
                log.info("Released {} overdue survey attempt(s)", expiredCount);
            }
        } catch (Exception ex) {
            log.warn("Attempt expiry sweep failed: {}", ex.getMessage());
        }
    }
}
