package org.theleakycauldron.diagonalley.cartservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.theleakycauldron.diagonalley.cartservice.entities.Cart;
import org.theleakycauldron.diagonalley.cartservice.repositories.DiagonAlleyRDBCartRepository;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.repositories.DiagonAlleyOrderRepository;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.StripeSessionNotCreatedException;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;
import org.theleakycauldron.diagonalley.support.Concurrently;
import org.theleakycauldron.diagonalley.support.StripeFake;

/**
 * Step 5b: checkout takes the stock, all of it or none. Stripe is a fake that remembers its sessions and can
 * run code, or make racing requests meet, while a session is being created.
 */
// The spies give this class its own Spring context, so it needs its own database too
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:checkout_stock_tests;DB_CLOSE_DELAY=-1")
class CheckoutStockTests extends AbstractApiTests {

    private static final int ROUNDS = 20;

    // Spied so that one test can make the checkout transaction fail after the stock was taken
    @MockitoSpyBean
    private DiagonAlleyRDBCartRepository cartRepositorySpy;

    @MockitoSpyBean
    private DiagonAlleyOrderRepository orderRepositorySpy;

    private final String seller = uniqueEmail();
    private final String buyer = uniqueEmail();
    private StripeFake stripe;

    @BeforeEach
    void installFakeStripe() {
        stripe = StripeFake.install(paymentService);
    }

    // ---- helpers ----

    private Callable<Integer> checkoutStatus(String email) {
        return () -> checkoutAs(email).andReturn().getResponse().getStatus();
    }

    private String nameOf(String productUuid) {
        return productRepository.findByUuid(UUID.fromString(productUuid)).orElseThrow().getName();
    }

    private void assertNames(ResultActions result, String productUuid) throws Exception {
        String response = result.andReturn().getResponse().getContentAsString();
        assertThat(response).satisfiesAnyOf(
                text -> assertThat(text).contains(nameOf(productUuid)),
                text -> assertThat(text).contains(productUuid));
    }

