package org.theleakycauldron.diagonalley.orderservice.schedulers;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.orderservice.repositories.DiagonAlleyOrderRepository;
import org.theleakycauldron.diagonalley.orderservice.services.DiagonAlleyOrderService;

/**
 * Settles open orders that nobody came back for: the buyer closed the Stripe page, or paid and never returned.
 * The bean exists even when the timer is off (see the scheduling configuration), so that tests can call it.
 */
@Slf4j
@Component
public class DiagonAlleyOrderExpiryScheduler {

    private final DiagonAlleyOrderRepository orderRepository;
    private final DiagonAlleyOrderService orderService;
    private final Duration expiryAfter;

    public DiagonAlleyOrderExpiryScheduler(
        DiagonAlleyOrderRepository orderRepository,
        DiagonAlleyOrderService orderService,
        @Value("${orders.expiry.after}") Duration expiryAfter
    ) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.expiryAfter = expiryAfter;
    }

    /**
     * One run. Every order is settled on its own, so one that fails (Stripe not reachable, for example) is
     * logged and the next run tries it again. It does not throw.
     */
    @Scheduled(fixedDelayString = "${orders.expiry.check-interval}", initialDelayString = "${orders.expiry.check-interval}")
    public void settleExpiredOrders() {
        List<UUID> expired;
        try {
            expired = orderRepository.findUuidsByStatusInAndCreatedAtBefore(
                    List.of(OrderStatus.CREATED, OrderStatus.PAYMENT_PENDING), LocalDateTime.now().minus(expiryAfter));
        } catch (RuntimeException e) {
            log.error("Could not look for expired orders", e);
            return;
        }

        for (UUID orderId : expired) {
            try {
                orderService.settleExpiredOrder(orderId.toString());
            } catch (RuntimeException e) {
                log.error("Could not settle order {}, it is tried again at the next run", orderId, e);
            }
        }
    }
}
