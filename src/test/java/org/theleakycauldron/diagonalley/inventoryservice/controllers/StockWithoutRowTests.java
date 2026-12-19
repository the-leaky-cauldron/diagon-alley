package org.theleakycauldron.diagonalley.inventoryservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.theleakycauldron.diagonalley.inventoryservice.repositories.DiagonAlleyRDBStockRepository;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;
import org.theleakycauldron.diagonalley.support.Concurrently;

/** Step 5a: a product from before stock existed has no stock row. It counts as 0, and adjusting creates the row. */
class StockWithoutRowTests extends AbstractApiTests {

    @Autowired
    private DiagonAlleyRDBStockRepository stockRepository;

    private final String user = uniqueEmail();

    // Stock is only created together with a product, so the row of a product is removed to look like old data
    private String productWithoutStockRow() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        UUID uuid = UUID.fromString(product);
        stockRepository.findAll().stream()
                .filter(stock -> stock.getProductId().equals(uuid))
                .forEach(stockRepository::delete);
        return product;
    }

    @Test
    void getStock_ofAProductWithoutARow_isZero() throws Exception {
        String product = productWithoutStockRow();

        getStock(product)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(0));
    }

    @Test
    void addItem_ofAProductWithoutARow_returns409() throws Exception {
        String product = productWithoutStockRow();
        String buyer = uniqueEmail();

        addToCart(bearer(buyer), product, 1, 100.0).andExpect(status().isConflict());
    }

    @Test
    void adjust_removingFromAProductWithoutARow_returns409() throws Exception {
        String product = productWithoutStockRow();

        adjustStock(product, -1).andExpect(status().isConflict());

        assertThat(stockOf(product)).isZero();
    }

    @Test
    void adjust_addingToAProductWithoutARow_createsIt() throws Exception {
        String product = productWithoutStockRow();

        adjustStock(product, 3)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(3));

        assertThat(stockOf(product)).isEqualTo(3);
        adjustStock(product, 2).andExpect(jsonPath("$.availableQuantity").value(5));
    }

    @Test
    void adjust_manyAtTheSameMomentOnAProductWithoutARow_losesNoChange() throws Exception {
        for (int round = 0; round < 10; round++) {
            String product = productWithoutStockRow();
            List<Callable<Integer>> adds = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                adds.add(() -> adjustStock(product, 1).andReturn().getResponse().getStatus());
            }

            List<Integer> statuses = Concurrently.run(adds);

            assertThat(statuses).containsOnly(200);
            assertThat(stockOf(product)).isEqualTo(6);
        }
    }
}