    /** Runs on another thread, so it cannot share a transaction that the checkout might have left open. */
    private void onAnotherThread(Callable<?> work) {
        try {
            Concurrently.onAnotherThread(work);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void assertNothingChanged(String email, Line... lines) throws Exception {
        assertThat(orderRepository.findAllOrdersByUserId(email)).isEmpty();
        assertThat(storedCartItems(email)).extracting(StoredItem::productId, StoredItem::quantity)
                .containsExactlyInAnyOrder(java.util.Arrays.stream(lines)
                        .map(l -> org.assertj.core.groups.Tuple.tuple(l.productUuid(), l.quantity()))
                        .toArray(org.assertj.core.groups.Tuple[]::new));
    }

    private Set<String> sessionsOfOrders(List<String> emails) {
        Set<String> sessions = new HashSet<>();
        for (String email : emails) {
            orderRepository.findAllOrdersByUserId(email).forEach(o -> sessions.add(o.getStripeSessionId()));
        }
        return sessions;
    }

    // ---- taking the stock ----

    @Test
    @Disabled("5b: checkout")
    void checkout_takesTheStockOfEveryItem() throws Exception {
        String first = createProduct(seller, 100.0, 0.0, 10);
        String second = createProduct(seller, 50.0, 0.0, 9);
        fillCart(buyer, new Line(first, 2), new Line(second, 4));

        checkoutAs(buyer).andExpect(status().isOk());

        assertThat(stockOf(first)).isEqualTo(8);
        assertThat(stockOf(second)).isEqualTo(5);
        assertThat(orderRepository.findAllOrdersByUserId(buyer)).hasSize(1);
    }

    @Test
    @Disabled("5b: checkout")
    void checkout_ofExactlyTheLastUnits_leavesZero() throws Exception {
        String product = createProduct(seller, 100.0, 0.0, 3);
        fillCart(buyer, new Line(product, 3));

        checkoutAs(buyer).andExpect(status().isOk());

        assertThat(stockOf(product)).isZero();
    }

    // ---- short at the first check ----

    @Test
    @Disabled("5b: checkout")
    void checkout_withOneItemShort_returns409NamingItAndTakesNothing() throws Exception {
        String enough = createProduct(seller, 100.0, 0.0, 5);
        String shortOne = createProduct(seller, 50.0, 0.0, 5);
        fillCart(buyer, new Line(enough, 2), new Line(shortOne, 5));
        adjustStock(shortOne, -3).andExpect(status().isOk());

        ResultActions result = checkoutAs(buyer).andExpect(status().isConflict());

        assertNames(result, shortOne);
        verify(paymentService, never()).createPaymentSession(any(Order.class));
        assertNothingChanged(buyer, new Line(enough, 2), new Line(shortOne, 5));
        assertThat(stockOf(enough)).isEqualTo(5);
        assertThat(stockOf(shortOne)).isEqualTo(2);
    }

    @Test
    @Disabled("5b: checkout")
    void checkout_withAProductDeletedSinceItWasAdded_returns409NamingItAndTakesNothing() throws Exception {
        String kept = createProduct(seller, 100.0, 0.0, 5);
        String deleted = createProduct(seller, 50.0, 0.0, 5);
        fillCart(buyer, new Line(kept, 2), new Line(deleted, 1));
        deleteWithBody("/product-service/product", bearer(seller), Map.of("uuid", deleted)).andExpect(status().isOk());

        ResultActions result = checkoutAs(buyer).andExpect(status().isConflict());

        assertNames(result, deleted);
        assertNothingChanged(buyer, new Line(kept, 2), new Line(deleted, 1));
        assertThat(stockOf(kept)).isEqualTo(5);
    }

    // ---- short only at the final take ----

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    @Disabled("5b: checkout")
    void checkout_whenAnotherBuyerTakesTheStockDuringStripe_returns409ClosesTheSessionAndTakesNothing(int drainedIndex) throws Exception {
        String first = createProduct(seller, 100.0, 0.0, 5);
        String second = createProduct(seller, 50.0, 0.0, 5);
        fillCart(buyer, new Line(first, 2), new Line(second, 3));
        String drained = drainedIndex == 0 ? first : second;
        String untouched = drainedIndex == 0 ? second : first;
        stripe.duringCreate(() -> onAnotherThread(() -> adjustStock(drained, -5).andExpect(status().isOk())));

        ResultActions result = checkoutAs(buyer).andExpect(status().isConflict());

        assertNames(result, drained);
        assertThat(stripe.created).hasSize(1);
        assertThat(stripe.closed).containsExactlyElementsOf(stripe.created);
        assertNothingChanged(buyer, new Line(first, 2), new Line(second, 3));
        assertThat(stockOf(drained)).isZero();
        assertThat(stockOf(untouched)).isEqualTo(5);
    }

    @Test
    @Disabled("5b: checkout")
    void checkout_whenClosingTheSessionFails_stillReturns409() throws Exception {
        String product = createProduct(seller, 100.0, 0.0, 5);
        fillCart(buyer, new Line(product, 2));
        stripe.duringCreate(() -> onAnotherThread(() -> adjustStock(product, -5).andExpect(status().isOk())));
        when(paymentService.closePaymentSession(anyString()))
                .thenThrow(new PaymentStatusNotAvailableException("stripe down", new RuntimeException("network")));

        checkoutAs(buyer).andExpect(status().isConflict());

        verify(paymentService).closePaymentSession(stripe.created.peek());
        assertNothingChanged(buyer, new Line(product, 2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"another line is added", "a line is removed"})
    @Disabled("5b: checkout")
    void checkout_whenTheCartChangesDuringStripe_returns409AndTakesNothing(String change) throws Exception {
        String first = createProduct(seller, 100.0, 0.0, 5);
        String second = createProduct(seller, 50.0, 0.0, 5);
        fillCart(buyer, new Line(first, 2), new Line(second, 1));
        Line[] expected;
        if (change.equals("another line is added")) {
            stripe.duringCreate(() -> onAnotherThread(() -> addToCart(bearer(buyer), first, 1, 1.0).andExpect(status().isOk())));
            expected = new Line[] {new Line(first, 3), new Line(second, 1)};
        } else {
            stripe.duringCreate(() -> onAnotherThread(() -> deleteWithBody("/cart-service/item", bearer(buyer),
                    Map.of("productId", second)).andExpect(status().isOk())));
            expected = new Line[] {new Line(first, 2)};
        }

        checkoutAs(buyer).andExpect(status().isConflict());

        assertNothingChanged(buyer, expected);
        assertThat(stockOf(first)).isEqualTo(5);
        assertThat(stockOf(second)).isEqualTo(5);
    }

    // ---- failures ----

    @Test
    @Disabled("5b: checkout")
    void checkout_whenStripeFailsCreatingTheSession_changesNothing() throws Exception {
        String first = createProduct(seller, 100.0, 0.0, 5);
        String second = createProduct(seller, 50.0, 0.0, 5);
        fillCart(buyer, new Line(first, 2), new Line(second, 1));
        when(paymentService.createPaymentSession(any(Order.class)))
                .thenThrow(new StripeSessionNotCreatedException("stripe down"));

        checkoutAs(buyer).andExpect(status().isInternalServerError());

        assertNothingChanged(buyer, new Line(first, 2), new Line(second, 1));
        assertThat(stockOf(first)).isEqualTo(5);
        assertThat(stockOf(second)).isEqualTo(5);
        verify(paymentService, never()).closePaymentSession(anyString());
    }

    @Test
    @Disabled("5b: checkout")
    void checkout_whenTheDatabaseTransactionFails_changesNothingAndClosesTheSession() throws Exception {
        String first = createProduct(seller, 100.0, 0.0, 5);
        String second = createProduct(seller, 50.0, 0.0, 5);
        fillCart(buyer, new Line(first, 2), new Line(second, 1));
        // Whichever of these the checkout reaches first fails, wherever in the transaction that is
        IllegalStateException failure = new IllegalStateException("database went away");
        doThrow(failure).when(orderRepositorySpy).save(any(Order.class));
        doThrow(failure).when(orderRepositorySpy).saveAndFlush(any(Order.class));
        doThrow(failure).when(cartRepositorySpy).delete(any(Cart.class));

        checkoutAs(buyer).andExpect(status().isInternalServerError());

        assertNothingChanged(buyer, new Line(first, 2), new Line(second, 1));
        assertThat(stockOf(first)).isEqualTo(5);
        assertThat(stockOf(second)).isEqualTo(5);
        assertThat(stripe.created).hasSize(1);
        assertThat(stripe.closed).containsExactlyElementsOf(stripe.created);
    }

    @Test
    @Disabled("5b: checkout")
    void checkout_doesNotHoldATransactionOrLockWhileCallingStripe() throws Exception {
        String product = createProduct(seller, 100.0, 0.0, 5);
        fillCart(buyer, new Line(product, 2));
        AtomicReference<Boolean> transactionOpen = new AtomicReference<>();
        stripe.duringCreate(() -> {
            transactionOpen.set(TransactionSynchronizationManager.isActualTransactionActive());
            // Would wait for a lock, and fail, if the checkout held one on the stock
            onAnotherThread(() -> adjustStock(product, 1).andExpect(status().isOk()));
        });

        checkoutAs(buyer).andExpect(status().isOk());

        assertThat(transactionOpen.get()).isFalse();
        assertThat(stockOf(product)).isEqualTo(4);
    }

    // ---- races ----

    @Test
    @Disabled("5b: checkout")
    void checkout_twoBuyersRaceForTheLastUnit_exactlyOneWins() throws Exception {
        stripe.meetWhenCreating();
        List<String> problems = new ArrayList<>();
        List<String> emails = new ArrayList<>();
        int rounds = 0;
        int metRounds = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String product = createProduct(seller, 100.0, 0.0, 1);
            String x = uniqueEmail();
            String y = uniqueEmail();
            emails.add(x);
            emails.add(y);
            fillCart(x, new Line(product, 1));
            fillCart(y, new Line(product, 1));
            stripe.rendezvous.arm(2);

            List<Integer> statuses = Concurrently.run(List.of(checkoutStatus(x), checkoutStatus(y)));

            rounds++;
            if (stripe.rendezvous.met()) {
                metRounds++;
            }
            int orders = orderRepository.findAllOrdersByUserId(x).size() + orderRepository.findAllOrdersByUserId(y).size();
            int stock = stockOf(product);
            if (!(statuses.stream().sorted().toList().equals(List.of(200, 409)) && orders == 1 && stock == 0)) {
                problems.add("round " + i + ": statuses " + statuses + ", orders " + orders + ", stock " + stock);
            }
        }

        assertThat(problems).isEmpty();
        // Both buyers were inside Stripe together in every round, so both had passed the first stock check
        assertThat(metRounds).isEqualTo(rounds);
        assertThat(stripe.leaked(sessionsOfOrders(emails))).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void checkout_theSameCartTwiceAtOnce_makesOneOrderAndTakesTheStockOnce() throws Exception {
        stripe.meetWhenCreating();
        List<String> problems = new ArrayList<>();
        List<String> emails = new ArrayList<>();
        int metRounds = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String product = createProduct(seller, 100.0, 0.0, 10);
            String email = uniqueEmail();
            emails.add(email);
            fillCart(email, new Line(product, 2));
            stripe.rendezvous.arm(2);

            List<Integer> statuses = Concurrently.run(List.of(checkoutStatus(email), checkoutStatus(email)));

            if (stripe.rendezvous.met()) {
                metRounds++;
            }
            List<Integer> sorted = statuses.stream().sorted().toList();
            boolean statusesOk = sorted.get(0) == 200 && (sorted.get(1) == 409 || sorted.get(1) == 404);
            int orders = orderRepository.findAllOrdersByUserId(email).size();
            int stock = stockOf(product);
            boolean cartGone = cartRepository.findCartByUserId(email).isEmpty();
            if (!(statusesOk && orders == 1 && stock == 8 && cartGone)) {
                problems.add("round " + i + ": statuses " + statuses + ", orders " + orders + ", stock " + stock + ", cart gone " + cartGone);
            }
        }

        assertThat(problems).isEmpty();
        // The race happened: in most rounds both requests had read the cart and were inside Stripe together
        assertThat(metRounds).isGreaterThanOrEqualTo(ROUNDS / 2);
        assertThat(stripe.leaked(sessionsOfOrders(emails))).isEmpty();
    }

    @Test
    @Disabled("5b: checkout")
    void checkout_twoBuyersWithTheSameTwoProductsInOppositeOrder_bothSucceedWithoutDeadlock() throws Exception {
        stripe.meetWhenCreating();
        String first = createProduct(seller, 100.0, 0.0, 2 * ROUNDS);
        String second = createProduct(seller, 50.0, 0.0, 2 * ROUNDS);
        List<String> problems = new ArrayList<>();
        int metRounds = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String x = uniqueEmail();
            String y = uniqueEmail();
            fillCart(x, new Line(first, 1), new Line(second, 1));
            fillCart(y, new Line(second, 1), new Line(first, 1));
            stripe.rendezvous.arm(2);

            List<Integer> statuses = Concurrently.run(List.of(checkoutStatus(x), checkoutStatus(y)));

            if (stripe.rendezvous.met()) {
                metRounds++;
            }
            int orders = orderRepository.findAllOrdersByUserId(x).size() + orderRepository.findAllOrdersByUserId(y).size();
            if (!(statuses.equals(List.of(200, 200)) && orders == 2)) {
                problems.add("round " + i + ": statuses " + statuses + ", orders " + orders);
            }
        }

        assertThat(problems).isEmpty();
        assertThat(metRounds).isEqualTo(ROUNDS);
        assertThat(stockOf(first)).isZero();
        assertThat(stockOf(second)).isZero();
    }
}
