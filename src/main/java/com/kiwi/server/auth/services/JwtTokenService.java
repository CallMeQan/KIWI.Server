package com.kiwi.server.auth.services;

import com.kiwi.server.auth.records.ParsedToken;
import com.kiwi.server.exception.UnauthorizedException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HS256 JWT implementation. The token carries the server-side session UUID
 * in the "sid" claim; signature, issuer, and expiry are always verified.
 */
public final class JwtTokenService implements TokenService {
    private static final Logger logger = LoggerFactory.getLogger(JwtTokenService.class);
    private static final String CLAIM_USERNAME = "username";
    private static final String CLAIM_SESSION_ID = "sid";
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final String issuer;

    public JwtTokenService(String secret, String issuer) {
        Objects.requireNonNull(secret, "secret");
        Objects.requireNonNull(issuer, "issuer");
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "JWT secret must be at least " + MIN_SECRET_BYTES + " UTF-8 bytes");
        }
        if (issuer.isBlank()) {
            throw new IllegalArgumentException("JWT issuer must not be blank");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.issuer = issuer;
    }

    @Override
    public String issue(long userId, String username, UUID sessionId,
                        Instant issuedAt, Instant expiresAt) {
        if (userId <= 0) {
            throw new IllegalArgumentException("User ID must be positive");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username must not be blank");
        }
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(issuedAt)) {
            throw new IllegalArgumentException("Token expiry must be after issue time");
        }

        logger.debug("Issuing JWT userId={} expiresAt={}", userId, expiresAt);
        return Jwts.builder()
                .issuer(issuer)
                .subject(Long.toString(userId))
                .claim(CLAIM_USERNAME, username)
                .claim(CLAIM_SESSION_ID, sessionId.toString())
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    @Override
    public ParsedToken parse(String token) {
        if (token == null || token.isBlank()) {
            logger.debug("JWT rejected: empty token");
            throw invalidToken();
        }

        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(issuer)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String subject = claims.getSubject();
            String username = claims.get(CLAIM_USERNAME, String.class);
            String sessionId = claims.get(CLAIM_SESSION_ID, String.class);
            Date issuedAt = claims.getIssuedAt();
            Date expiresAt = claims.getExpiration();

            if (subject == null || username == null || username.isBlank()
                    || sessionId == null || sessionId.isBlank()
                    || issuedAt == null || expiresAt == null) {
                throw invalidToken();
            }

            long userId = Long.parseLong(subject);
            UUID sessionUuid = UUID.fromString(sessionId);
            if (userId <= 0) {
                throw invalidToken();
            }

            return new ParsedToken(userId, username, sessionUuid,
                    issuedAt.toInstant(), expiresAt.toInstant());
        } catch (JwtException | IllegalArgumentException e) {
            logger.debug("JWT rejected: {}", e.getClass().getSimpleName());
            throw invalidToken();
        }
    }

    private static UnauthorizedException invalidToken() {
        return new UnauthorizedException("Authentication required");
    }
}
