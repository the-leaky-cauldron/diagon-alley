package org.theleakycauldron.diagonalley.inventoryservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.theleakycauldron.diagonalley.inventoryservice.repositories.DiagonAlleyRDBStockRepository;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

/**
 * Step 5a: a product and its stock row are saved in one transaction. The spy gives this class its own
 * Spring context, so it needs its own database too.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:stock_creation_tests;DB_CLOSE_DELAY=-1")
class StockCreationAtomicityTests extends AbstractApiTests {

    @MockitoSpyBean
    private DiagonAlleyRDBStockRepository stockRepositorySpy;

    private final String user = uniqueEmail();

    @AfterEach
    void stopFailing() {
        reset(stockRepositorySpy);
    }

    private org.springframework.test.web.servlet.ResultActions postProduct(Map<String, Object> request) throws Exception {
        return mvc.perform(post("/product-service/product")
                .header("Authorization", bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(request)));
    }

    @Test
    void createProduct_whenSavingTheStockFails_leavesNoProduct() throws Exception {
        String category = createCategory(user, unique("category"));
        String name = unique("product");
        Map<String, Object> request = new HashMap<>(productRequest(name, category, 100.0, 0.0, 5));

        doThrow(new DataAccessResourceFailureException("stock table unavailable"))
                .when(stockRepositorySpy).save(any());
        postProduct(request).andExpect(status().is5xxServerError());

        assertThat(productRepository.findByName(name)).isEmpty();

        // The same request works once saving the stock works, so the name was not left taken
        reset(stockRepositorySpy);
        postProduct(request).andExpect(status().isCreated());
        assertThat(productRepository.findByName(name)).isPresent();
    }
}
