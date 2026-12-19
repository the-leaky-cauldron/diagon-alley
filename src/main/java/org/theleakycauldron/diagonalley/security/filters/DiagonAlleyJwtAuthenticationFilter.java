package org.theleakycauldron.diagonalley.security.filters;

import java.io.IOException;
import java.util.Collections;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class DiagonAlleyJwtAuthenticationFilter extends OncePerRequestFilter{

    @Value("${jwt.secret}")
    private String jwtSecret;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        
        String jwt = request.getHeader("Authorization");

        if((jwt == null || jwt.isEmpty()) && request.getAttribute("JWT_TOKEN") == null){

            filterChain.doFilter(request, response);
            return;

        }

        // forwarded request
        else if(request.getAttribute("JWT_TOKEN") != null) {

            jwt = (String) request.getAttribute("JWT_TOKEN");

        }

        jwt = jwt.replace("Bearer ", "");

        request.setAttribute("JWT_TOKEN", jwt);

        // Outside the try: a bad server secret is a server error, not a bad token
        SecretKey secretKey = getSecretKey();

        String email;
        try {
            Claims claims = Jwts.parser()
                                .verifyWith(secretKey)
                                .build()
                                .parseSignedClaims(jwt)
                                .getPayload();

            // A token that never expires, or names nobody, is not accepted
            if(claims.getExpiration() == null) {
                throw new JwtException("JWT has no expiry");
            }
            email = claims.get("email", String.class);
            if(email == null || email.isBlank()) {
                throw new JwtException("JWT has no email");
            }
        } catch (JwtException | IllegalArgumentException e) {
            // Never log the token itself
            log.debug("Rejected an invalid JWT: {}", e.getClass().getSimpleName());
            rejectAsUnauthorized(response);
            return;
        }

        // Creating Authentication token and setting in SecurityContextHolder

        Authentication authentication = new UsernamePasswordAuthenticationToken(email, null, Collections.emptyList());

        SecurityContextHolder.getContext().setAuthentication(authentication);

        filterChain.doFilter(request, response);
    }

    // The status is set directly. sendError would go through /error, where the filter does not run and security answers 403.
    private void rejectAsUnauthorized(HttpServletResponse response) {
        SecurityContextHolder.clearContext();
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader("WWW-Authenticate", "Bearer");
    }

    private SecretKey getSecretKey() {
        return Keys.hmacShaKeyFor(jwtSecret.getBytes());
    }
    
}
