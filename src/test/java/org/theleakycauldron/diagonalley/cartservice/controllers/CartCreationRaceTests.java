package org.theleakycauldron.diagonalley.cartservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

/** Two first requests of one user arrive together. The database decides who creates the cart; both must succeed. */
class CartCreationRaceTests extends AbstractApiTests {

    private static final int ROUNDS = 15;

    @Test
    void getCart_twoFirstRequestsAtOnce_bothSucceed() throws Exception {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            String email = uniqueEmail();
            statuses.addAll(together(() -> getCart(bearer(email), email).andReturn().getResponse().getStatus()));
        }

        assertThat(statuses).hasSize(2 * ROUNDS).containsOnly(200);
    }

    @Test
    void addItem_twoFirstRequestsAtOnce_bothSucceedAndNothingIsLost() throws Exception {
        String seller = uniqueEmail();
        String first = createProduct(seller, 100.0, 0.0);
        String second = createProduct(seller, 50.0, 0.0);

        List<Integer> statuses = new ArrayList<>();
        List<Integer> lines = new ArrayList<>();
        for (int i = 0; i < ROUNDS; i++) {
            String email = uniqueEmail();
            statuses.addAll(together(
                    () -> addToCart(bearer(email), first, 1, 100.0).andReturn().getResponse().getStatus(),
                    () -> addToCart(bearer(email), second, 1, 50.0).andReturn().getResponse().getStatus()));
            lines.add(storedCartItems(email).size());
        }

        assertThat(statuses).hasSize(2 * ROUNDS).containsOnly(200);
        assertThat(lines).containsOnly(2);
    }

    private static <T> List<T> together(Callable<T> request) throws Exception {
        return together(request, request);
    }

    private static <T> List<T> together(Callable<T> one, Callable<T> two) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<T>> results = new ArrayList<>();
            for (Callable<T> request : List.of(one, two)) {
                results.add(pool.submit(() -> {
                    start.await();
                    return request.call();
                }));
            }
            List<T> answers = new ArrayList<>();
            for (Future<T> result : results) {
                answers.add(result.get());
            }
            return answers;
        } finally {
            pool.shutdownNow();
        }
    }
}
