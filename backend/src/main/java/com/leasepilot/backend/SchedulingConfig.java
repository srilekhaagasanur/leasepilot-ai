package com.leasepilot.backend;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// Runs methods marked @Scheduled on a timer (see WorkOrderService.autoCloseUnconfirmed).
// On by default. The automated tests turn it off (app.scheduling.enabled=false) so a timer can't
// change data in the middle of a test; they call the method directly instead.
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
