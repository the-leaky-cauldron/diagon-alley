package org.theleakycauldron.diagonalley.orderservice.schedulers;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

/** The whole application with the timer switched on, as it is by default: the properties of the real file must work. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:timer_wiring_tests;DB_CLOSE_DELAY=-1",
        "orders.expiry.enabled=true"})
class DiagonAlleyOrderExpiryTimerWiringTests extends AbstractApiTests {

    @Autowired
    private ScheduledAnnotationBeanPostProcessor scheduling;

    @Test
    void timer_isScheduledWithTheIntervalFromTheProperties() {
        assertThat(scheduling.getScheduledTasks())
                .filteredOn(task -> task.getTask() instanceof FixedDelayTask)
                .extracting(task -> ((FixedDelayTask) task.getTask()).getIntervalDuration())
                .contains(java.time.Duration.ofMinutes(5));
    }
}
