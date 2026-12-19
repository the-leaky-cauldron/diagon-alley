package org.theleakycauldron.diagonalley.commons.controlleradvices;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

/**
 * MockMvc never leaves the servlet, so it cannot show this: when no handler answers an error, the
 * container re-dispatches to /error, the JWT filter does not run for that dispatch, and security
 * answers 403 instead of the real status. Only a real HTTP request shows it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:real_server_tests;DB_CLOSE_DELAY=-1")
class RealServerErrorStatusTests extends AbstractApiTests {

    @Autowired
    private TestRestTemplate http;

    private HttpHeaders authorized() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(tokenFor(uniqueEmail()));
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    @Test
    void validationError_returns400ToACallerWithAValidToken() {
        Map<String, Object> missingName = new HashMap<>(productRequest(unique("product"), unique("category"), 10.0, 0.0));
        missingName.remove("name");

        ResponseEntity<String> response = http.exchange("/product-service/product", HttpMethod.POST,
                new HttpEntity<>(missingName, authorized()), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void malformedJson_returns400ToACallerWithAValidToken() {
        ResponseEntity<String> response = http.exchange("/product-service/product", HttpMethod.POST,
                new HttpEntity<>("{bad", authorized()), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
