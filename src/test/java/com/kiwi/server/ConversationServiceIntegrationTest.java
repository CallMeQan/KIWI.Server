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
import com.kiwi.server.exception.ForbiddenException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.exception.ConflictException;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.model.Conversation;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.DirectConversation;
import com.kiwi.server.model.GroupConversation;
import com.kiwi.server.model.User;
import com.kiwi.server.service.ConversationService;
import com.kiwi.server.service.ConversationServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ConversationServiceIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private ConversationDao conversationDao;
    private ConversationService conversationService;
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
        userDao = new UserDaoImpl(database);
        GroupInviteCodeDao inviteCodeDao = new GroupInviteCodeDaoImpl(database);
        conversationService = new ConversationServiceImpl(database, conversationDao,
                userDao, inviteCodeDao, new com.kiwi.server.service.NoopConversationEventPublisher());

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
    void directCreateIsIdempotentAndReturnsPolymorphicConversation() {
        ConversationDetails first = conversationService.createDirect(aliceId, bobId);
        long conversationId = first.getConversation().getConversationId();
        conversationIds.add(conversationId);

        ConversationDetails second = conversationService.createDirect(aliceId, bobId);

        assertEquals(conversationId, second.getConversation().getConversationId());
        assertTrue(first.getConversation() instanceof DirectConversation);
        assertEquals(DirectConversation.TYPE, first.getConversation().getType());
        assertEquals(List.of(Math.min(aliceId, bobId), Math.max(aliceId, bobId)),
                first.getMemberIds());
        assertEquals(MemberRole.MEMBER, first.getMyRole());
        assertEquals(1L, countDirectConversations());

        Conversation loaded = conversationDao.findById(conversationId).orElseThrow();
        assertTrue(loaded instanceof DirectConversation);
    }

    @Test
    void concurrentDirectCreateReturnsOneConversation() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Long> fromAlice = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return conversationService.createDirect(aliceId, bobId)
                        .getConversation().getConversationId();
            });
            Future<Long> fromBob = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return conversationService.createDirect(bobId, aliceId)
                        .getConversation().getConversationId();
            });
            start.countDown();

            long first = fromAlice.get(10, TimeUnit.SECONDS);
            long second = fromBob.get(10, TimeUnit.SECONDS);
            conversationIds.add(first);

            assertEquals(first, second);
            assertEquals(1L, countDirectConversations());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void groupCreationAndOwnerMetadataUpdatePreserveBytes() {
        String originalMeta = "  opaque\nmetadata-with-padding  ";
        ConversationDetails created = conversationService.createGroup(aliceId, originalMeta);
        long conversationId = created.getConversation().getConversationId();
        conversationIds.add(conversationId);

        assertTrue(created.getConversation() instanceof GroupConversation);
        assertEquals(GroupConversation.TYPE, created.getConversation().getType());
        assertEquals(MemberRole.OWNER, created.getMyRole());
        assertEquals(List.of(aliceId), created.getMemberIds());
        assertEquals(originalMeta, created.getConversation().getEncryptedMeta());

        String updatedMeta = "  second-metadata\n";
        ConversationDetails updated = conversationService.updateMeta(aliceId,
                conversationId, updatedMeta);
        assertEquals(updatedMeta, updated.getConversation().getEncryptedMeta());
        assertEquals(updatedMeta,
                conversationService.get(aliceId, conversationId)
                        .getConversation().getEncryptedMeta());
    }

    @Test
    void memberAndNonMemberPermissionsAreEnforced() {
        ConversationDetails group = conversationService.createGroup(aliceId, "group-meta");
        long conversationId = group.getConversation().getConversationId();
        conversationIds.add(conversationId);
        conversationService.addMember(aliceId, conversationId, bobId);

        ConversationDetails bobView = conversationService.get(bobId, conversationId);
        assertEquals(MemberRole.MEMBER, bobView.getMyRole());
        assertEquals(List.of(Math.min(aliceId, bobId), Math.max(aliceId, bobId)),
                bobView.getMemberIds());

        assertThrows(ForbiddenException.class, () -> conversationService.updateMeta(
                bobId, conversationId, "bob-meta"));
        assertThrows(ForbiddenException.class, () -> conversationService.get(
                charlieId, conversationId));
    }

    @Test
    void directConversationRejectsMetadataUpdate() {
        ConversationDetails direct = conversationService.createDirect(aliceId, bobId);
        conversationIds.add(direct.getConversation().getConversationId());

        assertThrows(ValidationException.class, () -> conversationService.updateMeta(
                aliceId, direct.getConversation().getConversationId(), "meta"));
    }

    @Test
    void ownerAddsMemberAndBumpsEpoch() {
        ConversationDetails group = conversationService.createGroup(aliceId, "meta");
        long conversationId = group.getConversation().getConversationId();
        conversationIds.add(conversationId);
        assertEquals(0L, group.getConversation().getEpoch());

        ConversationDetails added = conversationService.addMember(aliceId,
                conversationId, bobId);
        assertEquals(1L, added.getConversation().getEpoch());
        assertEquals(List.of(aliceId, bobId), added.getMemberIds());
        ConversationMember bob = conversationDao.findMember(conversationId, bobId)
                .orElseThrow();
        assertEquals(conversationDao.findById(conversationId).orElseThrow().getLastMsgId(),
                bob.getHistoryFloorMsgId());
    }

    @Test
    void nonOwnerCannotAddMember() {
        long conversationId = createGroupWithBob();
        assertThrows(ForbiddenException.class, () -> conversationService.addMember(
                bobId, conversationId, charlieId));
    }

    @Test
    void addingExistingMemberConflicts() {
        long conversationId = createGroupWithBob();
        assertThrows(ConflictException.class, () -> conversationService.addMember(
                aliceId, conversationId, bobId));
    }

    @Test
    void addingUnknownUserIsNotFound() {
        ConversationDetails group = conversationService.createGroup(aliceId, "meta");
        long conversationId = group.getConversation().getConversationId();
        conversationIds.add(conversationId);
        assertThrows(NotFoundException.class, () -> conversationService.addMember(
                aliceId, conversationId, 9_999_999L));
    }

    @Test
    void concurrentAddOfSameUserBumpsOnce() throws Exception {
        ConversationDetails group = conversationService.createGroup(aliceId, "meta");
        long conversationId = group.getConversation().getConversationId();
        conversationIds.add(conversationId);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Boolean> first = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                try {
                    conversationService.addMember(aliceId, conversationId, bobId);
                    return true;
                } catch (ConflictException expected) {
                    return false;
                }
            });
            Future<Boolean> second = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                try {
                    conversationService.addMember(aliceId, conversationId, bobId);
                    return true;
                } catch (ConflictException expected) {
                    return false;
                }
            });
            start.countDown();
            List<Boolean> results = List.of(first.get(10, TimeUnit.SECONDS),
                    second.get(10, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
            assertEquals(1L, conversationDao.findById(conversationId).orElseThrow()
                    .getEpoch());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void kickBumpsEpochAndReturnsRemovedUser() {
        long conversationId = createGroupWithBob();
        var result = conversationService.kick(aliceId, conversationId, bobId);
        assertEquals(2L, result.getEpoch());
        assertEquals(bobId, result.getRemovedUserId());
        assertEquals(List.of(aliceId), result.getMemberIds());
    }

    @Test
    void leaveBumpsEpoch() {
        long conversationId = createGroupWithBob();
        conversationService.leave(bobId, conversationId);
        assertEquals(2L, conversationDao.findById(conversationId).orElseThrow().getEpoch());
    }

    @Test
    void ownerCannotLeaveWhileOthersRemain() {
        long conversationId = createGroupWithBob();
        assertThrows(ForbiddenException.class,
                () -> conversationService.leave(aliceId, conversationId));
    }

    @Test
    void lastOwnerLeaveDeletesGroup() {
        ConversationDetails group = conversationService.createGroup(aliceId, "meta");
        long conversationId = group.getConversation().getConversationId();
        assertTrue(conversationService.leave(aliceId, conversationId));
        assertTrue(conversationDao.findById(conversationId).isEmpty());
    }

    @Test
    void updateMetaReturnsTheLockedEpochAfterMemberAdd() {
        long conversationId = createGroupWithBob();
        ConversationDetails updated = conversationService.updateMeta(aliceId,
                conversationId, "new-meta");
        assertEquals(1L, updated.getConversation().getEpoch());
        assertEquals(1L, conversationService.get(aliceId, conversationId)
                .getConversation().getEpoch());
    }

    private long createGroupWithBob() {
        ConversationDetails group = conversationService.createGroup(aliceId, "meta");
        long conversationId = group.getConversation().getConversationId();
        conversationIds.add(conversationId);
        conversationService.addMember(aliceId, conversationId, bobId);
        return conversationId;
    }

    private long countDirectConversations() {
        return database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT count(*) FROM conversations WHERE type = 'DIRECT' "
                            + "AND direct_user_low = ? AND direct_user_high = ?")) {
                statement.setLong(1, Math.min(aliceId, bobId));
                statement.setLong(2, Math.max(aliceId, bobId));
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
}
