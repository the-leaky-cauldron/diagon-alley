package org.theleakycauldron.diagonalley.inventoryservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;
import org.theleakycauldron.diagonalley.support.Concurrently;

/**
 * Step 5a: the stock endpoints, the stock of a new product, and the stock checks when filling a cart.
 * Stock is only ever read through {@code GET /inventory-service/stock/{id}}.
 */
class InventoryApiTests extends AbstractApiTests {

    private final String user = uniqueEmail();

    private ResultActions postProduct(Map<String, Object> request) throws Exception {
        return mvc.perform(post("/product-service/product")
                .header("Authorization", bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(request)));
    }

    private Map<String, Object> newProductRequest() throws Exception {
        String category = createCategory(user, unique("category"));
        return new HashMap<>(productRequest(unique("product"), category, 100.0, 0.0));
    }

    private void deleteProduct(String uuid) throws Exception {
        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", uuid)).andExpect(status().isOk());
    }

    // ---- GET /stock/{productId} ----

    @Test
    @Disabled("5a: stock")
    void getStock_returnsTheProductIdAndTheAvailableQuantity() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);

        getStock(product)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(product))
                .andExpect(jsonPath("$.availableQuantity").value(5));
    }

    @Test
    @Disabled("5a: stock")
    void getStock_forAnUnknownProduct_returns404() throws Exception {
        // A known product answers, so a 404 cannot just mean that the path does not exist
        assertThat(stockOf(createProduct(user, 100.0, 0.0, 1))).isEqualTo(1);

        getStock(UUID.randomUUID().toString()).andExpect(status().isNotFound());
    }

    @Test
    @Disabled("5a: stock")
    void getStock_forADeletedProduct_returns404() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 3);
        assertThat(stockOf(product)).isEqualTo(3);
        deleteProduct(product);

        getStock(product).andExpect(status().isNotFound());
    }

    @Test
    @Disabled("5a: stock")
    void getStock_withAMalformedId_returns400() throws Exception {
        getStock("not-a-uuid").andExpect(status().isBadRequest());
    }

    @Test
    void getStock_withoutAToken_isRejected() throws Exception {
        // Guard: passes today because every unknown path needs a token. It must stay true once the endpoint exists
        mvc.perform(get("/inventory-service/stock/" + UUID.randomUUID()))
                .andExpect(status().isForbidden());
    }

    // ---- POST /stock/{productId}/adjust ----

    @Test
    @Disabled("5a: stock")
    void adjust_addsToTheStockAndReturnsTheNewQuantity() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);

        adjustStock(product, 5)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(product))
                .andExpect(jsonPath("$.availableQuantity").value(10));

        assertThat(stockOf(product)).isEqualTo(10);
    }

    @Test
    @Disabled("5a: stock")
    void adjust_withANegativeChange_removesFromTheStock() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);

        adjustStock(product, -2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(3));

        assertThat(stockOf(product)).isEqualTo(3);
    }

    @Test
    @Disabled("5a: stock")
    void adjust_downToExactlyZero_isAllowed() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 4);

        adjustStock(product, -4)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(0));
    }

    @Test
    @Disabled("5a: stock")
    void adjust_belowZero_returns409AndChangesNothing() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 4);

        adjustStock(product, -5).andExpect(status().isConflict());

        assertThat(stockOf(product)).isEqualTo(4);
    }

    @Test
    @Disabled("5a: stock")
    void adjust_byTheLargestAllowedChange_isAccepted() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 0);

        adjustStock(product, 1_000_000)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(1_000_000));
        adjustStock(product, -1_000_000)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"change\": null}", "{\"change\": 0}", "{\"change\": 1000001}", "{\"change\": -1000001}"})
    @Disabled("5a: stock")
    void adjust_withAMissingZeroOrTooLargeChange_returns400AndChangesNothing(String requestBody) throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        // A valid change works, so the 400 below is about the body and not about a missing path
        adjustStock(product, 1).andExpect(status().isOk());

        adjustStockWithBody(product, requestBody).andExpect(status().isBadRequest());

        assertThat(stockOf(product)).isEqualTo(6);
    }

    @Test
    @Disabled("5a: stock")
    void adjust_forAnUnknownProduct_returns404() throws Exception {
        assertThat(stockOf(createProduct(user, 100.0, 0.0, 1))).isEqualTo(1);

        adjustStock(UUID.randomUUID().toString(), 1).andExpect(status().isNotFound());
    }

    @Test
    @Disabled("5a: stock")
    void adjust_forADeletedProduct_returns404() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 3);
        adjustStock(product, 1).andExpect(status().isOk());
        deleteProduct(product);

        adjustStock(product, 1).andExpect(status().isNotFound());
    }

    @Test
    @Disabled("5a: stock")
    void adjust_withAMalformedId_returns400() throws Exception {
        adjustStock("not-a-uuid", 1).andExpect(status().isBadRequest());
    }

    @Test
    void adjust_withoutAToken_isRejected() throws Exception {
        // Guard, as for the GET: passes today and must stay true
        mvc.perform(post("/inventory-service/stock/" + UUID.randomUUID() + "/adjust")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"change\": 1}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @Disabled("5a: stock")
    void adjust_manyAtTheSameMoment_losesNoChange() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 0);

        List<Callable<Integer>> adds = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            adds.add(() -> adjustStock(product, 1).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = Concurrently.run(adds);

        assertThat(statuses).containsOnly(200);
        assertThat(stockOf(product)).isEqualTo(20);
    }

    @Test
    @Disabled("5a: stock")
    void adjust_removingMoreThanThereIsAtTheSameMoment_neverGoesBelowZero() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);

        List<Callable<Integer>> removals = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            removals.add(() -> adjustStock(product, -1).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = Concurrently.run(removals);

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(5);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(7);
        assertThat(stockOf(product)).isZero();
    }

    // ---- POST /product-service/product with stock ----

    @Test
    @Disabled("5a: stock")
    void createProduct_withStock_startsWithThatStock() throws Exception {
        Map<String, Object> request = newProductRequest();
        request.put("stock", 7);

        String uuid = body(postProduct(request).andExpect(status().isCreated())).get("uuid").asText();

        assertThat(stockOf(uuid)).isEqualTo(7);
    }

    @Test
    @Disabled("5a: stock")
    void createProduct_withoutStock_startsAtZero() throws Exception {
        Map<String, Object> request = newProductRequest();
        request.remove("stock");

        String uuid = body(postProduct(request).andExpect(status().isCreated())).get("uuid").asText();

        assertThat(stockOf(uuid)).isZero();
    }

    @Test
    @Disabled("5a: stock")
    void createProduct_withZeroStock_startsAtZero() throws Exception {
        Map<String, Object> request = newProductRequest();
        request.put("stock", 0);

        String uuid = body(postProduct(request).andExpect(status().isCreated())).get("uuid").asText();

        assertThat(stockOf(uuid)).isZero();
    }

    @Test
    @Disabled("5a: stock")
    void createProduct_withNegativeStock_returns400() throws Exception {
        Map<String, Object> valid = newProductRequest();
        valid.put("stock", 1);
        // The same request with a valid stock is accepted, so the 400 below is about the stock
        postProduct(valid).andExpect(status().isCreated());

        Map<String, Object> request = newProductRequest();
        request.put("stock", -1);

        postProduct(request).andExpect(status().isBadRequest());
    }

    @Test
    @Disabled("5a: stock")
    void editingAProduct_doesNotChangeItsStock() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 9);

        mvc.perform(put("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("uuid", product, "price", 250.0, "description", "a new description"))))
                .andExpect(status().isOk());

        assertThat(stockOf(product)).isEqualTo(9);
        assertThat(productRepository.findByUuid(UUID.fromString(product)).orElseThrow().getDescription())
                .isEqualTo("a new description");
    }

    @Test
    @Disabled("5a: stock")
    void editingAProductWhileStockChanges_doesNotPutBackAnOldStock() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 0);

        List<Callable<Integer>> work = new ArrayList<>();
        work.add(() -> {
            int last = 0;
            for (int i = 0; i < 15; i++) {
                last = mvc.perform(put("/product-service/product")
                                .header("Authorization", bearer(user))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json(Map.of("uuid", product, "description", "edit " + i, "price", 100.0 + i))))
                        .andReturn().getResponse().getStatus();
                if (last != 200) {
                    return last;
                }
            }
            return last;
        });
        work.add(() -> {
            int last = 0;
            for (int i = 0; i < 15; i++) {
                last = adjustStock(product, 1).andReturn().getResponse().getStatus();
                if (last != 200) {
                    return last;
                }
            }
            return last;
        });
        List<Integer> statuses = Concurrently.run(work);

        assertThat(statuses).containsOnly(200);
        assertThat(stockOf(product)).isEqualTo(15);
    }

    // ---- POST/PUT /cart-service/item: stock checks, nothing reserved ----

    @Test
    void addItem_upToTheAvailableQuantity_works() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        String buyer = uniqueEmail();

        addToCart(bearer(buyer), product, 5, 100.0).andExpect(status().isOk());

        assertThat(storedCartItems(buyer)).extracting(StoredItem::quantity).containsExactly(5);
    }

    @Test
    @Disabled("5a: stock")
    void addItem_beyondTheAvailableQuantity_returns409AndLeavesTheCartAlone() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        String other = createProduct(user, 100.0, 0.0, 5);
        String buyer = uniqueEmail();
        fillCart(buyer, new Line(other, 1));

        addToCart(bearer(buyer), product, 6, 100.0).andExpect(status().isConflict());

        assertThat(storedCartItems(buyer)).extracting(StoredItem::productId).containsExactly(other);
    }

    @Test
    @Disabled("5a: stock")
    void addItem_ofAProductWithoutStock_returns409() throws Exception {
        Map<String, Object> request = newProductRequest();
        request.remove("stock");
        String product = body(postProduct(request).andExpect(status().isCreated())).get("uuid").asText();
        String buyer = uniqueEmail();

        addToCart(bearer(buyer), product, 1, 100.0).andExpect(status().isConflict());

        assertThat(storedCartItems(buyer)).isNullOrEmpty();
    }

    @Test
    @Disabled("5a: stock")
    void addItem_checksThePlusWhatIsAlreadyInTheCart() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        String buyer = uniqueEmail();
        fillCart(buyer, new Line(product, 3));

        addToCart(bearer(buyer), product, 3, 100.0).andExpect(status().isConflict());

        assertThat(storedCartItems(buyer)).extracting(StoredItem::quantity).containsExactly(3);
        addToCart(bearer(buyer), product, 2, 100.0).andExpect(status().isOk());
        assertThat(storedCartItems(buyer)).extracting(StoredItem::quantity).containsExactly(5);
    }

    @Test
    @Disabled("5a: stock")
    void updateItem_beyondTheAvailableQuantity_returns409AndLeavesTheCartAlone() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        String buyer = uniqueEmail();
        fillCart(buyer, new Line(product, 2));

        mvc.perform(put("/cart-service/item")
                        .header("Authorization", bearer(buyer))
                        .param("userId", buyer).param("productId", product).param("quantity", "6"))
                .andExpect(status().isConflict());

        assertThat(storedCartItems(buyer)).extracting(StoredItem::quantity).containsExactly(2);
    }

    @Test
    void updateItem_toExactlyTheAvailableQuantity_works() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        String buyer = uniqueEmail();
        fillCart(buyer, new Line(product, 2));

        mvc.perform(put("/cart-service/item")
                        .header("Authorization", bearer(buyer))
                        .param("userId", buyer).param("productId", product).param("quantity", "5"))
                .andExpect(status().isOk());

        assertThat(storedCartItems(buyer)).extracting(StoredItem::quantity).containsExactly(5);
    }

    @Test
    @Disabled("5a: stock")
    void updateItem_toZero_removesTheLineEvenWhenStockRanOut() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        String buyer = uniqueEmail();
        fillCart(buyer, new Line(product, 2));
        adjustStock(product, -5).andExpect(status().isOk());

        mvc.perform(put("/cart-service/item")
                        .header("Authorization", bearer(buyer))
                        .param("userId", buyer).param("productId", product).param("quantity", "0"))
                .andExpect(status().isOk());

        assertThat(storedCartItems(buyer)).isEmpty();
    }

    @Test
    @Disabled("5a: stock")
    void cartLines_reserveNothing() throws Exception {
        String product = createProduct(user, 100.0, 0.0, 5);
        String first = uniqueEmail();
        String second = uniqueEmail();

        addToCart(bearer(first), product, 5, 100.0).andExpect(status().isOk());
        addToCart(bearer(second), product, 5, 100.0).andExpect(status().isOk());

        assertThat(stockOf(product)).isEqualTo(5);
    }
}
