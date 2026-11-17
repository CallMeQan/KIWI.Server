package com.kiwi.server.ws;

import com.kiwi.server.model.MessageType;
import com.kiwi.server.model.Message;
import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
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

    @Test
    void pushExcludesOnlyTheSubmittingSocket() {
        AtomicInteger senderFrames = new AtomicInteger();
        AtomicInteger siblingFrames = new AtomicInteger();
        WsSessionRegistry registry = new WsSessionRegistry();
        try {
            UUID loginSession = UUID.randomUUID();
            WsSession sender = new WsSession(countingSession(senderFrames), 1L,
                    loginSession, "token", null);
            WsSession sibling = new WsSession(countingSession(siblingFrames), 1L,
                    loginSession, "token", null);
            registry.register(sender);
            registry.register(sibling);

            Message message = new Message();
            message.setMessageId(7L);
            message.setConversationId(3L);
            message.setCiphertext("opaque");
            message.setIv("iv");
            message.setMessageType(MessageType.TEXT);
            message.setClientMsgId("client-1");
            message.setCreatedAt(Instant.now());

            registry.messageCreated(3L, List.of(1L), 1L, sender.connectionId(), message);

            assertEquals(0, senderFrames.get(),
                    "the submitting socket must not receive its own push");
            assertEquals(1, siblingFrames.get(),
                    "a second socket on the same login session must receive the push");
        } finally {
            registry.closeAll();
        }
    }

    private static Session countingSession(AtomicInteger frames) {
        return (Session) Proxy.newProxyInstance(
                WsSessionRegistryTest.class.getClassLoader(),
                new Class<?>[]{Session.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isOpen" -> true;
                    case "sendText" -> {
                        frames.incrementAndGet();
                        yield null;
                    }
                    case "close", "demand" -> null;
                    case "toString" -> "counting-session";
                    default -> null;
                });
    }

    private static Session fakeSession(AtomicBoolean open, AtomicInteger closeCode,
                                       CountDownLatch closed) {        return (Session) Proxy.newProxyInstance(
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
