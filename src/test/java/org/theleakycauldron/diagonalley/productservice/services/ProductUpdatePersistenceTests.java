package org.theleakycauldron.diagonalley.productservice.services;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyUpdateProductRequestDTO;
import org.theleakycauldron.diagonalley.productservice.entities.ProductJpaEntity;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBManufacturerRepository;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBPriceRepository;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

/**
 * Calls the service directly, so no web request and no open Hibernate session surround the call,
 * and counts the rows left in the price and manufacturer tables.
 */
class ProductUpdatePersistenceTests extends AbstractApiTests {

    @Autowired
    private DiagonAlleyProductService productService;

    @Autowired
    private DiagonAlleyRDBPriceRepository priceRepository;

    @Autowired
    private DiagonAlleyRDBManufacturerRepository manufacturerRepository;

    private final String user = uniqueEmail();

    private DiagonAlleyUpdateProductRequestDTO.DiagonAlleyUpdateProductRequestDTOBuilder<?, ?> update(String uuid) {
        return DiagonAlleyUpdateProductRequestDTO.builder().uuid(UUID.fromString(uuid));
    }

    private ProductJpaEntity reload(String uuid) {
        return inTransaction(() -> {
            ProductJpaEntity product = productRepository.findByUuid(UUID.fromString(uuid)).orElseThrow();
            product.getManufacturer().getName();
            product.getPrice().getAmount();
            return product;
        });
    }

    @Test
    void updateProduct_outsideAWebRequest_changesThePrice() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);

        productService.updateProduct(update(uuid).price(150.0).discount(5.0).build());

        assertThat(reload(uuid).getPrice().getAmount()).isEqualTo(150.0);
    }

    @Test
    void updateProduct_price_doesNotLeaveTheOldPriceRowBehind() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);
        long before = priceRepository.count();

        productService.updateProduct(update(uuid).price(150.0).build());

        assertThat(priceRepository.count()).isEqualTo(before);
    }

    @Test
    void updateProduct_manufacturer_createsTheNewOneAndKeepsTheOldOne() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);
        String oldMaker = reload(uuid).getManufacturer().getName();
        String newMaker = unique("new-maker");

        productService.updateProduct(update(uuid).manufacturer(newMaker).build());

        assertThat(reload(uuid).getManufacturer().getName()).isEqualTo(newMaker);
        assertThat(manufacturerRepository.findByName(oldMaker)).isPresent();
    }

    @Test
    void updateProduct_manufacturer_reusesAnExistingOneByName() throws Exception {
        String first = createProduct(user, 100.0, 0.0);
        String second = createProduct(user, 100.0, 0.0);
        String sharedMaker = reload(first).getManufacturer().getName();
        long before = manufacturerRepository.count();

        productService.updateProduct(update(second).manufacturer(sharedMaker).build());

        assertThat(manufacturerRepository.count()).isEqualTo(before);
        assertThat(reload(second).getManufacturer().getId()).isEqualTo(reload(first).getManufacturer().getId());
    }

    @Test
    void updatePrice_overHttp_doesNotLeaveTheOldPriceRowBehind() throws Exception {
        String uuid = createProduct(user, 100.0, 0.0);
        long before = priceRepository.count();

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/product-service/category")
                        .header("Authorization", bearer(user))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(json(java.util.Map.of("uuid", uuid, "price", 150.0))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        assertThat(priceRepository.count()).isEqualTo(before);
    }
}
