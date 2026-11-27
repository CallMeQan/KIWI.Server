package com.kiwi.server.service.delivery;

import java.time.Instant;

public interface DeliveryTokenService {
    IssuedDeliveryToken issue();

    boolean consume(String rawToken);

    int deleteExpired(Instant cutoff);
}
