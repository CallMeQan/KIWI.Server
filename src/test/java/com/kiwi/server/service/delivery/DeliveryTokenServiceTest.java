package com.kiwi.server.service.delivery;

import com.kiwi.server.dao.DeliveryTokenDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeliveryTokenServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-28T12:00:00Z");
    private static final Duration TTL = Duration.ofMinutes(10);

    private FakeDeliveryTokenDao dao;
    private DeliveryTokenService service;

    @BeforeEach
    void setUp() {
        dao = new FakeDeliveryTokenDao();
        service = new DeliveryTokenServiceImpl(dao, TTL,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void issueGeneratesOpaqueTokenAndStoresOnlyItsHash() {
        IssuedDeliveryToken issued = service.issue();

        assertEquals(43, issued.getToken().length());
        assertTrue(TokenHasher.isWellFormed(issued.getToken()));
        assertEquals(NOW.plus(TTL), issued.getExpiresAt());
        assertEquals(1, dao.insertedHashes.size());

        String storedHash = dao.insertedHashes.get(0);
        assertNotEquals(issued.getToken(), storedHash);
        assertEquals(TokenHasher.hash(issued.getToken()), storedHash);
        assertTrue(storedHash.matches("^[0-9a-f]{64}$"));
        assertEquals(NOW, dao.issuedAt);
        assertEquals(NOW.plus(TTL), dao.expiresAt);
    }

    @Test
    void twoIssuedTokensDiffer() {
        assertNotEquals(service.issue().getToken(), service.issue().getToken());
    }

    @Test
    void consumeRejectsMalformedTokensBeforeTheDao() {
        assertFalse(service.consume(null));
        assertFalse(service.consume(""));
        assertFalse(service.consume("short"));
        assertEquals(0, dao.consumeCalls);
    }

    @Test
    void consumeHashesValidTokenAndReturnsDaoResult() {
        String rawToken = "A".repeat(43);
        dao.consumeResult = true;

        assertTrue(service.consume(rawToken));
        assertEquals(TokenHasher.hash(rawToken), dao.lastConsumedHash);
        assertEquals(1, dao.consumeCalls);
    }

    @Test
    void deleteExpiredDelegatesCutoff() {
        dao.deleted = 4;

        assertEquals(4, service.deleteExpired(NOW));
        assertEquals(NOW, dao.lastCutoff);
    }

    private static final class FakeDeliveryTokenDao implements DeliveryTokenDao {
        private final List<String> insertedHashes = new ArrayList<>();
        private Instant issuedAt;
        private Instant expiresAt;
        private boolean consumeResult;
        private int consumeCalls;
        private String lastConsumedHash;
        private int deleted;
        private Instant lastCutoff;

        @Override
        public void insert(String tokenHash, Instant issuedAt, Instant expiresAt) {
            insertedHashes.add(tokenHash);
            this.issuedAt = issuedAt;
            this.expiresAt = expiresAt;
        }

        @Override
        public boolean consume(String tokenHash) {
            consumeCalls++;
            lastConsumedHash = tokenHash;
            return consumeResult;
        }

        @Override
        public int deleteExpired(Instant cutoff) {
            lastCutoff = cutoff;
            return deleted;
        }
    }
}
