package org.theleakycauldron.diagonalley.security.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

class DiagonAlleyJwtAuthenticationFilterTests {

    private static final String SECRET = "unit-test-jwt-secret-long-enough-for-hmac-sha";
    private static final String OTHER_SECRET = "another-unit-test-secret-also-long-enough-123";

    private DiagonAlleyJwtAuthenticationFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain chain;
    private PrintStream originalOut;

    @BeforeEach
    void setUp() {
        filter = new DiagonAlleyJwtAuthenticationFilter();
        ReflectionTestUtils.setField(filter, "jwtSecret", SECRET);
        request = new MockHttpServletRequest("GET", "/cart-service");
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
        originalOut = System.out;
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        System.setOut(originalOut);
        SecurityContextHolder.clearContext();
    }

    @Test
    void doFilter_withoutAuthorizationHeader_continuesAnonymously() throws Exception {
        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "the request should continue down the chain");
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void doFilter_withValidToken_setsEmailAsUserAndContinues() throws Exception {
        request.addHeader("Authorization", "Bearer " + token(SECRET, "harry@hogwarts.test", 60_000));

        filter.doFilter(request, response, chain);

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(authentication);
        assertEquals("harry@hogwarts.test", authentication.getPrincipal());
        assertNotNull(chain.getRequest(), "the request should continue down the chain");
        assertEquals(200, response.getStatus());
    }

    @Test
    void doFilter_doesNotWriteTokenToStdout() throws Exception {
        String token = token(SECRET, "harry@hogwarts.test", 60_000);
        request.addHeader("Authorization", "Bearer " + token);
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));

        filter.doFilter(request, response, chain);

        assertFalse(captured.toString(StandardCharsets.UTF_8).contains(token));
    }

    @Test
    void doFilter_withExpiredToken_answers401AndStopsTheChain() throws Exception {
        request.addHeader("Authorization", "Bearer " + token(SECRET, "harry@hogwarts.test", -60_000));

        assertUnauthorized();
    }

    @Test
    void doFilter_withWrongSignature_answers401AndStopsTheChain() throws Exception {
        request.addHeader("Authorization", "Bearer " + token(OTHER_SECRET, "harry@hogwarts.test", 60_000));

        assertUnauthorized();
    }

    @Test
    void doFilter_withMalformedToken_answers401AndStopsTheChain() throws Exception {
        request.addHeader("Authorization", "Bearer this-is-not-a-jwt");

        assertUnauthorized();
    }

    @Test
    void doFilter_withTokenWithoutEmail_answers401() throws Exception {
        request.addHeader("Authorization", "Bearer " + rawToken(SECRET, null, new Date(System.currentTimeMillis() + 60_000)));

        assertUnauthorized();
    }

    @Test
    void doFilter_withBlankEmail_answers401() throws Exception {
        request.addHeader("Authorization", "Bearer " + rawToken(SECRET, "  ", new Date(System.currentTimeMillis() + 60_000)));

        assertUnauthorized();
    }

    @Test
    void doFilter_withTokenWithoutExpiry_answers401() throws Exception {
        request.addHeader("Authorization", "Bearer " + rawToken(SECRET, "harry@hogwarts.test", null));

        assertUnauthorized();
    }

    @Test
    void doFilter_withEmptyBearerToken_answers401() throws Exception {
        request.addHeader("Authorization", "Bearer ");

        assertUnauthorized();
    }

    @Test
    void doFilter_withRejectedToken_clearsAnExistingAuthentication() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("someone", null));
        request.addHeader("Authorization", "Bearer this-is-not-a-jwt");

        assertUnauthorized();
    }

    @Test
    void doFilter_withRejectedToken_doesNotUseSendError() throws Exception {
        request.addHeader("Authorization", "Bearer this-is-not-a-jwt");

        filter.doFilter(request, response, chain);

        // sendError would go through /error, where the filter does not run and security answers 403
        assertNull(response.getErrorMessage());
        assertEquals("Bearer", response.getHeader("WWW-Authenticate"));
    }

    private void assertUnauthorized() throws Exception {
        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertEquals("Bearer", response.getHeader("WWW-Authenticate"));
        assertNull(chain.getRequest(), "the request must not continue down the chain");
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    private String rawToken(String secret, String email, Date expiration) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        JwtBuilder builder = Jwts.builder().issuedAt(new Date(System.currentTimeMillis() - 120_000));
        if (email != null) {
            builder.claim("email", email);
        }
        if (expiration != null) {
            builder.expiration(expiration);
        }
        return builder.signWith(key).compact();
    }

    private String token(String secret, String email, long validForMillis) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .claim("email", email)
                .issuedAt(new Date(now - 120_000))
                .expiration(new Date(now + validForMillis))
                .signWith(key)
                .compact();
    }
}
