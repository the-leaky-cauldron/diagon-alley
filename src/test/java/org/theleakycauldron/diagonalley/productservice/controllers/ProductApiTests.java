package org.theleakycauldron.diagonalley.productservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.theleakycauldron.diagonalley.outboxservice.repositories.DiagonAlleyRDBOutboxRepository;
import org.theleakycauldron.diagonalley.productservice.entities.ProductJpaEntity;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;
import org.springframework.beans.factory.annotation.Autowired;

class ProductApiTests extends AbstractApiTests {

    @Autowired
    private DiagonAlleyRDBOutboxRepository outboxRepository;

    private final String user = uniqueEmail();

    private ProductJpaEntity reload(String uuid) {
        return productRepository.findByUuid(UUID.fromString(uuid)).orElseThrow();
    }

    private ResultActions updateAt(String path, Map<String, Object> body) throws Exception {
        return mvc.perform(put(path)
                .header("Authorization", bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(body)));
    }

    // ---- working behaviour ----

    @Test
    void createCategory_returns201() throws Exception {
        mvc.perform(post("/product-service/category")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("category", unique("category")))))
                .andExpect(status().isCreated());
    }

    @Test
    void createProduct_returns201AndStoresProductAndOutboxRow() throws Exception {
        String category = createCategory(user, unique("category"));
        String name = unique("product");

        ResultActions result = mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(name, category, 250.0, 10.0))))
                .andExpect(status().isCreated());

        String uuid = body(result).get("uuid").asText();
        ProductJpaEntity stored = reload(uuid);
        assertThat(stored.getName()).isEqualTo(name);
        assertThat(stored.getPrice().getAmount()).isEqualTo(250.0);
        assertThat(stored.getPrice().getDiscount()).isEqualTo(10.0);
        assertThat(outboxRepository.findByUuid(UUID.fromString(uuid))).isPresent();
    }

    @Disabled("N1: DELETE /product-service/product cannot read its own request body (500 for every body)")
    @Test
    void deleteProduct_marksProductDeleted() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", uuid))
                .andExpect(status().isOk());

        assertThat(reload(uuid).isDeleted()).isTrue();
    }

    @Test
    void createProduct_withMissingName_returns400() throws Exception {
        String category = createCategory(user, unique("category"));
        Map<String, Object> request = new HashMap<>(productRequest(unique("product"), category, 10.0, 0.0));
        request.remove("name");

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isBadRequest());
    }

    // ---- B3: duplicates ----

    @Disabled("B3: duplicate category answers 200 instead of 409")
    @Test
    void createCategory_whenDuplicate_returns409() throws Exception {
        String category = createCategory(user, unique("category"));

        mvc.perform(post("/product-service/category")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("category", category))))
                .andExpect(status().isConflict());
    }

    @Disabled("B3: duplicate product answers 200 instead of 409")
    @Test
    void createProduct_whenDuplicate_returns409() throws Exception {
        String category = createCategory(user, unique("category"));
        Map<String, Object> request = productRequest(unique("product"), category, 10.0, 0.0);
        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isCreated());

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isConflict());
    }

    // ---- B4: not-found and unexpected errors ----

    @Disabled("B4: outbox advice's RuntimeException handler answers first, so 404 becomes 500")
    @Test
    void createProduct_withUnknownCategory_returns404() throws Exception {
        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(unique("product"), unique("no-such-category"), 10.0, 0.0))))
                .andExpect(status().isNotFound());
    }

    @Disabled("N1/B4: delete cannot read its body yet; after that an unknown product must answer 404, not 500")
    @Test
    void deleteProduct_whenUnknown_returns404() throws Exception {
        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Disabled("B4: outbox advice's RuntimeException handler answers first, so 404 becomes 500")
    @Test
    void updateProduct_whenUnknown_returns404() throws Exception {
        updateAt("/product-service/category", Map.of("uuid", UUID.randomUUID().toString(), "description", "x"))
                .andExpect(status().isNotFound());
    }

    @Disabled("B4: unexpected error answers 500 but with the exception message in the body")
    @Test
    void searchProduct_whenSearchFails_returns500WithoutLeakingMessage() throws Exception {
        when(elasticProductRepository.findProductByTagsEquals(anyList()))
                .thenThrow(new IllegalStateException("secret-internal-detail"));

        ResultActions result = mvc.perform(get("/product-service/product")
                        .header("Authorization", bearer(user))
                        .param("query", "wand"))
                .andExpect(status().isInternalServerError());

        assertThat(result.andReturn().getResponse().getContentAsString()).doesNotContain("secret-internal-detail");
    }

    @Disabled("B4: HttpMessageNotReadableException is a RuntimeException, so the catch-all answers 500 instead of 400")
    @Test
    void createProduct_withMalformedJson_returns400() throws Exception {
        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad"))
                .andExpect(status().isBadRequest());
    }

    // ---- B5 ----

    @Disabled("N1/B5: delete cannot read its body yet; after that a second delete needs a 409 handler")
    @Test
    void deleteProduct_twice_returns409() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);
        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", uuid)).andExpect(status().isOk());

        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", uuid))
                .andExpect(status().isConflict());
    }

    @Disabled("N1/B5: delete cannot read its body yet; after that a malformed UUID must answer 400, not 500")
    @Test
    void deleteProduct_withMalformedUuid_returns400() throws Exception {
        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    // ---- C7: price and manufacturer updates ----

    @Test
    void updateProduct_price_isStored() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/category", Map.of("uuid", uuid, "price", 150.0, "discount", 5.0))
                .andExpect(status().isOk());

        ProductJpaEntity stored = reload(uuid);
        assertThat(stored.getPrice().getAmount()).isEqualTo(150.0);
        assertThat(stored.getPrice().getDiscount()).isEqualTo(5.0);
    }

    @Test
    void updateProduct_manufacturer_isStored() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);
        String newMaker = unique("new-maker");

        updateAt("/product-service/category", Map.of("uuid", uuid, "manufacturer", newMaker))
                .andExpect(status().isOk());

        assertThat(reload(uuid).getManufacturer().getName()).isEqualTo(newMaker);
    }

    // ---- C8 ----

    @Disabled("C8: there is no PUT /product-service/product, only the misnamed PUT /category")
    @Test
    void putProduct_updatesProduct() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/product", Map.of("uuid", uuid, "description", "changed description"))
                .andExpect(status().isOk());

        assertThat(reload(uuid).getDescription()).isEqualTo("changed description");
    }

    // ---- C12 ----

    @Disabled("C12: a negative price is accepted")
    @Test
    void createProduct_withNegativePrice_returns400() throws Exception {
        String category = createCategory(user, unique("category"));

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(unique("product"), category, -5.0, 0.0))))
                .andExpect(status().isBadRequest());
    }
}
