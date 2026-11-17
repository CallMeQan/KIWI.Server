package com.kiwi.server;

import com.kiwi.server.model.MemberRole;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.ConversationDaoImpl;
import com.kiwi.server.dao.GroupInviteCodeDao;
import com.kiwi.server.dao.GroupInviteCodeDaoImpl;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.exception.DataAccessException;
import com.kiwi.server.service.invite.InviteCodeGenerator;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.GroupConversation;
import com.kiwi.server.model.GroupInviteCode;
import com.kiwi.server.model.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GroupInviteCodeDaoIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private ConversationDao conversationDao;
    private UserDao userDao;
    private GroupInviteCodeDao dao;
    private long aliceId;
    private long bobId;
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
        userDao = new UserDaoImpl(database);
        dao = new GroupInviteCodeDaoImpl(database);

        aliceId = userDao.insert(new User(uniqueUsername("alice"), "hash")).getId();
        bobId = userDao.insert(new User(uniqueUsername("bob"), "hash")).getId();
    }

    @AfterEach
    void tearDown() {
        if (database == null) {
            return;
        }
        for (long conversationId : conversationIds) {
            conversationDao.deleteById(conversationId);
        }
        for (long userId : List.of(aliceId, bobId)) {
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
    void insertFindAndRevoke() {
        long groupId = createGroup(aliceId);
        String hash = InviteCodeGenerator.hash("ABCDEFGH1234");
        GroupInviteCode inserted = dao.insert(groupId, hash, aliceId,
                Instant.now().plus(1, ChronoUnit.HOURS));

        assertEquals(groupId, inserted.getConversationId());
        assertEquals(aliceId, inserted.getCreatedBy());
        assertEquals(hash, dao.findByHash(hash).orElseThrow().getCodeHash());
        assertTrue(dao.findActiveByHash(hash).isPresent());

        assertTrue(dao.revokeActiveByConversation(groupId));
        assertTrue(dao.findActiveByHash(hash).isEmpty());
        assertNotNull(dao.findByHash(hash).orElseThrow().getRevokedAt());
    }

    @Test
    void oneUnrevokedRowPerConversationIsEnforced() {
        long groupId = createGroup(aliceId);
        Instant expiry = Instant.now().plus(1, ChronoUnit.HOURS);
        dao.insert(groupId, InviteCodeGenerator.hash("ABCDEFGH1234"), aliceId, expiry);

        assertThrows(DataAccessException.class, () -> dao.insert(groupId,
                InviteCodeGenerator.hash("ABCDEFGH5678"), aliceId, expiry));

        dao.revokeActiveByConversation(groupId);
        assertNotNull(dao.insert(groupId,
                InviteCodeGenerator.hash("ABCDEFGH5678"), aliceId, expiry));
    }

    @Test
    void revokeAfterConcurrentInsertUsesWallClock() throws Exception {
        long groupId = createGroup(aliceId);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch txStarted = new CountDownLatch(1);
        CountDownLatch rowInserted = new CountDownLatch(1);
        try {
            Future<?> revoker = pool.submit(() -> database.inTransaction(connection -> {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SELECT now()");
                }
                txStarted.countDown();
                try {
                    if (!rowInserted.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent insert did not finish");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted", e);
                }
                dao.revokeActiveByConversation(groupId);
                return null;
            }));
            assertTrue(txStarted.await(5, TimeUnit.SECONDS));

            String hash = InviteCodeGenerator.hash("ABCDEFGH1234");
            dao.insert(groupId, hash, aliceId,
                    Instant.now().plus(1, ChronoUnit.HOURS));
            rowInserted.countDown();

            revoker.get(10, TimeUnit.SECONDS);
            assertTrue(dao.findActiveByHash(hash).isEmpty());
        } finally {
            pool.shutdownNow();
        }
    }

    private long createGroup(long ownerId) {
        GroupConversation conversation = conversationDao.insertGroup("group-meta");
        conversationDao.addMember(conversation.getConversationId(), ownerId,
                MemberRole.OWNER, 0L);
        conversationIds.add(conversation.getConversationId());
        return conversation.getConversationId();
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }
}
