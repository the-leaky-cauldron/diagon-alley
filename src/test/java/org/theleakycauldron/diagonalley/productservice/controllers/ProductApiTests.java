package org.theleakycauldron.diagonalley.productservice.controllers;

import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBManufacturerRepository;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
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

    @Test
    void createCategory_whenDuplicate_returns409() throws Exception {
        String category = createCategory(user, unique("category"));

        mvc.perform(post("/product-service/category")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("category", category))))
                .andExpect(status().isConflict());
    }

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

    @Test
    void createProduct_withUnknownCategory_returns404() throws Exception {
        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(unique("product"), unique("no-such-category"), 10.0, 0.0))))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteProduct_whenUnknown_returns404() throws Exception {
        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateProduct_whenUnknown_returns404() throws Exception {
        updateAt("/product-service/category", Map.of("uuid", UUID.randomUUID().toString(), "description", "x"))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateProduct_withoutUuidOrName_returns400() throws Exception {
        updateAt("/product-service/product", Map.of("description", "x"))
                .andExpect(status().isBadRequest());
    }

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

    @Test
    void createProduct_withMalformedJson_returns400() throws Exception {
        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad"))
                .andExpect(status().isBadRequest());
    }

    // ---- B5 ----

    @Test
    void deleteProduct_twice_returns409() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);
        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", uuid)).andExpect(status().isOk());

        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", uuid))
                .andExpect(status().isConflict());
    }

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

    @Test
    void putProduct_updatesProduct() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/product", Map.of("uuid", uuid, "description", "changed description"))
                .andExpect(status().isOk());

        assertThat(reload(uuid).getDescription()).isEqualTo("changed description");
    }

    // ---- C12 ----

    @Test
    void createProduct_withNegativePrice_returns400() throws Exception {
        String category = createCategory(user, unique("category"));

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(unique("product"), category, -5.0, 0.0))))
                .andExpect(status().isBadRequest());
    }

    // ---- B5, C7, C8, C12: new behaviour ----

    @Autowired
    private DiagonAlleyRDBManufacturerRepository manufacturerRepository;

    private String createProductWithManufacturer(String manufacturer) throws Exception {
        String category = createCategory(user, unique("category"));
        Map<String, Object> request = new HashMap<>(productRequest(unique("product"), category, 100.0, 0.0));
        request.put("manufacturer", manufacturer);
        ResultActions result = mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isCreated());
        return body(result).get("uuid").asText();
    }

    @Test
    void createProduct_twoProductsWithOneManufacturerName_shareOneManufacturerRow() throws Exception {
        String maker = unique("shared-maker");

        String first = createProductWithManufacturer(maker);
        String second = createProductWithManufacturer(maker);

        long rows = manufacturerRepository.findAll().stream().filter(m -> maker.equals(m.getName())).count();
        assertThat(rows).isEqualTo(1);
        assertThat(inTransaction(() -> reload(first).getManufacturer().getId()))
                .isEqualTo(inTransaction(() -> reload(second).getManufacturer().getId()));
    }

    @Test
    void deleteProduct_leavesTheManufacturerItSharesWithAnotherProduct() throws Exception {
        String maker = unique("shared-maker");
        String first = createProductWithManufacturer(maker);
        String second = createProductWithManufacturer(maker);

        deleteWithBody("/product-service/product", bearer(user), Map.of("uuid", first)).andExpect(status().isOk());

        assertThat(manufacturerRepository.findByName(maker)).isPresent();
        assertThat(inTransaction(() -> reload(second).getManufacturer().getName())).isEqualTo(maker);
    }

    @Test
    void removingOneProductRow_doesNotRemoveTheManufacturerAnotherProductUses() throws Exception {
        String maker = unique("shared-maker");
        String first = createProductWithManufacturer(maker);
        String second = createProductWithManufacturer(maker);

        inTransaction(() -> {
            outboxRepository.findByUuid(UUID.fromString(first)).ifPresent(outboxRepository::delete);
            productRepository.delete(reload(first));
            return null;
        });

        assertThat(manufacturerRepository.findByName(maker)).isPresent();
        assertThat(inTransaction(() -> reload(second).getManufacturer().getName())).isEqualTo(maker);
    }

    @Test
    void updateProduct_manufacturerNameOfAnotherProduct_reusesThatManufacturer() throws Exception {
        String maker = unique("shared-maker");
        String first = createProductWithManufacturer(maker);
        String second = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/product", Map.of("uuid", second, "manufacturer", maker)).andExpect(status().isOk());

        assertThat(manufacturerRepository.findAll().stream().filter(m -> maker.equals(m.getName())).count()).isEqualTo(1);
        assertThat(inTransaction(() -> reload(second).getManufacturer().getId()))
                .isEqualTo(inTransaction(() -> reload(first).getManufacturer().getId()));
    }

    @Test
    void putCategory_stillUpdatesAProduct_asADeprecatedAlias() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/category", Map.of("uuid", uuid, "description", "through the old path"))
                .andExpect(status().isOk());

        assertThat(reload(uuid).getDescription()).isEqualTo("through the old path");
    }

    @Test
    void putProduct_withMalformedUuid_returns400() throws Exception {
        updateAt("/product-service/product", Map.of("uuid", "not-a-uuid", "description", "x"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putProduct_withNegativePrice_returns400() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/product", Map.of("uuid", uuid, "price", -1.0)).andExpect(status().isBadRequest());

        assertThat(reload(uuid).getPrice().getAmount()).isEqualTo(100.0);
    }

    @Test
    void putProduct_withZeroPrice_meansNotGiven() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/product", Map.of("uuid", uuid, "price", 0.0, "description", "only text"))
                .andExpect(status().isOk());

        assertThat(reload(uuid).getPrice().getAmount()).isEqualTo(100.0);
        assertThat(reload(uuid).getDescription()).isEqualTo("only text");
    }

    @ParameterizedTest
    @ValueSource(doubles = {-1.0, 100.0, 150.0})
    void putProduct_withDiscountOutsideZeroToBelowHundred_returns400(double discount) throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        updateAt("/product-service/product", Map.of("uuid", uuid, "price", 50.0, "discount", discount))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(doubles = {-1.0, 100.0, 150.0})
    void createProduct_withDiscountOutsideZeroToBelowHundred_returns400(double discount) throws Exception {
        String category = createCategory(user, unique("category"));

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(unique("product"), category, 10.0, discount))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createProduct_withZeroPrice_returns400() throws Exception {
        String category = createCategory(user, unique("category"));

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(unique("product"), category, 0.0, 0.0))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createProduct_withoutTags_returns201() throws Exception {
        String category = createCategory(user, unique("category"));
        Map<String, Object> request = new HashMap<>(productRequest(unique("product"), category, 10.0, 0.0));
        request.remove("tags");

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isCreated());
    }

    @Test
    void createProduct_withAnImageUrlThatIsNotHttp_returns400() throws Exception {
        String category = createCategory(user, unique("category"));
        Map<String, Object> request = new HashMap<>(productRequest(unique("product"), category, 10.0, 0.0));
        request.put("imageUrl", "javascript:alert(1)");

        mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isBadRequest());
    }
}
