package org.theleakycauldron.diagonalley.orderservice.schedulers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.orderservice.repositories.DiagonAlleyOrderRepository;
import org.theleakycauldron.diagonalley.orderservice.services.DiagonAlleyOrderService;

class DiagonAlleyOrderExpiryScheduleTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DiagonAlleyOrderExpirySchedulingConfiguration.class);

    @Test
    void scheduling_isOnWhenThePropertyIsMissing() {
        contextRunner.run(context -> assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void scheduling_isOnWhenEnabled() {
        contextRunner.withPropertyValues("orders.expiry.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void scheduling_isOffWhenDisabled() {
        contextRunner.withPropertyValues("orders.expiry.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class));
    }

    @Test
    void schedulerBean_existsEvenWhenTheTimerIsOff() {
        new ApplicationContextRunner()
                // What SpringApplication does, so that "PT35M" becomes a Duration
                .withInitializer(context -> context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(DiagonAlleyOrderExpirySchedulingConfiguration.class, DiagonAlleyOrderExpiryScheduler.class)
                .withBean(DiagonAlleyOrderRepository.class, () -> mock(DiagonAlleyOrderRepository.class))
                .withBean(DiagonAlleyOrderService.class, () -> mock(DiagonAlleyOrderService.class))
                .withPropertyValues("orders.expiry.enabled=false", "orders.expiry.after=PT35M", "orders.expiry.check-interval=PT5M")
                .run(context -> {
                    assertThat(context).hasSingleBean(DiagonAlleyOrderExpiryScheduler.class);
                    assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class);
                });
    }

    // ---- one run ----

    private final DiagonAlleyOrderRepository orderRepository = mock(DiagonAlleyOrderRepository.class);
    private final DiagonAlleyOrderService orderService = mock(DiagonAlleyOrderService.class);
    private final DiagonAlleyOrderExpiryScheduler scheduler =
            new DiagonAlleyOrderExpiryScheduler(orderRepository, orderService, Duration.ofMinutes(35));

    @Test
    void settleExpiredOrders_looksAtOpenOrdersOlderThanTheConfiguredAge() {
        when(orderRepository.findUuidsByStatusInAndCreatedAtBefore(any(), any())).thenReturn(List.of());
        LocalDateTime before = LocalDateTime.now();

        scheduler.settleExpiredOrders();

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(orderRepository).findUuidsByStatusInAndCreatedAtBefore(
                org.mockito.ArgumentMatchers.eq(List.of(OrderStatus.CREATED, OrderStatus.PAYMENT_PENDING)), cutoff.capture());
        assertThat(cutoff.getValue()).isBetween(before.minusMinutes(35), LocalDateTime.now().minusMinutes(35));
    }

    @Test
    void settleExpiredOrders_whenOneOrderFails_settlesTheOthersAndDoesNotThrow() {
        UUID first = UUID.randomUUID();
        UUID failing = UUID.randomUUID();
        UUID last = UUID.randomUUID();
        when(orderRepository.findUuidsByStatusInAndCreatedAtBefore(any(), any())).thenReturn(List.of(first, failing, last));
        doThrow(new IllegalStateException("stripe down")).when(orderService).settleExpiredOrder(failing.toString());

        assertDoesNotThrow(scheduler::settleExpiredOrders);

        verify(orderService).settleExpiredOrder(first.toString());
        verify(orderService).settleExpiredOrder(last.toString());
    }

    @Test
    void settleExpiredOrders_whenTheLookupFails_doesNotThrowAndSettlesNothing() {
        when(orderRepository.findUuidsByStatusInAndCreatedAtBefore(any(), any())).thenThrow(new IllegalStateException("database down"));

        assertDoesNotThrow(scheduler::settleExpiredOrders);

        verify(orderService, never()).settleExpiredOrder(anyString());
    }
}
