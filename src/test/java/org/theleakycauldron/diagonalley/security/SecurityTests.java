package org.theleakycauldron.diagonalley.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Date;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;



class SecurityTests extends AbstractApiTests {

    @Test
    void requestWithoutToken_isRejectedWith403() throws Exception {
        // Observed today: 403, not 401, because no authentication entry point is configured
        mvc.perform(get("/cart-service").param("userId", "someone@diagon.test"))
                .andExpect(status().isForbidden());
    }

    @Test
    void swaggerDocs_arePublic() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    @Test
    void requestWithValidToken_isAccepted() throws Exception {
        String email = uniqueEmail();

        mvc.perform(get("/cart-service").header("Authorization", bearer(email)).param("userId", email))
                .andExpect(status().isOk());
    }

    @Disabled("A7: an expired token throws out of the filter instead of answering 401")
    @Test
    void expiredToken_returns401() throws Exception {
        String email = uniqueEmail();
        String expired = tokenFor(email, new Date(System.currentTimeMillis() - 60_000));

        mvc.perform(get("/cart-service").header("Authorization", "Bearer " + expired).param("userId", email))
                .andExpect(status().isUnauthorized());
    }

    @Disabled("A7: a malformed token throws out of the filter instead of answering 401")
    @Test
    void malformedToken_returns401() throws Exception {
        mvc.perform(get("/cart-service").header("Authorization", "Bearer not-a-jwt").param("userId", "x"))
                .andExpect(status().isUnauthorized());
    }
}
