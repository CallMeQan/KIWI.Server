package com.kiwi.server.ws;

import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WsSessionRegistryTest {
    @Test
    void closesSocketAtSessionExpiry() throws Exception {
        AtomicBoolean open = new AtomicBoolean(true);
        AtomicInteger closeCode = new AtomicInteger(-1);
        CountDownLatch closed = new CountDownLatch(1);
        Session session = fakeSession(open, closeCode, closed);
        WsSessionRegistry registry = new WsSessionRegistry();
        try {
            WsSession wsSession = new WsSession(session, 1L, UUID.randomUUID(),
                    "token", Instant.now().plusMillis(150));
            registry.register(wsSession);

            assertTrue(closed.await(3, TimeUnit.SECONDS));
            assertEquals(1008, closeCode.get());
        } finally {
            registry.closeAll();
        }
    }

    private static Session fakeSession(AtomicBoolean open, AtomicInteger closeCode,
                                       CountDownLatch closed) {
        return (Session) Proxy.newProxyInstance(
                WsSessionRegistryTest.class.getClassLoader(),
                new Class<?>[]{Session.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isOpen" -> open.get();
                    case "close" -> {
                        open.set(false);
                        if (args != null && args.length > 0 && args[0] instanceof Integer code) {
                            closeCode.set(code);
                        }
                        closed.countDown();
                        yield null;
                    }
                    case "sendText", "demand" -> null;
                    case "toString" -> "fake-session";
                    default -> null;
                });
    }
}
