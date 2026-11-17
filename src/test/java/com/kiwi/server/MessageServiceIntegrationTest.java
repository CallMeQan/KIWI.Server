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
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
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
        messageDao = new MessageDaoImpl(database);
        userDao = new UserDaoImpl(database);
        GroupInviteCodeDao inviteCodeDao = new GroupInviteCodeDaoImpl(database);
        conversationService = new ConversationServiceImpl(database, conversationDao,
                userDao, inviteCodeDao, new NoopConversationEventPublisher());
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
                "cipher-3", "iv-3", "TEXT", "client-3"));

        assertFalse(first.isDuplicate());
        assertEquals(ciphertext, first.getMessage().getCiphertext());
        assertEquals(iv, first.getMessage().getIv());
        assertEquals(MessageType.TEXT, first.getMessage().getMessageType());
        assertNotNull(first.getMessage().getCreatedAt());
        assertEquals(third.getMessage().getMessageId(),
                conversationDao.findById(conversationId).orElseThrow().getLastMsgId());

        MessagePage page = fetchAndAdvance(bobId, conversationId, null, 100);
        assertEquals(3, page.getMessages().size());
        assertEquals(ciphertext, page.getMessages().get(0).getCiphertext());
        assertEquals(iv, page.getMessages().get(0).getIv());
        assertEquals(second.getMessage().getMessageId(),
                page.getMessages().get(1).getMessageId());
        assertFalse(page.hasMore());
        assertEquals(third.getMessage().getMessageId(), page.getNextCursor());

        MessagePage again = fetchAndAdvance(bobId, conversationId, page.getNextCursor(), 100);
        assertTrue(again.getMessages().isEmpty());
        assertEquals(page.getNextCursor(), again.getNextCursor());

        MessagePage alicePage = fetchAndAdvance(aliceId, conversationId, null, 100);
        assertEquals(3, alicePage.getMessages().size());

        SendResult duplicate = messageService.send(aliceId, command(conversationId,
                "different ciphertext", "different-iv", "TEXT", "client-1"));
        assertTrue(duplicate.isDuplicate());
        assertEquals(first.getMessage().getMessageId(), duplicate.getMessage().getMessageId());
        assertEquals(ciphertext, duplicate.getMessage().getCiphertext());
        assertEquals(3L, countMessages(conversationId));
        assertEquals(third.getMessage().getMessageId(),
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
        assertEquals(100, first.getMessages().size());
        assertEquals(100L, countMessages(conversationId));
        assertFalse(first.hasMore());

        MessagePage second = fetchAndAdvance(bobId, conversationId, first.getNextCursor(), 100);
        assertTrue(second.getMessages().isEmpty());
    }

    @Test
    void groupCursorIsPerMember() {
        long conversationId = createGroup();
        conversationService.addMember(aliceId, conversationId, bobId);
        conversationService.addMember(aliceId, conversationId, charlieId);

        for (int i = 0; i < 5; i++) {
            messageService.send(aliceId, command(conversationId, "group-" + i,
                    "iv-" + i, "TEXT", "group-" + i, 0L, null));
        }

        MessagePage bobPage = fetchAndAdvance(bobId, conversationId, null, 100);
        assertEquals(5, bobPage.getMessages().size());
        assertEquals(5, fetchAndAdvance(charlieId, conversationId, null, 100)
                .getMessages().size());
        assertTrue(fetchAndAdvance(bobId, conversationId, bobPage.getNextCursor(), 100)
                .getMessages().isEmpty());
    }

    @Test
    void newMemberCannotFetchMessagesBeforeJoinFloor() {
        long conversationId = createGroup();
        for (int i = 0; i < 3; i++) {
            messageService.send(aliceId, command(conversationId, "before-" + i,
                    "iv-" + i, "TEXT", "before-" + i, 0L, null));
        }
        conversationService.addMember(aliceId, conversationId, bobId);

        MessagePage before = fetchAndAdvance(bobId, conversationId, 0L, 100);
        assertTrue(before.getMessages().isEmpty());

        messageService.send(aliceId, command(conversationId, "after", "iv-after",
                "TEXT", "after", 0L, null));
        MessagePage after = fetchAndAdvance(bobId, conversationId, null, 100);
        assertEquals(1, after.getMessages().size());
        assertEquals("after", after.getMessages().get(0).getCiphertext());

        assertEquals(4, fetchAndAdvance(aliceId, conversationId, null, 100)
                .getMessages().size());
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
                firstId = result.getMessage().getMessageId();
            }
        }

        MessagePage firstPage = fetchAndAdvance(bobId, conversationId, null, 2);
        assertEquals(2, firstPage.getMessages().size());
        assertTrue(firstPage.hasMore());

        MessagePage secondPage = fetchAndAdvance(bobId, conversationId,
                firstPage.getNextCursor(), 2);
        assertEquals(2, secondPage.getMessages().size());

        MessagePage history = messageService.fetch(bobId, conversationId, 0L, 100);
        assertEquals(5, history.getMessages().size());
        assertTrue(history.getMessages().get(0).getMessageId() >= firstId);
    }

    @Test
    void senderIsDerivedFromArgumentNotRequest() {
        long conversationId = createDirect();
        SendResult result = messageService.send(aliceId, command(conversationId,
                "cipher", "iv", "TEXT", "sender-check"));
        assertEquals(aliceId, result.getMessage().getSenderId());
        assertEquals(aliceId, messageService.fetch(bobId, conversationId, 0L, 100)
                .getMessages().get(0).getSenderId());
    }

    @Test
    void groupMessageAcceptsCurrentAndStaleEpoch() {
        long conversationId = createGroup();
        assertEquals(0L, conversationDao.findById(conversationId).orElseThrow().getEpoch());
        assertFalse(messageService.send(aliceId,
                command(conversationId, "epoch-0", "iv", "TEXT", "epoch-0", 0L, null))
                .isDuplicate());

        conversationDao.bumpEpoch(conversationId);
        assertFalse(messageService.send(aliceId,
                command(conversationId, "epoch-1", "iv", "TEXT", "epoch-1", 1L, null))
                .isDuplicate());
        assertFalse(messageService.send(aliceId,
                command(conversationId, "epoch-stale", "iv", "TEXT", "epoch-stale", 0L, null))
                .isDuplicate());
    }

    @Test
    void groupMessageRejectsFutureEpoch() {
        long conversationId = createGroup();
        long before = countMessages(conversationId);

        assertThrows(ConflictException.class, () -> messageService.send(aliceId,
                command(conversationId, "future", "iv", "TEXT", "future", 1L, null)));
        assertEquals(before, countMessages(conversationId));
    }

    @Test
    void directMessageIgnoresEpoch() {
        long conversationId = createDirect();
        SendResult result = messageService.send(aliceId,
                command(conversationId, "direct", "iv", "TEXT", "direct", 5L, null));
        assertEquals(null, result.getMessage().getEpoch());
    }

    @Test
    void senderKeyRequiresRecipientMember() {
        long conversationId = createGroup();
        joinBob(conversationId);

        assertThrows(ForbiddenException.class, () -> messageService.send(aliceId,
                command(conversationId, "package", "iv", "SENDER_KEY", "p-1", 0L,
                        charlieId)));
        assertThrows(ValidationException.class, () -> messageService.send(aliceId,
                command(conversationId, "package", "iv", "SENDER_KEY", "p-2", 0L,
                        aliceId)));
        assertThrows(ValidationException.class, () -> messageService.send(aliceId,
                command(conversationId, "package", "iv", "TEXT", "p-3", 0L, bobId)));

        long directId = createDirect();
        assertThrows(ValidationException.class, () -> messageService.send(aliceId,
                command(directId, "package", "iv", "SENDER_KEY", "p-4", null, bobId)));
    }

    @Test
    void sameClientMsgIdDedupsPerSenderAndRecipient() {
        long conversationId = createGroup();
        joinBob(conversationId);
        joinCharlie(conversationId);

        SendResult toBob = messageService.send(aliceId,
                command(conversationId, "bob-package", "iv", "SENDER_KEY", "same", 0L,
                        bobId));
        SendResult retry = messageService.send(aliceId,
                command(conversationId, "bob-package", "iv", "SENDER_KEY", "same", 0L,
                        bobId));
        assertFalse(toBob.isDuplicate());
        assertTrue(retry.isDuplicate());
        assertEquals(toBob.getMessage().getMessageId(), retry.getMessage().getMessageId());

        SendResult toCharlie = messageService.send(aliceId,
                command(conversationId, "charlie-package", "iv", "SENDER_KEY", "same", 0L,
                        charlieId));
        assertFalse(toCharlie.isDuplicate());
        assertTrue(toCharlie.getMessage().getMessageId() > toBob.getMessage().getMessageId());
        assertEquals(2L, countSenderKeyMessages(conversationId));
    }

    @Test
    void pushRecipientsExcludeMembersWhoJoinedAfterTheMessage() {
        long conversationId = createGroup();
        SendResult message = messageService.send(aliceId,
                command(conversationId, "before", "iv", "TEXT", "before", 0L, null));
        conversationService.addMember(aliceId, conversationId, bobId);

        var recipients = conversationDao.findMemberIdsWithHistoryFloorBelow(
                conversationId, message.getMessage().getMessageId());
        assertFalse(recipients.contains(bobId),
                "a member whose floor equals the message id must not be pushed");
        assertTrue(recipients.contains(aliceId));
    }

    private void joinBob(long conversationId) {
        conversationService.addMember(aliceId, conversationId, bobId);
    }

    private void joinCharlie(long conversationId) {
        conversationService.addMember(aliceId, conversationId, charlieId);
    }

    private long countSenderKeyMessages(long conversationId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM messages "
                            + "WHERE conversation_id = ? AND msg_type = 'SENDER_KEY'")) {
                statement.setLong(1, conversationId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private MessagePage fetchAndAdvance(long userId, long conversationId, Long since,
                                        int limit) {
        return messageService.fetch(userId, conversationId, since, limit);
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
        return command(conversationId, ciphertext, iv, type, clientId, null, null);
    }

    private static SendMessageCommand command(long conversationId, String ciphertext,
                                              String iv, String type, String clientId,
                                              Long epoch, Long recipientId) {
        return new SendMessageCommand(conversationId, ciphertext, iv, MessageType.fromWire(type), clientId,
                epoch, recipientId);
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }

    private static final class RecordingMessagePublisher implements MessageEventPublisher {
        private final List<Long> messages = new CopyOnWriteArrayList<>();

        @Override
        public void messageCreated(long conversationId, Collection<Long> memberIds,
                                   long senderUserId, UUID senderConnectionId,
                                   Message message) {
            messages.add(message.getMessageId());
        }

        List<Long> messages() {
            return messages;
        }
    }
}
