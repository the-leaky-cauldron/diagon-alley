package org.theleakycauldron.diagonalley.cartservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderItem;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;
import org.theleakycauldron.diagonalley.support.Concurrently;
import org.theleakycauldron.diagonalley.support.StripeFake;

/**
 * An item added while the same cart is being checked out. Whatever the timing, the answer is 200, 404 or 409,
 * never a server error, and an item that was answered with 200 is in the order or in a cart afterwards.
 */
class CheckoutCartRaceTests extends AbstractApiTests {

    private static final int ROUNDS = 40;

    private final String seller = uniqueEmail();

    @BeforeEach
    void installFakeStripe() {
        StripeFake.install(paymentService);
    }

    private Callable<Integer> checkoutStatus(String email) {
        return () -> checkoutAs(email).andReturn().getResponse().getStatus();
    }

    private Callable<Integer> addStatus(String email, String product, int delayMillis) {
        return () -> {
            Thread.sleep(delayMillis);
            return addToCart(bearer(email), product, 1, 1.0).andReturn().getResponse().getStatus();
        };
    }

    private List<String> productsInOrders(String email) {
        return inTransaction(() -> orderRepository.findAllOrdersByUserId(email).stream()
                .flatMap(order -> order.getOrderItems().stream())
                .map(OrderItem::getProductId)
                .toList());
    }

    @Test
    void addDuringCheckout_neverEndsAsAServerErrorAndNeverLosesTheItem() throws Exception {
        List<String> problems = new ArrayList<>();
        int checkoutOutOfTheWay = 0;
        int checkoutRefused = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String first = createProduct(seller, 100.0, 0.0, 10);
            String added = createProduct(seller, 50.0, 0.0, 10);
            String email = uniqueEmail();
            fillCart(email, new Line(first, 2));

            // The add starts a little after the checkout, a little earlier each round, so that it lands in every phase
            List<Integer> statuses = Concurrently.run(List.of(checkoutStatus(email), addStatus(email, added, (i % 8) * 4)));

            int checkout = statuses.get(0);
            int add = statuses.get(1);
            List<String> ordered = productsInOrders(email);
            List<StoredItem> cartAfter = storedCartItems(email);
            List<String> inCart = cartAfter == null ? List.of() : cartAfter.stream().map(StoredItem::productId).toList();

            boolean statusesOk = (checkout == 200 || checkout == 409 || checkout == 404) && (add == 200 || add == 404 || add == 409);
            boolean firstKept = checkout == 200 ? ordered.contains(first) && !inCart.contains(first) : inCart.contains(first) && ordered.isEmpty();
            boolean addKept = add != 200 || (ordered.contains(added) ^ inCart.contains(added));
            boolean stockOk = stockOf(first) == (checkout == 200 ? 8 : 10);
            if (!(statusesOk && firstKept && addKept && stockOk)) {
                problems.add("round " + i + ": checkout " + checkout + ", add " + add + ", ordered " + ordered.size()
                        + " lines, in cart " + inCart.size() + " lines, first kept " + firstKept + ", add kept " + addKept
                        + ", stock ok " + stockOk);
            }
            if (checkout == 200) {
                checkoutOutOfTheWay++;
            } else {
                checkoutRefused++;
            }
        }

        assertThat(problems).isEmpty();
        // Informational: both outcomes are fine, so they are not asserted
        System.out.println("add during checkout: " + checkoutOutOfTheWay + " checkouts went through (the add made a new cart), "
                + checkoutRefused + " were refused (the add got in first)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"remove", "update to 3", "update to 0", "clear"})
    void changeDuringCheckout_neverEndsAsAServerErrorAndTheStockMatchesTheOrder(String change) throws Exception {
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            String first = createProduct(seller, 100.0, 0.0, 10);
            String second = createProduct(seller, 50.0, 0.0, 10);
            String email = uniqueEmail();
            fillCart(email, new Line(first, 2), new Line(second, 1));
            Callable<Integer> other = () -> {
                return switch (change) {
                    case "remove" -> deleteWithBody("/cart-service/item", bearer(email), Map.of("productId", second))
                            .andReturn().getResponse().getStatus();
                    case "update to 3" -> mvc.perform(put("/cart-service/item").header("Authorization", bearer(email))
                            .param("productId", first).param("quantity", "3")).andReturn().getResponse().getStatus();
                    case "update to 0" -> mvc.perform(put("/cart-service/item").header("Authorization", bearer(email))
                            .param("productId", second).param("quantity", "0")).andReturn().getResponse().getStatus();
                    default -> mvc.perform(delete("/cart-service/clear").header("Authorization", bearer(email)))
                            .andReturn().getResponse().getStatus();
                };
            };

            List<Integer> statuses = Concurrently.run(List.of(checkoutStatus(email), other));

            int checkout = statuses.get(0);
            int changeStatus = statuses.get(1);
            Map<String, Integer> ordered = inTransaction(() -> {
                Map<String, Integer> quantities = new java.util.HashMap<>();
                orderRepository.findAllOrdersByUserId(email).forEach(order -> order.getOrderItems()
                        .forEach(item -> quantities.merge(item.getProductId(), item.getQuantity(), Integer::sum)));
                return quantities;
            });
            int orderedFirst = ordered.getOrDefault(first, 0);
            int orderedSecond = ordered.getOrDefault(second, 0);
            boolean statusesOk = (checkout == 200 || checkout == 409 || checkout == 404)
                    && (changeStatus == 200 || changeStatus == 404 || changeStatus == 405 || changeStatus == 409);
            boolean stockOk = stockOf(first) == 10 - orderedFirst && stockOf(second) == 10 - orderedSecond;
            boolean ordersOk = checkout == 200 ? !ordered.isEmpty() : ordered.isEmpty();
            if (!(statusesOk && stockOk && ordersOk)) {
                problems.add("round " + i + ": checkout " + checkout + ", " + change + " " + changeStatus + ", ordered "
                        + orderedFirst + "/" + orderedSecond + ", stock ok " + stockOk);
            }
        }

        assertThat(problems).isEmpty();
    }
}
