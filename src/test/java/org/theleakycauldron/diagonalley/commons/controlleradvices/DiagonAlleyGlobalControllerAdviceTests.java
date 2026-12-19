package org.theleakycauldron.diagonalley.commons.controlleradvices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.ResultActions;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

@ExtendWith(OutputCaptureExtension.class)
class DiagonAlleyGlobalControllerAdviceTests extends AbstractApiTests {

    private final String user = uniqueEmail();

    @Test
    void unsupportedMethod_returns405() throws Exception {
        mvc.perform(patch("/product-service/category").header("Authorization", bearer(user)))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void parameterOfTheWrongType_returns400() throws Exception {
        mvc.perform(put("/cart-service/item")
                        .header("Authorization", bearer(user))
                        .param("productId", UUID.randomUUID().toString())
                        .param("quantity", "not-a-number"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingRequiredParameter_returns400() throws Exception {
        mvc.perform(get("/payment/failure")).andExpect(status().isBadRequest());
    }

    @Test
    void unexpectedException_returns500AsProblemDetailWithGenericMessage(CapturedOutput output) throws Exception {
        when(elasticProductRepository.findProductByTagsEquals(anyList()))
                .thenThrow(new IllegalStateException("secret-internal-detail"));

        ResultActions result = mvc.perform(get("/product-service/product")
                        .header("Authorization", bearer(user))
                        .param("query", "wand"))
                .andExpect(status().isInternalServerError());

        assertThat(body(result).get("status").asInt()).isEqualTo(500);
        assertThat(body(result).get("detail").asText()).isEqualTo("An unexpected error occurred");
        assertThat(result.andReturn().getResponse().getContentAsString()).doesNotContain("secret-internal-detail");
        // The caller does not see the cause, so it has to be in the log
        assertThat(output.getAll()).contains("secret-internal-detail");
    }
}
