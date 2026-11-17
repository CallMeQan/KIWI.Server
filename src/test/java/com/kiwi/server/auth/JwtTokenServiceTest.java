package com.kiwi.server.auth;

import com.kiwi.server.auth.services.JwtTokenService;
import com.kiwi.server.auth.records.ParsedToken;
import com.kiwi.server.exception.UnauthorizedException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtTokenServiceTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final String ISSUER = "kiwi-server";

    private final JwtTokenService tokenService = new JwtTokenService(SECRET, ISSUER);

    @Test
    void issuesAndParsesTokenClaims() {
        long userId = 42L;
        String username = "alice";
        UUID sessionId = UUID.randomUUID();
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(1, ChronoUnit.HOURS);

        String token = tokenService.issue(userId, username, sessionId, issuedAt, expiresAt);
        ParsedToken parsed = tokenService.parse(token);

        assertEquals(userId, parsed.getUserId());
        assertEquals(username, parsed.getUsername());
        assertEquals(sessionId, parsed.getSessionId());
        assertEquals(issuedAt, parsed.getIssuedAt());
        assertEquals(expiresAt, parsed.getExpiresAt());
    }

    @Test
    void rejectsExpiredToken() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String token = tokenService.issue(1L, "alice", UUID.randomUUID(),
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));

        assertThrows(UnauthorizedException.class, () -> tokenService.parse(token));
    }

    @Test
    void rejectsTamperedToken() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String token = tokenService.issue(1L, "alice", UUID.randomUUID(),
                now, now.plus(1, ChronoUnit.HOURS));
        int signatureStart = token.lastIndexOf('.') + 1;
        char original = token.charAt(signatureStart);
        String tampered = token.substring(0, signatureStart)
                + (original == 'A' ? 'B' : 'A')
                + token.substring(signatureStart + 1);

        assertThrows(UnauthorizedException.class, () -> tokenService.parse(tampered));
    }

    @Test
    void rejectsTokenSignedWithAnotherSecret() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JwtTokenService other = new JwtTokenService(
                "abcdef0123456789abcdef0123456789", ISSUER);
        String token = other.issue(1L, "alice", UUID.randomUUID(),
                now, now.plus(1, ChronoUnit.HOURS));

        assertThrows(UnauthorizedException.class, () -> tokenService.parse(token));
    }

    @Test
    void rejectsTokenFromAnotherIssuer() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JwtTokenService other = new JwtTokenService(SECRET, "other-server");
        String token = other.issue(1L, "alice", UUID.randomUUID(),
                now, now.plus(1, ChronoUnit.HOURS));

        assertThrows(UnauthorizedException.class, () -> tokenService.parse(token));
    }

    @Test
    void rejectsMalformedToken() {
        assertThrows(UnauthorizedException.class, () -> tokenService.parse("not-a-jwt"));
        assertThrows(UnauthorizedException.class, () -> tokenService.parse(null));
    }

    @Test
    void rejectsShortSecret() {
        assertThrows(IllegalArgumentException.class,
                () -> new JwtTokenService("short", ISSUER));
    }
}
