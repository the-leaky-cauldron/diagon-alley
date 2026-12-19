package org.theleakycauldron.diagonalley.cartservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.theleakycauldron.diagonalley.cartservice.entities.Cart;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;
import org.theleakycauldron.diagonalley.support.Concurrently;
import org.theleakycauldron.diagonalley.support.StripeFake;

/** Requests of one buyer that overlap must never make an order cheaper than its lines. */
class CartTotalRaceTests extends AbstractApiTests {

    private static final int ROUNDS = 60;

    private final String seller = uniqueEmail();

    @ParameterizedTest
    @ValueSource(strings = {"remove", "update"})
    void anAddAndAnotherChangeAtOnce_theOrderIsBilledForAllItsLines(String other) throws Exception {
        StripeFake.install(paymentService);
        String cheap = createProduct(seller, 10.0, 0.0);
        String second = createProduct(seller, 20.0, 0.0);
        String expensive = createProduct(seller, 5000.0, 0.0);
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            String buyer = uniqueEmail();
            fillCart(buyer, new Line(cheap, 1), new Line(second, 1));
            Callable<Integer> add = () -> addToCart(bearer(buyer), expensive, 1, 1.0).andReturn().getResponse().getStatus();
            Callable<Integer> change = other.equals("remove")
                    ? () -> deleteWithBody("/cart-service/item", bearer(buyer), Map.of("productId", second))
                            .andReturn().getResponse().getStatus()
                    : () -> mvc.perform(put("/cart-service/item").header("Authorization", bearer(buyer))
                            .param("productId", cheap).param("quantity", "2")).andReturn().getResponse().getStatus();

            List<Integer> statuses = Concurrently.run(List.of(add, change));
            checkoutAs(buyer);

            inTransaction(() -> {
                orderRepository.findAllOrdersByUserId(buyer).forEach(order -> {
                    double lines = order.getOrderItems().stream().mapToDouble(l -> l.getQuantity() * l.getUnitPrice()).sum();
                    if (lines != order.getBillAmount()) {
                        problems.add("statuses " + statuses + ": lines " + lines + ", billed " + order.getBillAmount());
                    }
                });
                return null;
            });
            if (!statuses.equals(List.of(200, 200))) {
                problems.add("statuses " + statuses);
            }
        }

        assertThat(problems).isEmpty();
    }

    @Test
    void checkout_billsTheLinesAndNotAStoredTotalThatIsWrong() throws Exception {
        StripeFake.install(paymentService);
        String product = createProduct(seller, 5000.0, 0.0);
        String buyer = uniqueEmail();
        fillCart(buyer, new Line(product, 2));
        Cart cart = cartRepository.findCartByUserId(buyer).orElseThrow();
        inTransaction(() -> {
            Cart stored = cartRepository.findById(cart.getId()).orElseThrow();
            stored.setTotalPrice(1.0);
            return cartRepository.save(stored);
        });

        checkoutAs(buyer);

        assertThat(orderRepository.findAllOrdersByUserId(buyer)).singleElement()
                .satisfies(order -> assertThat(order.getBillAmount()).isEqualTo(10000.0));
    }
}
