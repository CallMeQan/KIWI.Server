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
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.exception.ValidationException;
import com.kiwi.server.service.invite.GroupInviteService;
import com.kiwi.server.service.invite.GroupInviteServiceImpl;
import com.kiwi.server.service.invite.InviteCodeGenerator;
import com.kiwi.server.service.invite.IssuedInvite;
import com.kiwi.server.model.ConversationDetails;
import com.kiwi.server.model.ConversationMember;
import com.kiwi.server.model.DirectConversation;
import com.kiwi.server.model.GroupConversation;
import com.kiwi.server.model.GroupInviteCode;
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
import java.util.Optional;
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

class GroupInviteServiceIntegrationTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private Database database;
    private ConversationDao conversationDao;
    private UserDao userDao;
    private GroupInviteCodeDao inviteDao;
    private GroupInviteService service;
    private ConversationService conversationService;
    private RecordingConversationEventPublisher publisher;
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
        inviteDao = new GroupInviteCodeDaoImpl(database);
        publisher = new RecordingConversationEventPublisher();
        service = new GroupInviteServiceImpl(database, conversationDao, inviteDao,
                publisher);
        conversationService = new ConversationServiceImpl(database, conversationDao,
                userDao, inviteDao, publisher);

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
    void ownerMintsOneActiveCodeAndRevokesIt() {
        long groupId = createGroup(aliceId);
        IssuedInvite first = service.mint(aliceId, groupId, 60L);

        assertEquals(12, first.getCode().length());
        assertTrue(first.getExpiresAt().isAfter(Instant.now().plusSeconds(3_500)));
        assertTrue(inviteDao.findActiveByHash(hash(first.getCode())).isPresent());

        IssuedInvite second = service.mint(aliceId, groupId, null);
        assertTrue(inviteDao.findActiveByHash(hash(first.getCode())).isEmpty());
        assertTrue(inviteDao.findActiveByHash(hash(second.getCode())).isPresent());
        assertTrue(second.getExpiresAt().isAfter(Instant.now().plusSeconds(23 * 3_600)));

        service.revoke(aliceId, groupId);
        service.revoke(aliceId, groupId);
        assertTrue(inviteDao.findActiveByHash(hash(second.getCode())).isEmpty());
        assertTrue(publisher.events.isEmpty(), "mint and revoke publish no events");
    }

    @Test
    void mintRejectsInvalidLifetimeNonOwnerAndDirectConversation() {
        long groupId = createGroup(aliceId);
        assertThrows(ValidationException.class, () -> service.mint(aliceId, groupId, 0L));
        assertThrows(ValidationException.class,
                () -> service.mint(aliceId, groupId, 43_201L));
        assertThrows(ForbiddenException.class, () -> service.mint(bobId, groupId, null));
        long directId = createDirect(aliceId, bobId);
        assertThrows(ValidationException.class,
                () -> service.mint(aliceId, directId, null));
    }

    @Test
    void expiredUnrevokedCodeDoesNotBlockANewMint() {
        long groupId = createGroup(aliceId);
        IssuedInvite old = service.mint(aliceId, groupId, 1L);
        expireCode(old.getInviteId());
        assertNotNull(service.mint(aliceId, groupId, null));
    }

    @Test
    void joinSetsFloorBumpsEpochAndNotifiesEveryMember() {
        long groupId = createGroup(aliceId);
        conversationDao.advanceLastMsgId(groupId, 42L);
        IssuedInvite issued = service.mint(aliceId, groupId, null);

        ConversationDetails details = service.join(bobId, issued.getCode());

        assertEquals(1L, details.getConversation().getEpoch());
        assertTrue(details.getMemberIds().containsAll(List.of(aliceId, bobId)));
        assertEquals(42L, conversationDao.findMember(groupId, bobId)
                .orElseThrow().getHistoryFloorMsgId());
        assertEquals("MEMBER_JOINED", publisher.lastReason());
        assertEquals(1L, publisher.lastEpoch());
        assertEquals(bobId, publisher.lastAffectedUserId());
    }

    @Test
    void oneCodeServesUnlimitedJoinsAndIsIdempotentForMembers() {
        long groupId = createGroup(aliceId);
        IssuedInvite issued = service.mint(aliceId, groupId, null);

        assertEquals(1L, service.join(bobId, issued.getCode())
                .getConversation().getEpoch());
        assertEquals(2L, service.join(charlieId, issued.getCode())
                .getConversation().getEpoch());

        int events = publisher.events.size();
        ConversationDetails again = service.join(bobId, issued.getCode());
        assertEquals(2L, again.getConversation().getEpoch());
        assertEquals(events, publisher.events.size());

        service.revoke(aliceId, groupId);
        assertEquals(2L, service.join(bobId, issued.getCode())
                .getConversation().getEpoch(), "existing member D8 exception");
    }

    @Test
    void joinRejectsExpiredRevokedUnknownAndMalformedCodes() {
        long groupId = createGroup(aliceId);

        IssuedInvite expired = service.mint(aliceId, groupId, 1L);
        expireCode(expired.getInviteId());
        assertThrows(NotFoundException.class, () -> service.join(bobId, expired.getCode()));

        IssuedInvite revoked = service.mint(aliceId, groupId, null);
        service.revoke(aliceId, groupId);
        assertThrows(NotFoundException.class, () -> service.join(bobId, revoked.getCode()));

        assertThrows(NotFoundException.class,
                () -> service.join(bobId, "ZZZZZZZZZZZZ"));
        assertThrows(ValidationException.class, () -> service.join(bobId, "abc"));
    }

    @Test
    void concurrentJoinsAddTwoMembers() throws Exception {
        long groupId = createGroup(aliceId);
        IssuedInvite issued = service.mint(aliceId, groupId, null);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<ConversationDetails> bob = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return service.join(bobId, issued.getCode());
            });
            Future<ConversationDetails> charlie = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return service.join(charlieId, issued.getCode());
            });
            start.countDown();
            bob.get(10, TimeUnit.SECONDS);
            charlie.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(2L, conversationDao.findById(groupId).orElseThrow().getEpoch());
        assertTrue(conversationDao.findMemberIds(groupId)
                .containsAll(List.of(aliceId, bobId, charlieId)));
    }

    @Test
    void joinRechecksActiveStateAfterTheConversationLock() {
        long groupId = createGroup(aliceId);
        IssuedInvite issued = service.mint(aliceId, groupId, null);
        GroupInviteCodeDao racingDao = new RevokeOnFindDao(inviteDao);
        GroupInviteService racing = new GroupInviteServiceImpl(database,
                conversationDao, racingDao, publisher);

        assertThrows(NotFoundException.class, () -> racing.join(bobId, issued.getCode()));
    }

    @Test
    void kickRevokesTheActiveCode() {
        long groupId = createGroup(aliceId);
        IssuedInvite issued = service.mint(aliceId, groupId, null);
        service.join(bobId, issued.getCode());

        conversationService.kick(aliceId, groupId, bobId);

        assertTrue(inviteDao.findActiveByHash(hash(issued.getCode())).isEmpty());
        assertThrows(NotFoundException.class, () -> service.join(bobId, issued.getCode()));
    }

    @Test
    void failedKickLeavesTheCodeActive() {
        long groupId = createGroup(aliceId);
        IssuedInvite issued = service.mint(aliceId, groupId, null);

        assertThrows(NotFoundException.class,
                () -> conversationService.kick(aliceId, groupId, charlieId));

        assertTrue(inviteDao.findActiveByHash(hash(issued.getCode())).isPresent());
    }

    private long createGroup(long ownerId) {
        GroupConversation conversation = conversationDao.insertGroup("group-meta");
        conversationDao.addMember(conversation.getConversationId(), ownerId,
                MemberRole.OWNER, 0L);
        conversationIds.add(conversation.getConversationId());
        return conversation.getConversationId();
    }

    private long createDirect(long lowUserId, long highUserId) {
        long low = Math.min(lowUserId, highUserId);
        long high = Math.max(lowUserId, highUserId);
        DirectConversation conversation = conversationDao.insertDirect(low, high);
        conversationDao.addMember(conversation.getConversationId(), low,
                MemberRole.MEMBER, 0L);
        conversationDao.addMember(conversation.getConversationId(), high,
                MemberRole.MEMBER, 0L);
        conversationIds.add(conversation.getConversationId());
        return conversation.getConversationId();
    }

    private void expireCode(long inviteId) {
        database.withConnection(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE group_invite_codes SET created_at = now() - interval '2 minutes', "
                            + "expires_at = now() - interval '1 minute' "
                            + "WHERE invite_id = ?")) {
                statement.setLong(1, inviteId);
                statement.executeUpdate();
            }
            return null;
        });
    }

    private static String hash(String code) {
        return InviteCodeGenerator.hash(InviteCodeGenerator.normalize(code));
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return prefix + "_" + suffix;
    }

    private static final class RevokeOnFindDao implements GroupInviteCodeDao {
        private final GroupInviteCodeDao delegate;

        private RevokeOnFindDao(GroupInviteCodeDao delegate) {
            this.delegate = delegate;
        }

        @Override
        public GroupInviteCode insert(long conversationId, String codeHash,
                                      long createdBy, Instant expiresAt) {
            return delegate.insert(conversationId, codeHash, createdBy, expiresAt);
        }

        @Override
        public Optional<GroupInviteCode> findByHash(String codeHash) {
            Optional<GroupInviteCode> found = delegate.findByHash(codeHash);
            found.ifPresent(invite ->
                    delegate.revokeActiveByConversation(invite.getConversationId()));
            return found;
        }

        @Override
        public Optional<GroupInviteCode> findActiveByHash(String codeHash) {
            return delegate.findActiveByHash(codeHash);
        }

        @Override
        public boolean revokeActiveByConversation(long conversationId) {
            return delegate.revokeActiveByConversation(conversationId);
        }
    }

    private static final class RecordingConversationEventPublisher
            implements ConversationEventPublisher {
        private final List<Event> events = new ArrayList<>();

        @Override
        public void conversationChanged(long conversationId, Collection<Long> memberIds,
                                        String reason, long epoch, Long affectedUserId) {
            events.add(new Event(conversationId, List.copyOf(memberIds), reason, epoch,
                    affectedUserId));
        }

        @Override
        public void conversationRemoved(long conversationId, long userId, String reason,
                                        long epoch) {
        }

        @Override
        public void conversationDeleted(long conversationId, Collection<Long> memberIds) {
        }

        String lastReason() {
            return events.isEmpty() ? null : events.get(events.size() - 1).reason();
        }

        long lastEpoch() {
            return events.isEmpty() ? -1 : events.get(events.size() - 1).epoch();
        }

        Long lastAffectedUserId() {
            return events.isEmpty() ? null : events.get(events.size() - 1).affectedUserId();
        }

        private record Event(long conversationId, List<Long> memberIds, String reason,
                             long epoch, Long affectedUserId) {
        }
    }
}
