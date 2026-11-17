package com.kiwi.server.service.delivery;

import com.kiwi.server.dao.DeliveryTokenDao;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mints and consumes opaque delivery tokens. Raw tokens are never logged or
 * stored; only their lowercase SHA-256 hex digest reaches the database.
 */
public final class DeliveryTokenServiceImpl implements DeliveryTokenService {
    private static final Logger logger = LoggerFactory.getLogger(DeliveryTokenServiceImpl.class);
    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DeliveryTokenDao deliveryTokenDao;
    private final Duration ttl;
    private final Clock clock;

    public DeliveryTokenServiceImpl(DeliveryTokenDao deliveryTokenDao, Duration ttl) {
        this(deliveryTokenDao, ttl, Clock.systemUTC());
    }

    public DeliveryTokenServiceImpl(DeliveryTokenDao deliveryTokenDao, Duration ttl,
                                    Clock clock) {
        this.deliveryTokenDao = deliveryTokenDao;
        this.ttl = ttl;
        this.clock = clock;
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Token TTL must be positive");
        }
    }

    @Override
    public IssuedDeliveryToken issue() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(bytes);

        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plus(ttl);
        deliveryTokenDao.insert(TokenHasher.hash(rawToken), issuedAt, expiresAt);
        logger.info("Issued delivery token expiresAt={}", expiresAt);
        return new IssuedDeliveryToken(rawToken, expiresAt);
    }

    @Override
    public boolean consume(String rawToken) {
        if (!TokenHasher.isWellFormed(rawToken)) {
            return false;
        }
        boolean consumed = deliveryTokenDao.consume(TokenHasher.hash(rawToken));
        return consumed;
    }

    @Override
    public int deleteExpired(Instant cutoff) {
        int deleted = deliveryTokenDao.deleteExpired(cutoff);
        logger.info("Deleted expired delivery tokens count={}", deleted);
        return deleted;
    }
}
