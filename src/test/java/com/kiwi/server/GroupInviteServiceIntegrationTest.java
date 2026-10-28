package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.ConversationDaoImpl;
import com.kiwi.server.dao.GroupInviteCodeDao;
import com.kiwi.server.dao.GroupInviteCodeDaoImpl;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.invite.GroupInviteService;
import com.kiwi.server.invite.GroupInviteServiceImpl;
import com.kiwi.server.invite.InviteCodeGenerator;
import com.kiwi.server.invite.IssuedInvite;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.User;
import com.kiwi.server.service.ConversationEventPublisher;
import com.kiwi.server.service.ConversationService;
import com.kiwi.server.service.ConversationServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GroupInviteServiceIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private ConversationDao conversationDao;
    private GroupInviteCodeDao inviteCodeDao;
    private ConversationService conversationService;
    private GroupInviteService inviteService;
    private UserDao userDao;
    private RecordingPublisher publisher;
    private long aliceId;
    private long bobId;
    private long charlieId;
    private long daveId;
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
        inviteCodeDao = new GroupInviteCodeDaoImpl(database);
        userDao = new UserDaoImpl(database);
        publisher = new RecordingPublisher();
        conversationService = new ConversationServiceImpl(database, conversationDao,
                userDao, inviteCodeDao, publisher);
        inviteService = new GroupInviteServiceImpl(database, conversationDao,
                inviteCodeDao, publisher, 1440);

        aliceId = userDao.insert(new User(uniqueUsername("alice"), "hash")).getId();
        bobId = userDao.insert(new User(uniqueUsername("bob"), "hash")).getId();
        charlieId = userDao.insert(new User(uniqueUsername("charlie"), "hash")).getId();
        daveId = userDao.insert(new User(uniqueUsername("dave"), "hash")).getId();
    }

    @AfterEach
    void tearDown() {
        if (database == null) {
            return;
        }
        for (long conversationId : conversationIds) {
            conversationDao.deleteById(conversationId);
        }
        for (long userId : List.of(aliceId, bobId, charlieId, daveId)) {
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
    void multiUseCodeStoresOnlyHashAndJoinsMembers() {
        long conversationId = createGroup();
        IssuedInvite issued = inviteService.mint(aliceId, conversationId);

        assertEquals(InviteCodeGenerator.CODE_CHARS, issued.code().length());
        assertTrue(InviteCodeGenerator.hasValidShape(issued.code()));
        assertTrue(issued.expiresAt().isAfter(Instant.now()));

        String storedHash = inviteHash(conversationId);
        assertEquals(InviteCodeGenerator.hash(issued.code()), storedHash);
        assertFalse(storedHash.equals(issued.code()));
        assertEquals(64, storedHash.length());

        ConversationDetails bob = inviteService.join(bobId, issued.code());
        ConversationDetails charlie = inviteService.join(charlieId, issued.code());

        assertEquals(conversationId, bob.getConversation().getConversationId());
        assertEquals(conversationId, charlie.getConversation().getConversationId());
        assertEquals(ConversationMember.ROLE_MEMBER, bob.getMyRole());
        assertEquals(List.of(aliceId, bobId, charlieId).stream().sorted().toList(),
                charlie.getMemberIds());
        assertEquals(3L, memberCount(conversationId));
        assertTrue(publisher.reasons().contains("MEMBER_JOINED"));
    }

    @Test
    void onlyOwnerCanMintOrRevoke() {
        long conversationId = createGroup();
        IssuedInvite issued = inviteService.mint(aliceId, conversationId);
        inviteService.join(bobId, issued.code());

        assertThrows(ForbiddenException.class,
                () -> inviteService.mint(bobId, conversationId));
        assertThrows(ForbiddenException.class,
                () -> inviteService.revoke(bobId, conversationId));
        assertThrows(ForbiddenException.class,
                () -> inviteService.mint(charlieId, conversationId));
    }

    @Test
    void expiredOrRevokedCodeRejectsNewMemberButRetryStaysIdempotent() {
        long conversationId = createGroup();
        IssuedInvite issued = inviteService.mint(aliceId, conversationId);
        inviteService.join(bobId, issued.code());

        expireInvite(conversationId);
        assertThrows(NotFoundException.class,
                () -> inviteService.join(charlieId, issued.code()));
        assertEquals(conversationId,
                inviteService.join(bobId, issued.code()).getConversation()
                        .getConversationId());

        IssuedInvite second = inviteService.mint(aliceId, conversationId);
        inviteService.revoke(aliceId, conversationId);
        assertThrows(NotFoundException.class,
                () -> inviteService.join(daveId, second.code()));
        assertEquals(conversationId,
                inviteService.join(bobId, second.code()).getConversation()
                        .getConversationId());
    }

    @Test
    void mintReplacesPreviousCode() {
        long conversationId = createGroup();
        IssuedInvite first = inviteService.mint(aliceId, conversationId);
        IssuedInvite second = inviteService.mint(aliceId, conversationId);

        assertThrows(NotFoundException.class,
                () -> inviteService.join(charlieId, first.code()));
        assertEquals(conversationId,
                inviteService.join(daveId, second.code()).getConversation()
                        .getConversationId());
        assertEquals(1L, activeInviteCount(conversationId));
    }

    @Test
    void concurrentJoinOfSameUserCreatesOneMembership() throws Exception {
        long conversationId = createGroup();
        IssuedInvite issued = inviteService.mint(aliceId, conversationId);
        ExecutorService executor = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Long>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return inviteService.join(bobId, issued.code())
                            .getConversation().getConversationId();
                }));
            }
            start.countDown();
            for (Future<Long> future : futures) {
                assertEquals(conversationId, future.get(10, TimeUnit.SECONDS));
            }
            assertEquals(2L, memberCount(conversationId));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void leaveKickAndDeleteFollowOwnerRules() {
        long conversationId = createGroup();
        IssuedInvite issued = inviteService.mint(aliceId, conversationId);
        inviteService.join(bobId, issued.code());
        inviteService.join(charlieId, issued.code());

        assertThrows(ForbiddenException.class,
                () -> conversationService.leave(aliceId, conversationId));
        conversationService.leave(bobId, conversationId);
        assertThrows(ForbiddenException.class,
                () -> conversationService.get(bobId, conversationId));
        assertEquals(2L, memberCount(conversationId));

        assertThrows(ValidationException.class,
                () -> conversationService.kick(aliceId, conversationId, aliceId));
        var kick = conversationService.kick(aliceId, conversationId, charlieId);
        assertTrue(kick.inviteRevoked());
        assertEquals(List.of(aliceId), kick.memberIds());
        assertEquals(1L, memberCount(conversationId));
        assertThrows(NotFoundException.class,
                () -> inviteService.join(charlieId, issued.code()));

        assertThrows(ForbiddenException.class,
                () -> conversationService.deleteGroup(charlieId, conversationId));
        conversationService.deleteGroup(aliceId, conversationId);
        conversationIds.remove(conversationId);
        assertTrue(conversationDao.findById(conversationId).isEmpty());
        assertEquals(0L, inviteCount(conversationId));
        assertEquals(0L, memberCount(conversationId));
        assertTrue(publisher.deleted().contains(conversationId));
    }

    @Test
    void directConversationRejectsLifecycleOperations() {
        ConversationDetails direct = conversationService.createDirect(aliceId, bobId);
        long conversationId = direct.getConversation().getConversationId();
        conversationIds.add(conversationId);

        assertThrows(ValidationException.class,
                () -> conversationService.leave(aliceId, conversationId));
        assertThrows(ValidationException.class,
                () -> conversationService.kick(aliceId, conversationId, bobId));
        assertThrows(ValidationException.class,
                () -> conversationService.deleteGroup(aliceId, conversationId));
        assertThrows(ValidationException.class,
                () -> inviteService.mint(aliceId, conversationId));
    }

    private long createGroup() {
        ConversationDetails group = conversationService.createGroup(aliceId, "group-meta");
        long conversationId = group.getConversation().getConversationId();
        conversationIds.add(conversationId);
        return conversationId;
    }

    private String inviteHash(long conversationId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT code_hash FROM group_invite_codes WHERE conversation_id = ? "
                            + "ORDER BY invite_id DESC LIMIT 1")) {
                statement.setLong(1, conversationId);
                try (var resultSet = statement.executeQuery()) {
                    assertTrue(resultSet.next());
                    return resultSet.getString(1);
                }
            }
        });
    }

    private void expireInvite(long conversationId) {
        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE group_invite_codes "
                            + "SET created_at = now() - interval '2 minutes', "
                            + "expires_at = now() - interval '1 minute' "
                            + "WHERE conversation_id = ? AND revoked_at IS NULL")) {
                statement.setLong(1, conversationId);
                statement.executeUpdate();
            }
            return null;
        });
    }

    private long memberCount(long conversationId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM conversation_members WHERE conversation_id = ?")) {
                statement.setLong(1, conversationId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private long inviteCount(long conversationId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM group_invite_codes WHERE conversation_id = ?")) {
                statement.setLong(1, conversationId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private long activeInviteCount(long conversationId) {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM group_invite_codes "
                            + "WHERE conversation_id = ? AND revoked_at IS NULL")) {
                statement.setLong(1, conversationId);
                try (var resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getLong(1);
                }
            }
        });
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }

    private static final class RecordingPublisher implements ConversationEventPublisher {
        private final List<String> reasons = new CopyOnWriteArrayList<>();
        private final List<Long> deleted = new CopyOnWriteArrayList<>();

        @Override
        public void conversationChanged(long conversationId, Collection<Long> memberIds,
                                        String reason) {
            reasons.add(reason);
        }

        @Override
        public void conversationRemoved(long conversationId, long userId, String reason) {
            reasons.add(reason);
        }

        @Override
        public void conversationDeleted(long conversationId, Collection<Long> memberIds) {
            deleted.add(conversationId);
        }

        List<String> reasons() {
            return reasons;
        }

        List<Long> deleted() {
            return deleted;
        }
    }
}
