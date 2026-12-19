package org.theleakycauldron.diagonalley.orderservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.ResultActions;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.orderservice.schedulers.DiagonAlleyOrderExpiryScheduler;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;
import org.theleakycauldron.diagonalley.support.Concurrently;
import org.theleakycauldron.diagonalley.support.Rendezvous;

/**
 * Step 5b: what happens to the stock and the status when an unpaid order ends, by the Stripe callbacks
 * and by the timer. Stripe is the mocked payment service.
 */
// Its own database: the timer looks at every open order, so orders of other classes must not be in it
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:order_settlement_tests;DB_CLOSE_DELAY=-1")
class OrderSettlementTests extends AbstractApiTests {

    private static final int ROUNDS = 10;
    private static final int OLD = 40;
    private static final int YOUNG = 20;

    @Autowired
    private DiagonAlleyOrderExpiryScheduler scheduler;

    private final String seller = uniqueEmail();

    /** An order that took some units of a product. */
    private record Placed(String email, String product, String order, String session) {
    }

    @BeforeEach
    void startFromAQuietDatabase() {
        // Orders left open by earlier tests would be settled by the timer. Close them without any event.
        orderRepository.findAll().stream()
                .filter(o -> o.getOrderStatus() == OrderStatus.CREATED || o.getOrderStatus() == OrderStatus.PAYMENT_PENDING)
                .forEach(o -> {
                    o.setOrderStatus(OrderStatus.DELIVERED);
                    orderRepository.save(o);
                });
        clearInvocations(kafkaTemplate);
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.PENDING);
    }

    // ---- helpers ----

    /** A product with {@code stock} units, and an order that took {@code quantity} of them. */
    private Placed place(int stock, int quantity) throws Exception {
        String product = createProduct(seller, 100.0, 0.0, stock);
        String email = uniqueEmail();
        String order = placeOrderOf(email, product, quantity);
        assertThat(stockOf(product)).isEqualTo(stock - quantity);
        return new Placed(email, product, order, sessionOf(order));
    }

    private String sessionOf(String orderUuid) {
        return orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow().getStripeSessionId();
    }

    private OrderStatus statusOf(String orderUuid) {
        return orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow().getOrderStatus();
    }

    private void forceStatus(String orderUuid, OrderStatus orderStatus) {
        Order order = orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow();
        order.setOrderStatus(orderStatus);
        orderRepository.save(order);
    }

    private void removeSession(String orderUuid) {
        Order order = orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow();
        order.setStripeSessionId(null);
        orderRepository.save(order);
    }

    private ResultActions failureCallback(String orderUuid) throws Exception {
        return mvc.perform(get("/payment/failure").param("orderId", orderUuid));
    }

    private ResultActions successCallback(String orderUuid) throws Exception {
        return mvc.perform(get("/payment/success").param("orderId", orderUuid));
    }

    /** One timer run. It may report a failed order after handling the others; these tests look at what it settled. */
    private void runTimer() {
        try {
            scheduler.settleExpiredOrders();
        } catch (UnsupportedOperationException notBuiltYet) {
            throw notBuiltYet;
        } catch (RuntimeException ignored) {
            // see above
        }
    }

    private Callable<Integer> failureCallbackStatus(String orderUuid) {
        return () -> failureCallback(orderUuid).andReturn().getResponse().getStatus();
    }

    private Callable<Integer> successCallbackStatus(String orderUuid) {
        return () -> successCallback(orderUuid).andReturn().getResponse().getStatus();
    }

    private Callable<Integer> timerRun() {
        return () -> {
            runTimer();
            return 0;
        };
    }

    // ---- GET /payment/failure ----

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"CREATED", "PAYMENT_PENDING"})
    @Disabled("5b: checkout")
    void failureCallback_forAnOpenOrder_closesTheSessionCancelsTheOrderAndReturnsTheStock(OrderStatus open) throws Exception {
        Placed placed = place(10, 3);
        forceStatus(placed.order(), open);
        clearInvocations(kafkaTemplate);

        failureCallback(placed.order()).andExpect(status().isOk());

        verify(paymentService).closePaymentSession(placed.session());
        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email(), "CANCELLED")).isEqualTo(1);
    }

    @Test
    @Disabled("5b: checkout")
    void failureCallback_calledTwice_returnsTheStockOnceAndSendsOneEvent() throws Exception {
        Placed placed = place(10, 3);

        failureCallback(placed.order()).andExpect(status().isOk());
        failureCallback(placed.order()).andExpect(status().isOk());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email(), "CANCELLED")).isEqualTo(1);
    }

    @Test
    @Disabled("5b: checkout")
    void failureCallback_forACancelledOrder_returns200AndChangesNothing() throws Exception {
        Placed placed = place(10, 3);
        failureCallback(placed.order()).andExpect(status().isOk());
        int eventsBefore = statusEventsFor(placed.email()).size();

        failureCallback(placed.order()).andExpect(status().isOk());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email())).hasSize(eventsBefore);
    }

    @Test
    @Disabled("5b: checkout")
    void failureCallback_forAPaidOrder_returns409AndKeepsTheStockTaken() throws Exception {
        Placed placed = place(10, 3);
        forceStatus(placed.order(), OrderStatus.PAYMENT_COMPLETED);
        clearInvocations(kafkaTemplate);

        failureCallback(placed.order()).andExpect(status().isConflict());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email())).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void failureCallback_whenStripeSaysItWasPaid_completesTheOrderKeepsTheStockAndReturns409() throws Exception {
        Placed placed = place(10, 3);
        when(paymentService.closePaymentSession(placed.session())).thenReturn(PaymentStatus.SUCCESS);

        failureCallback(placed.order()).andExpect(status().isConflict());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email(), "PAYMENT_COMPLETED")).isEqualTo(1);
        assertThat(statusEventsFor(placed.email(), "CANCELLED")).isZero();
    }

    @Test
    @Disabled("5b: checkout")
    void failureCallback_whenStripeCannotBeReached_returns502AndChangesNothing() throws Exception {
        Placed placed = place(10, 3);
        clearInvocations(kafkaTemplate);
        when(paymentService.closePaymentSession(placed.session()))
                .thenThrow(new PaymentStatusNotAvailableException("stripe down", new RuntimeException("network")));

        failureCallback(placed.order()).andExpect(status().isBadGateway());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CREATED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email())).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void failureCallback_forAnOpenOrderWithoutASession_cancelsItWithoutAskingStripe() throws Exception {
        Placed placed = place(10, 3);
        removeSession(placed.order());

        failureCallback(placed.order()).andExpect(status().isOk());

        verify(paymentService, never()).closePaymentSession(anyString());
        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
    }

    // ---- GET /payment/success ----

    @Test
    @Disabled("5b: checkout")
    void successCallback_forAnOpenOrderStripeSaysIsPaid_completesItAndKeepsTheStock() throws Exception {
        Placed placed = place(10, 3);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.SUCCESS);

        successCallback(placed.order()).andExpect(status().isOk());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
    }

    @Test
    @Disabled("5b: checkout")
    void successCallback_forAnOpenOrderStripeSaysIsNotPaid_returns409AndChangesNothing() throws Exception {
        Placed placed = place(10, 3);
        clearInvocations(kafkaTemplate);

        successCallback(placed.order()).andExpect(status().isConflict());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CREATED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email())).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void successCallback_forACancelledOrder_returns409AndItStaysCancelled() throws Exception {
        Placed placed = place(10, 3);
        failureCallback(placed.order()).andExpect(status().isOk());
        int eventsBefore = statusEventsFor(placed.email()).size();

        successCallback(placed.order()).andExpect(status().isConflict());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email())).hasSize(eventsBefore);
    }

    @Test
    @Disabled("5b: checkout")
    void successCallback_forAPaidOrder_returns200AndChangesNothing() throws Exception {
        Placed placed = place(10, 3);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.SUCCESS);
        successCallback(placed.order()).andExpect(status().isOk());
        int eventsBefore = statusEventsFor(placed.email()).size();

        successCallback(placed.order()).andExpect(status().isOk());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email())).hasSize(eventsBefore);
    }

    // ---- the timer ----

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"CREATED", "PAYMENT_PENDING"})
    @Disabled("5b: checkout")
    void timer_cancelsAnExpiredOrderAndReturnsTheStock(OrderStatus open) throws Exception {
        Placed placed = place(10, 3);
        forceStatus(placed.order(), open);
        ageOrder(placed.order(), OLD);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.FAILED);
        clearInvocations(kafkaTemplate);

        runTimer();

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email(), "CANCELLED")).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"CREATED", "PAYMENT_PENDING"})
    @Disabled("5b: checkout")
    void timer_completesAPaidOrderAndKeepsTheStock(OrderStatus open) throws Exception {
        Placed placed = place(10, 3);
        forceStatus(placed.order(), open);
        ageOrder(placed.order(), OLD);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.SUCCESS);
        clearInvocations(kafkaTemplate);

        runTimer();

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email(), "PAYMENT_COMPLETED")).isEqualTo(1);
    }

    @Test
    @Disabled("5b: checkout")
    void timer_leavesAnOrderAloneWhileStripeStillHasItOpen() throws Exception {
        Placed placed = place(10, 3);
        ageOrder(placed.order(), OLD);
        clearInvocations(kafkaTemplate);

        runTimer();

        // The order was looked at, not skipped
        verify(paymentService).getPaymentStatus(placed.session());
        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CREATED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email())).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void timer_ignoresAnOrderThatIsTooYoung() throws Exception {
        Placed placed = place(10, 3);
        ageOrder(placed.order(), YOUNG);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.FAILED);
        clearInvocations(kafkaTemplate);

        runTimer();

        verify(paymentService, never()).getPaymentStatus(placed.session());
        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CREATED);
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PAYMENT_COMPLETED", "CANCELLED"})
    @Disabled("5b: checkout")
    void timer_ignoresAnOrderThatIsAlreadyPaidOrCancelled(OrderStatus closed) throws Exception {
        Placed placed = place(10, 3);
        forceStatus(placed.order(), closed);
        ageOrder(placed.order(), OLD);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.FAILED);
        clearInvocations(kafkaTemplate);

        runTimer();

        verify(paymentService, never()).getPaymentStatus(placed.session());
        assertThat(statusOf(placed.order())).isEqualTo(closed);
        // A cancelled order here was set by hand, so its stock was never returned and must not be now either
        assertThat(stockOf(placed.product())).isEqualTo(7);
        assertThat(statusEventsFor(placed.email())).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void timer_cancelsAnOldOpenOrderWithoutASessionWithoutAskingStripe() throws Exception {
        Placed placed = place(10, 3);
        removeSession(placed.order());
        ageOrder(placed.order(), OLD);
        clearInvocations(kafkaTemplate);

        runTimer();

        verify(paymentService, never()).getPaymentStatus(anyString());
        verify(paymentService, never()).closePaymentSession(anyString());
        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email(), "CANCELLED")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    @Disabled("5b: checkout")
    void timer_whenStripeFailsForOneOrder_stillSettlesTheOthers(int failingIndex) throws Exception {
        List<Placed> orders = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Placed placed = place(10, 3);
            ageOrder(placed.order(), OLD);
            orders.add(placed);
        }
        clearInvocations(kafkaTemplate);
        Placed failing = orders.get(failingIndex);
        when(paymentService.getPaymentStatus(failing.session()))
                .thenThrow(new PaymentStatusNotAvailableException("stripe down", new RuntimeException("network")));
        List<Placed> others = orders.stream().filter(o -> o != failing).toList();
        Placed expired = others.get(0);
        Placed paid = others.get(1);
        when(paymentService.getPaymentStatus(expired.session())).thenReturn(PaymentStatus.FAILED);
        when(paymentService.getPaymentStatus(paid.session())).thenReturn(PaymentStatus.SUCCESS);

        runTimer();

        assertThat(statusOf(expired.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(expired.product())).isEqualTo(10);
        assertThat(statusOf(paid.order())).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
        assertThat(stockOf(paid.product())).isEqualTo(7);
        assertThat(statusOf(failing.order())).isEqualTo(OrderStatus.CREATED);
        assertThat(stockOf(failing.product())).isEqualTo(7);
        assertThat(statusEventsFor(failing.email())).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void timer_runTwice_changesNothingTheSecondTime() throws Exception {
        Placed placed = place(10, 3);
        ageOrder(placed.order(), OLD);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.FAILED);
        clearInvocations(kafkaTemplate);

        runTimer();
        runTimer();

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email())).hasSize(1);
    }

    // ---- exactly once, whatever runs together ----

    @Test
    @Disabled("5b: checkout")
    void failureCallbackTwiceThenTheTimer_returnTheStockOnce() throws Exception {
        Placed placed = place(10, 3);
        ageOrder(placed.order(), OLD);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.FAILED);
        clearInvocations(kafkaTemplate);

        failureCallback(placed.order()).andExpect(status().isOk());
        failureCallback(placed.order()).andExpect(status().isOk());
        runTimer();

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email())).hasSize(1);
    }

    @Test
    @Disabled("5b: checkout")
    void theTimerThenTheFailureCallback_returnTheStockOnce() throws Exception {
        Placed placed = place(10, 3);
        ageOrder(placed.order(), OLD);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.FAILED);
        clearInvocations(kafkaTemplate);

        runTimer();
        failureCallback(placed.order()).andExpect(status().isOk());

        assertThat(statusOf(placed.order())).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stockOf(placed.product())).isEqualTo(10);
        assertThat(statusEventsFor(placed.email())).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"callback+callback", "callback+timer", "callback+callback+timer"})
    @Disabled("5b: checkout")
    void failureCallbackAndTimerAtTheSameMoment_returnTheStockExactlyOnce(String mix) throws Exception {
        Rendezvous meeting = new Rendezvous();
        String[] parts = mix.split("\\+");
        List<String> problems = new ArrayList<>();
        int metRounds = 0;
        for (int i = 0; i < ROUNDS; i++) {
            Placed placed = place(10, 3);
            ageOrder(placed.order(), OLD);
            // Every racer waits inside Stripe, so all of them have seen the order still open
            when(paymentService.getPaymentStatus(placed.session())).thenAnswer(invocation -> {
                meeting.await();
                return PaymentStatus.FAILED;
            });
            when(paymentService.closePaymentSession(placed.session())).thenAnswer(invocation -> {
                meeting.await();
                return PaymentStatus.FAILED;
            });
            meeting.arm(parts.length);
            clearInvocations(kafkaTemplate);
            List<Callable<Integer>> racers = new ArrayList<>();
            for (String part : parts) {
                racers.add(part.equals("timer") ? timerRun() : failureCallbackStatus(placed.order()));
            }

            List<Integer> statuses = Concurrently.run(racers);

            if (meeting.met()) {
                metRounds++;
            }
            int stock = stockOf(placed.product());
            OrderStatus finalStatus = statusOf(placed.order());
            int events = statusEventsFor(placed.email()).size();
            boolean callbacksOk = statuses.stream().allMatch(s -> s == 0 || s == 200);
            if (!(callbacksOk && stock == 10 && finalStatus == OrderStatus.CANCELLED && events == 1)) {
                problems.add("round " + i + ": statuses " + statuses + ", stock " + stock + ", status " + finalStatus + ", events " + events);
            }
        }

        assertThat(problems).isEmpty();
        // The race happened: in most rounds every racer was inside Stripe at the same moment
        assertThat(metRounds).isGreaterThanOrEqualTo(ROUNDS / 2);
    }

    @Test
    @Disabled("5b: checkout")
    void successCallbackAndTimerAtTheSameMoment_completeThePaidOrderOnce() throws Exception {
        Rendezvous meeting = new Rendezvous();
        List<String> problems = new ArrayList<>();
        int metRounds = 0;
        for (int i = 0; i < ROUNDS; i++) {
            Placed placed = place(10, 3);
            ageOrder(placed.order(), OLD);
            when(paymentService.getPaymentStatus(placed.session())).thenAnswer(invocation -> {
                meeting.await();
                return PaymentStatus.SUCCESS;
            });
            meeting.arm(2);
            clearInvocations(kafkaTemplate);

            List<Integer> statuses = Concurrently.run(List.of(successCallbackStatus(placed.order()), timerRun()));

            if (meeting.met()) {
                metRounds++;
            }
            int stock = stockOf(placed.product());
            OrderStatus finalStatus = statusOf(placed.order());
            int events = statusEventsFor(placed.email()).size();
            if (!(statuses.get(0) == 200 && stock == 7 && finalStatus == OrderStatus.PAYMENT_COMPLETED && events == 1)) {
                problems.add("round " + i + ": statuses " + statuses + ", stock " + stock + ", status " + finalStatus + ", events " + events);
            }
        }

        assertThat(problems).isEmpty();
        assertThat(metRounds).isGreaterThanOrEqualTo(ROUNDS / 2);
    }

    // ---- Kafka ----

    @ParameterizedTest
    @ValueSource(strings = {"callback", "timer"})
    @Disabled("5b: checkout")
    void statusEvent_isSentOnlyAfterTheChangeIsCommitted(String trigger) throws Exception {
        Placed placed = place(10, 3);
        ageOrder(placed.order(), OLD);
        when(paymentService.getPaymentStatus(placed.session())).thenReturn(PaymentStatus.FAILED);
        AtomicReference<OrderStatus> seenByAnotherThread = new AtomicReference<>();
        when(kafkaTemplate.send(eq("order-status-changed"), anyString())).thenAnswer(invocation -> {
            String message = invocation.getArgument(1);
            if (message.contains(placed.email())) {
                seenByAnotherThread.set(Concurrently.onAnotherThread(() -> statusOf(placed.order())));
            }
            return CompletableFuture.completedFuture(null);
        });

        if (trigger.equals("callback")) {
            failureCallback(placed.order()).andExpect(status().isOk());
        } else {
            runTimer();
        }

        assertThat(statusEventsFor(placed.email())).hasSize(1);
        // A reader outside the transaction already sees the new status when the event goes out
        assertThat(seenByAnotherThread.get()).isEqualTo(OrderStatus.CANCELLED);
    }
}
