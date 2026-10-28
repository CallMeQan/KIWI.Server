package com.kiwi.server;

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
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.invite.GroupInviteService;
import com.kiwi.server.invite.GroupInviteServiceImpl;
import com.kiwi.server.invite.IssuedInvite;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.Message;
import com.kiwi.server.model.MessagePage;
import com.kiwi.server.model.SendResult;
import com.kiwi.server.model.User;
import com.kiwi.server.service.ConversationService;
import com.kiwi.server.service.ConversationServiceImpl;
import com.kiwi.server.service.MessageEventPublisher;
import com.kiwi.server.service.MessageService;
import com.kiwi.server.service.MessageServiceImpl;
import com.kiwi.server.service.NoopConversationEventPublisher;
import com.kiwi.server.service.SendMessageCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MessageServiceIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private ConversationDao conversationDao;
    private MessageDao messageDao;
    private ConversationService conversationService;
    private GroupInviteService inviteService;
    private MessageService messageService;
    private UserDao userDao;
    private RecordingMessagePublisher publisher;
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
        GroupInviteCodeDao inviteCodeDao = new GroupInviteCodeDaoImpl(database);
        messageDao = new MessageDaoImpl(database);
        userDao = new UserDaoImpl(database);
        conversationService = new ConversationServiceImpl(database, conversationDao,
                userDao, inviteCodeDao, new NoopConversationEventPublisher());
        inviteService = new GroupInviteServiceImpl(database, conversationDao,
                inviteCodeDao, new NoopConversationEventPublisher(), 1440);
        publisher = new RecordingMessagePublisher();
        messageService = new MessageServiceImpl(database, conversationDao, messageDao,
                publisher);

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
            if (userId <= 0) {
                continue;
            }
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
    void sendPersistsOpaqueFieldsAndFetchAdvancesCursor() {
        long conversationId = createDirect();
        String ciphertext = "  ciphertext\nwith padding +/=\t ";
        String iv = "  iv+/=  ";

        SendResult first = messageService.send(aliceId, command(conversationId,
                ciphertext, iv, "TEXT", "client-1"));
        SendResult second = messageService.send(aliceId, command(conversationId,
                "cipher-2", "iv-2", "FILE_KEY", "client-2"));
        SendResult third = messageService.send(bobId, command(conversationId,
                "cipher-3", "iv-3", "SENDER_KEY_DIST", "client-3"));

        assertFalse(first.duplicate());
        assertEquals(ciphertext, first.message().getCiphertext());
        assertEquals(iv, first.message().getIv());
        assertEquals("TEXT", first.message().getMessageType());
        assertNotNull(first.message().getCreatedAt());
        assertEquals(third.message().getMessageId(),
                conversationDao.findById(conversationId).orElseThrow().getLastMsgId());

        MessagePage page = fetchAndAdvance(bobId, conversationId, null, 100);
        assertEquals(3, page.messages().size());
        assertEquals(ciphertext, page.messages().get(0).getCiphertext());
        assertEquals(iv, page.messages().get(0).getIv());
        assertEquals(second.message().getMessageId(),
                page.messages().get(1).getMessageId());
        assertFalse(page.hasMore());
        assertEquals(third.message().getMessageId(), page.nextCursor());

        MessagePage again = fetchAndAdvance(bobId, conversationId, null, 100);
        assertTrue(again.messages().isEmpty());
        assertEquals(third.message().getMessageId(), again.nextCursor());

        MessagePage alicePage = fetchAndAdvance(aliceId, conversationId, null, 100);
        assertEquals(3, alicePage.messages().size());

        SendResult duplicate = messageService.send(aliceId, command(conversationId,
                "different ciphertext", "different-iv", "TEXT", "client-1"));
        assertTrue(duplicate.duplicate());
        assertEquals(first.message().getMessageId(), duplicate.message().getMessageId());
        assertEquals(ciphertext, duplicate.message().getCiphertext());
        assertEquals(3L, countMessages(conversationId));
        assertEquals(third.message().getMessageId(),
                conversationDao.findById(conversationId).orElseThrow().getLastMsgId());
        assertEquals(3, publisher.messages().size());
    }

    @Test
    void hundredOfflineMessagesAreDeliveredOnce() {
        long conversationId = createDirect();
        for (int i = 0; i < 100; i++) {
            messageService.send(aliceId, command(conversationId, "cipher-" + i,
                    "iv-" + i, "TEXT", "offline-" + i));
        }

        MessagePage first = fetchAndAdvance(bobId, conversationId, null, 100);
        assertEquals(100, first.messages().size());
        assertEquals(100L, countMessages(conversationId));
        assertFalse(first.hasMore());

        MessagePage second = fetchAndAdvance(bobId, conversationId, null, 100);
        assertTrue(second.messages().isEmpty());
    }

    @Test
    void groupCursorIsPerMember() {
        long conversationId = createGroup();
        IssuedInvite invite = inviteService.mint(aliceId, conversationId);
        inviteService.join(bobId, invite.code());
        inviteService.join(charlieId, invite.code());

        for (int i = 0; i < 5; i++) {
            messageService.send(aliceId, command(conversationId, "group-" + i,
                    "iv-" + i, "TEXT", "group-" + i));
        }

        assertEquals(5, fetchAndAdvance(bobId, conversationId, null, 100)
                .messages().size());
        assertEquals(5, fetchAndAdvance(charlieId, conversationId, null, 100)
                .messages().size());
        assertTrue(fetchAndAdvance(bobId, conversationId, null, 100)
                .messages().isEmpty());
    }

    @Test
    void newMemberCannotFetchMessagesBeforeJoinFloor() {
        long conversationId = createGroup();
        for (int i = 0; i < 3; i++) {
            messageService.send(aliceId, command(conversationId, "before-" + i,
                    "iv-" + i, "TEXT", "before-" + i));
        }
        IssuedInvite invite = inviteService.mint(aliceId, conversationId);
        inviteService.join(bobId, invite.code());

        MessagePage before = fetchAndAdvance(bobId, conversationId, 0L, 100);
        assertTrue(before.messages().isEmpty());

        messageService.send(aliceId, command(conversationId, "after", "iv-after",
                "TEXT", "after"));
        MessagePage after = fetchAndAdvance(bobId, conversationId, null, 100);
        assertEquals(1, after.messages().size());
        assertEquals("after", after.messages().get(0).getCiphertext());

        assertEquals(4, fetchAndAdvance(aliceId, conversationId, null, 100)
                .messages().size());
    }

    @Test
    void validationAndMembershipAreEnforced() {
        long conversationId = createDirect();

        assertThrows(ForbiddenException.class, () -> messageService.send(charlieId,
                command(conversationId, "cipher", "iv", "TEXT", "client")));
        assertThrows(ForbiddenException.class, () -> messageService.fetch(charlieId,
                conversationId, null, 100));
        assertThrows(ValidationException.class, () -> messageService.send(aliceId,
                command(conversationId, " ", "iv", "TEXT", "client")));
        assertThrows(ValidationException.class, () -> messageService.send(aliceId,
                command(conversationId, "cipher", "iv".repeat(65), "TEXT", "client")));
        assertThrows(ValidationException.class, () -> messageService.send(aliceId,
                command(conversationId, "cipher", "iv", "SYSTEM", "client")));
        assertThrows(ValidationException.class, () -> messageService.send(aliceId,
                command(conversationId, "cipher", "iv", "TEXT", "x".repeat(65))));
        assertThrows(ValidationException.class, () -> messageService.fetch(aliceId,
                conversationId, null, 0));
        assertThrows(ValidationException.class, () -> messageService.fetch(aliceId,
                conversationId, -1L, 100));
        assertThrows(NotFoundException.class, () -> messageService.fetch(aliceId,
                conversationId + 1_000_000L, null, 100));
    }

    @Test
    void paginationAndSinceHistoryWork() {
        long conversationId = createDirect();
        long firstId = 0;
        for (int i = 0; i < 5; i++) {
            SendResult result = messageService.send(aliceId, command(conversationId,
                    "page-" + i, "iv-" + i, "TEXT", "page-" + i));
            if (i == 0) {
                firstId = result.message().getMessageId();
            }
        }

        MessagePage firstPage = fetchAndAdvance(bobId, conversationId, null, 2);
        assertEquals(2, firstPage.messages().size());
        assertTrue(firstPage.hasMore());

        MessagePage secondPage = fetchAndAdvance(bobId, conversationId,
                firstPage.nextCursor(), 2);
        assertEquals(2, secondPage.messages().size());

        MessagePage history = messageService.fetch(bobId, conversationId, 0L, 100);
        assertEquals(5, history.messages().size());
        assertTrue(history.messages().get(0).getMessageId() >= firstId);
    }

    private MessagePage fetchAndAdvance(long userId, long conversationId, Long since,
                                        int limit) {
        MessagePage page = messageService.fetch(userId, conversationId, since, limit);
        messageService.advanceCursor(userId, conversationId, page.nextCursor());
        return page;
    }

    private long createDirect() {
        ConversationDetails details = conversationService.createDirect(aliceId, bobId);
        long conversationId = details.getConversation().getConversationId();
        conversationIds.add(conversationId);
        return conversationId;
    }

    private long createGroup() {
        ConversationDetails details = conversationService.createGroup(aliceId, "meta");
        long conversationId = details.getConversation().getConversationId();
        conversationIds.add(conversationId);
        return conversationId;
    }

    private long countMessages(long conversationId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM messages WHERE conversation_id = ?")) {
                statement.setLong(1, conversationId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private static SendMessageCommand command(long conversationId, String ciphertext,
                                              String iv, String type, String clientId) {
        return new SendMessageCommand(conversationId, ciphertext, iv, type, clientId);
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }

    private static final class RecordingMessagePublisher implements MessageEventPublisher {
        private final List<Long> messages = new CopyOnWriteArrayList<>();

        @Override
        public void messageCreated(long conversationId, Collection<Long> memberIds,
                                   long senderUserId, java.util.UUID senderSessionId,
                                   Message message) {
            messages.add(message.getMessageId());
        }

        List<Long> messages() {
            return messages;
        }
    }
}
