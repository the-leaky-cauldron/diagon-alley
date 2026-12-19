package org.theleakycauldron.diagonalley.orderservice.schedulers;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Switches the timer on. Off with {@code orders.expiry.enabled=false}; on when the property is missing. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "orders.expiry.enabled", havingValue = "true", matchIfMissing = true)
public class DiagonAlleyOrderExpirySchedulingConfiguration {
}
