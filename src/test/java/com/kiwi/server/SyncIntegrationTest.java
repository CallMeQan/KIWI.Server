package com.kiwi.server;

import com.kiwi.server.model.MessageType;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.ConversationDaoImpl;
import com.kiwi.server.dao.GroupInviteCodeDao;
import com.kiwi.server.dao.GroupInviteCodeDaoImpl;
import com.kiwi.server.dao.MessageDao;
import com.kiwi.server.dao.MessageDaoImpl;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.User;
import com.kiwi.server.service.ConversationService;
import com.kiwi.server.service.ConversationServiceImpl;
import com.kiwi.server.service.MessageService;
import com.kiwi.server.service.MessageServiceImpl;
import com.kiwi.server.service.SendMessageCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SyncIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private ConversationDao conversationDao;
    private ConversationService conversationService;
    private MessageService messageService;
    private UserDao userDao;
    private long aliceId;
    private long bobId;
    private long charlieId;
    private final List<Long> conversationIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String url = System.getenv("KIWI_TEST_DB_URL");
        String user = System.getenv("KIWI_TEST_DB_USER");
        String password = System.getenv("KIWI_TEST_DB_PASSWORD");
        assumeTrue(url != null && !url.isBlank()
                        && user != null && !user.isBlank()
                        && password != null && !password.isBlank(),
                "KIWI_TEST_DB_URL, KIWI_TEST_DB_USER, and "
                        + "KIWI_TEST_DB_PASSWORD are not set");

        AppConfig config = AppConfig.of(0, url, user, password, JWT_SECRET,
                Path.of("."), 1440);
        database = new Database(config);
        conversationDao = new ConversationDaoImpl(database);
        MessageDao messageDao = new MessageDaoImpl(database);
        userDao = new UserDaoImpl(database);
        conversationService = new ConversationServiceImpl(database, conversationDao,
                userDao, new GroupInviteCodeDaoImpl(database),
                new com.kiwi.server.service.NoopConversationEventPublisher());
        messageService = new MessageServiceImpl(database, conversationDao, messageDao);

        aliceId = userDao.insert(new User(uniqueUsername("alice"), "hash")).getId();
        bobId = userDao.insert(new User(uniqueUsername("bob"), "hash")).getId();
        charlieId = userDao.insert(new User(uniqueUsername("charlie"), "hash")).getId();
    }

    @AfterEach
    void tearDown() {
        if (database == null) {
            return;
        }
        for (long conversationId : conversationIds) {
            conversationDao.deleteById(conversationId);
        }
        for (long userId : List.of(aliceId, bobId, charlieId)) {
            database.withConnection(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM users WHERE id = ?")) {
                    statement.setLong(1, userId);
                    statement.executeUpdate();
                }
                return null;
            });
        }
    }

    @Test
    void syncStreamsAllConversationsInOrder() {
        long direct = createDirect(aliceId, bobId);
        long group = createGroup(aliceId);
        conversationService.addMember(aliceId, group, bobId);

        messageService.send(aliceId, text(direct, "direct-1", "d-1"));
        messageService.send(aliceId, groupText(group, "group-1", "g-1", 1L));
        messageService.send(aliceId, senderKey(group, "package", "p-1", 1L, bobId));

        MessagePage page = messageService.sync(bobId, 0L, 100);
        assertEquals(3, page.getMessages().size());
        assertFalse(page.hasMore());
        List<Long> ids = page.getMessages().stream().map(Message::getMessageId).toList();
        assertEquals(ids.stream().sorted().toList(), ids);
        assertTrue(page.getMessages().stream()
                .allMatch(message -> message.getSenderId() == aliceId));
        assertEquals(page.getMessages().get(page.getMessages().size() - 1).getMessageId(),
                page.getNextCursor());
    }

    @Test
    void syncReturnsOnlySenderKeysAddressedToCaller() {
        long group = createGroup(aliceId);
        conversationService.addMember(aliceId, group, bobId);
        conversationService.addMember(aliceId, group, charlieId);

        messageService.send(aliceId, senderKey(group, "for-bob", "b-1", 1L, bobId));
        messageService.send(aliceId, senderKey(group, "for-charlie", "c-1", 1L,
                charlieId));

        MessagePage bobPage = messageService.sync(bobId, 0L, 100);
        assertEquals(1, bobPage.getMessages().size());
        assertEquals("for-bob", bobPage.getMessages().get(0).getCiphertext());
        assertEquals(bobId, bobPage.getMessages().get(0).getRecipientId());

        MessagePage charliePage = messageService.sync(charlieId, 0L, 100);
        assertEquals(1, charliePage.getMessages().size());
        assertEquals("for-charlie", charliePage.getMessages().get(0).getCiphertext());
    }

    @Test
    void syncRespectsHistoryFloor() {
        long group = createGroup(aliceId);
        messageService.send(aliceId, groupText(group, "before-1", "b-1", 0L));
        messageService.send(aliceId, groupText(group, "before-2", "b-2", 0L));
        conversationService.addMember(aliceId, group, bobId);
        messageService.send(aliceId, groupText(group, "after", "a-1", 1L));

        MessagePage page = messageService.sync(bobId, 0L, 100);
        assertEquals(1, page.getMessages().size());
        assertEquals("after", page.getMessages().get(0).getCiphertext());
    }

    @Test
    void syncHasMoreAndNextCursor() {
        long direct = createDirect(aliceId, bobId);
        for (int i = 0; i < 3; i++) {
            messageService.send(aliceId, text(direct, "m-" + i, "c-" + i));
        }

        MessagePage first = messageService.sync(bobId, 0L, 2);
        assertEquals(2, first.getMessages().size());
        assertTrue(first.hasMore());
        assertEquals(first.getMessages().get(1).getMessageId(), first.getNextCursor());

        MessagePage second = messageService.sync(bobId, first.getNextCursor(), 2);
        assertEquals(1, second.getMessages().size());
        assertFalse(second.hasMore());
    }

    @Test
    void syncNeverMovesServerState() {
        long direct = createDirect(aliceId, bobId);
        messageService.send(aliceId, text(direct, "same", "c-1"));

        MessagePage first = messageService.sync(bobId, 0L, 100);
        MessagePage second = messageService.sync(bobId, 0L, 100);
        assertEquals(first.getMessages().size(), second.getMessages().size());
        assertEquals(first.getNextCursor(), second.getNextCursor());
    }

    @Test
    void historyReadFiltersForeignSenderKeys() {
        long group = createGroup(aliceId);
        conversationService.addMember(aliceId, group, bobId);
        conversationService.addMember(aliceId, group, charlieId);
        messageService.send(aliceId, senderKey(group, "for-bob", "b-1", 1L, bobId));
        messageService.send(aliceId, senderKey(group, "for-charlie", "c-1", 1L,
                charlieId));

        MessagePage page = messageService.fetch(bobId, group, 0L, 100);
        assertEquals(1, page.getMessages().size());
        assertEquals("for-bob", page.getMessages().get(0).getCiphertext());
    }

    @Test
    void limitAbove1000IsRejected() {
        long direct = createDirect(aliceId, bobId);
        assertThrows(ValidationException.class,
                () -> messageService.sync(bobId, 0L, 1001));
        assertThrows(ValidationException.class,
                () -> messageService.fetch(bobId, direct, 0L, 1001));
    }

    private long createDirect(long callerId, long peerId) {
        long conversationId = conversationService.createDirect(callerId, peerId)
                .getConversation().getConversationId();
        conversationIds.add(conversationId);
        return conversationId;
    }

    private long createGroup(long ownerId) {
        ConversationDetails details = conversationService.createGroup(ownerId, "meta");
        conversationIds.add(details.getConversation().getConversationId());
        return details.getConversation().getConversationId();
    }

    private static SendMessageCommand text(long conversationId, String ciphertext,
                                           String clientMsgId) {
        return new SendMessageCommand(conversationId, ciphertext, "iv", MessageType.TEXT,
                clientMsgId, null, null);
    }

    private static SendMessageCommand groupText(long conversationId, String ciphertext,
                                                String clientMsgId, long epoch) {
        return new SendMessageCommand(conversationId, ciphertext, "iv", MessageType.TEXT,
                clientMsgId, epoch, null);
    }

    private static SendMessageCommand senderKey(long conversationId, String ciphertext,
                                                String clientMsgId, long epoch,
                                                long recipientId) {
        return new SendMessageCommand(conversationId, ciphertext, "iv", MessageType.SENDER_KEY,
                clientMsgId, epoch, recipientId);
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }
}
