# Group Chat Invite Codes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Restore owner-issued, hashed, unlimited-use invite codes for group chats while keeping owner add-by-userId.

**Architecture:** Add a forward-only `V4` migration that recreates `group_invite_codes`, then add the existing invite-code model/DAO/generator pattern under `invite/`. `GroupInviteServiceImpl` owns mint, revoke, and join; join bumps the conversation epoch and publishes `MEMBER_JOINED`. `ConversationServiceImpl.kick` revokes the active code in its existing transaction.

**Tech Stack:** Java 21, Gradle, Jetty 12, PostgreSQL, plain JDBC, Gson, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-11-03-group-chat-invite-codes-design.md`

## Global Constraints

- Java 21; plain JDBC `PreparedStatement`; no ORM.
- Migrations are forward-only. Never edit `V1`, `V2`, or `V3`; add `V4`.
- Invite lifetime is minutes. Default `1440`; allowed `1..43200`.
- One unrevoked code per group. Mint revokes all unrevoked rows first.
- Only the SHA-256 hash is stored. Never log or return the raw code after mint.
- Join sets `history_floor_msg_id = conversations.last_msg_id` and bumps epoch once.
- Kick revokes the active code in the same transaction; kick response shape stays unchanged.
- Existing envelope and status-code conventions apply.
- Database suites need `KIWI_TEST_DB_URL`, `KIWI_TEST_DB_USER`, `KIWI_TEST_DB_PASSWORD`; apply migrations before running them.
- Windows verification commands use `.\gradlew.bat`.

## Review Focus

1. An expired-but-unrevoked row still occupies the one-active index; mint must revoke it before insert.
2. A join that read an active code must re-check active state after locking the conversation, or a concurrent revoke wins invisibly.
3. An empty mint body must not reach `BaseServlet.readJson`, which rejects empty bodies.
4. Kick must revoke the code inside its existing transaction; a failed kick must leave the code untouched.
5. An existing member redeeming a now-revoked or expired code still gets the conversation (D8), while a non-member gets `404`.

---

### Task 1: Restore the invite table

**Files:**
- Create: `db/migration/V4__restore_group_invites.sql`
- Modify: `src/test/java/com/kiwi/server/ExpectedFlowSchemaTest.java`

**Interfaces:**
- Produces: `group_invite_codes` with columns `invite_id`, `conversation_id`, `code_hash`, `created_by`, `created_at`, `expires_at`, `revoked_at`; unique index `ux_group_invite_one_active`.

- [ ] **Step 1: Write the failing schema test**

Add to `ExpectedFlowSchemaTest`:

```java
@Test
void groupInviteCodesAreRestoredWithOneActiveIndex() {
    Set<String> columns = columnsOf("group_invite_codes");
    assertEquals(Set.of("invite_id", "conversation_id", "code_hash", "created_by",
            "created_at", "expires_at", "revoked_at"), columns);
    assertTrue(indexNamesOf("group_invite_codes").contains("ux_group_invite_one_active"));
}
```

Add `import static org.junit.jupiter.api.Assertions.assertEquals;` and a helper
next to `columnsOf` that reads `pg_indexes` for
`schemaname = current_schema() AND tablename = ?`, collecting `indexname`.

- [ ] **Step 2: Run the test and verify it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ExpectedFlowSchemaTest"`
Expected: FAIL because `group_invite_codes` does not exist.

- [ ] **Step 3: Create `V4__restore_group_invites.sql`**

```sql
-- KIWI Server — restore group invite codes, version 4
--
-- V3 removed invite-based membership. This migration restores it after the
-- expected-flow rebuild: owner-issued, hashed, unlimited-use codes.

CREATE TABLE group_invite_codes
(
    invite_id       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id BIGINT      NOT NULL REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    code_hash       TEXT        NOT NULL,
    created_by      BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ,
    CONSTRAINT uk_group_invite_code_hash UNIQUE (code_hash),
    CONSTRAINT ck_group_invite_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_group_invite_revoked CHECK (
        revoked_at IS NULL OR revoked_at >= created_at
    ),
    CONSTRAINT ck_group_invite_hash_hex CHECK (code_hash ~ '^[0-9a-f]{64}$')
);

CREATE UNIQUE INDEX ux_group_invite_one_active
    ON group_invite_codes (conversation_id)
    WHERE revoked_at IS NULL;

CREATE INDEX idx_group_invite_conversation
    ON group_invite_codes (conversation_id);

COMMENT ON TABLE group_invite_codes IS
    'Hashed short-code group invites. Raw codes are never stored. A row is active when revoked_at IS NULL and expires_at > now().';
COMMENT ON COLUMN group_invite_codes.code_hash IS
    'Lowercase SHA-256 hex digest of the normalized code.';
COMMENT ON COLUMN group_invite_codes.created_by IS
    'Owner who minted the code; owner-only is enforced by the service.';
```

- [ ] **Step 4: Apply the migration and verify the test passes**

Run: `.\gradlew.bat migrate`
Run: `.\gradlew.bat test --tests "com.kiwi.server.ExpectedFlowSchemaTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add db/migration/V4__restore_group_invites.sql `
  src/test/java/com/kiwi/server/ExpectedFlowSchemaTest.java `
  docs/superpowers/specs/2026-11-03-group-chat-invite-codes-design.md `
  docs/superpowers/plans/2026-11-03-group-chat-invite-codes.md
git commit -m "feat(db): restore group invite codes"
```

---

### Task 2: Invite code generator

**Files:**
- Create: `src/main/java/com/kiwi/server/invite/InviteCodeGenerator.java`
- Create: `src/test/java/com/kiwi/server/invite/InviteCodeGeneratorTest.java`

**Interfaces:**
- Produces:
  - `InviteCodeGenerator.generate() -> String`
  - `InviteCodeGenerator.normalize(String) -> String`
  - `InviteCodeGenerator.hasValidShape(String) -> boolean`
  - `InviteCodeGenerator.hash(String) -> String` (lowercase SHA-256 hex)

- [ ] **Step 1: Write the failing unit test**

```java
@Test
void generatesValidTwelveCharacterCodes() {
    for (int i = 0; i < 1_000; i++) {
        String code = InviteCodeGenerator.generate();
        assertEquals(12, code.length());
        assertTrue(InviteCodeGenerator.hasValidShape(code));
    }
}

@Test
void normalizesHyphensWhitespaceAndCase() {
    assertEquals("7Q4M2X9TAB3C",
            InviteCodeGenerator.normalize(" 7q4m-2x9 tab3c "));
}

@Test
void hashIsLowercaseSha256OfNormalizedCode() {
    assertEquals("ef8d2f565d2fb9dbd5afd366b69dc5c3c73b28fb434e1704a6660e9b61c648c3",
            InviteCodeGenerator.hash("ABCDEFGH1234"));
}

@Test
void rejectsWrongShapeAndAmbiguousLetters() {
    assertFalse(InviteCodeGenerator.hasValidShape("7Q4M2X9TAB3"));
    assertFalse(InviteCodeGenerator.hasValidShape("7Q4M2X9TAB3I"));
}
```

- [ ] **Step 2: Run it and verify it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.invite.InviteCodeGeneratorTest"`
Expected: FAIL because `InviteCodeGenerator` does not exist.

- [ ] **Step 3: Implement the generator**

Use `SecureRandom`, alphabet `0123456789ABCDEFGHJKMNPQRSTVWXYZ`, 12 characters.
`normalize` uppercases and removes `-` and `Character.isWhitespace` characters,
throwing `IllegalArgumentException` for null/blank. `hash` is SHA-256 UTF-8,
lowercase hex via `HexFormat`.

- [ ] **Step 4: Run the unit test**

Run: `.\gradlew.bat test --tests "com.kiwi.server.invite.InviteCodeGeneratorTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add src/main/java/com/kiwi/server/invite/InviteCodeGenerator.java `
  src/test/java/com/kiwi/server/invite/InviteCodeGeneratorTest.java
git commit -m "feat(invite): add invite code generator"
```

---

### Task 3: Invite persistence

**Files:**
- Create: `src/main/java/com/kiwi/server/model/GroupInviteCode.java`
- Create: `src/main/java/com/kiwi/server/dao/GroupInviteCodeDao.java`
- Create: `src/main/java/com/kiwi/server/dao/GroupInviteCodeDaoImpl.java`
- Create: `src/test/java/com/kiwi/server/GroupInviteCodeDaoIntegrationTest.java`

**Interfaces:**
- Consumes: `group_invite_codes` from Task 1.
- Produces:
  - `GroupInviteCode` getters: `getInviteId()`, `getConversationId()`,
    `getCodeHash()`, `getCreatedBy()`, `getCreatedAt()`, `getExpiresAt()`,
    `getRevokedAt()`, `isActive(Instant) -> boolean`.
  - `GroupInviteCodeDao.insert(long conversationId, String codeHash, long createdBy, Instant expiresAt) -> GroupInviteCode`
  - `GroupInviteCodeDao.findByHash(String codeHash) -> Optional<GroupInviteCode>`
  - `GroupInviteCodeDao.findActiveByHash(String codeHash) -> Optional<GroupInviteCode>`
  - `GroupInviteCodeDao.revokeActiveByConversation(long conversationId) -> boolean`

- [ ] **Step 1: Write the failing DAO integration test**

```java
@Test
void insertFindAndRevoke() {
    long groupId = createGroup(aliceId);
    String hash = InviteCodeGenerator.hash("ABCDEFGH1234");
    GroupInviteCode inserted = dao.insert(groupId, hash, aliceId,
            Instant.now().plus(1, ChronoUnit.HOURS));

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
```

The test creates its own `Database`, `UserDao`, `ConversationDao`, and two users;
tear-down deletes the conversation and users, mirroring
`ConversationServiceIntegrationTest`.

- [ ] **Step 2: Run it and verify it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.GroupInviteCodeDaoIntegrationTest"`
Expected: FAIL because the model/DAO classes do not exist.

- [ ] **Step 3: Implement the model and DAO**

`GroupInviteCode` is a plain POJO with the listed fields and getters/setters.
`GroupInviteCodeDaoImpl` SQL:

```sql
INSERT INTO group_invite_codes
    (conversation_id, code_hash, created_by, expires_at)
VALUES (?, ?, ?, ?)
RETURNING invite_id, created_at, expires_at, revoked_at
```

```sql
SELECT invite_id, conversation_id, code_hash, created_by,
       created_at, expires_at, revoked_at
FROM group_invite_codes WHERE code_hash = ?
```

`findActiveByHash` adds `AND revoked_at IS NULL AND expires_at > now()`.
`revokeActiveByConversation` runs:

```sql
UPDATE group_invite_codes SET revoked_at = now()
WHERE conversation_id = ? AND revoked_at IS NULL
```

Use `JdbcUtil.setInstant` and `JdbcUtil.toInstant` for timestamps.

- [ ] **Step 4: Run the DAO test**

Run: `.\gradlew.bat test --tests "com.kiwi.server.GroupInviteCodeDaoIntegrationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add src/main/java/com/kiwi/server/model/GroupInviteCode.java `
  src/main/java/com/kiwi/server/dao/GroupInviteCodeDao.java `
  src/main/java/com/kiwi/server/dao/GroupInviteCodeDaoImpl.java `
  src/test/java/com/kiwi/server/GroupInviteCodeDaoIntegrationTest.java
git commit -m "feat(invite): add invite persistence"
```

---

### Task 4: Mint and revoke

**Files:**
- Create: `src/main/java/com/kiwi/server/invite/IssuedInvite.java`
- Create: `src/main/java/com/kiwi/server/invite/GroupInviteService.java`
- Create: `src/main/java/com/kiwi/server/invite/GroupInviteServiceImpl.java`
- Modify: `src/main/java/com/kiwi/server/config/AppConfig.java`
- Create: `src/test/java/com/kiwi/server/GroupInviteServiceIntegrationTest.java`

**Interfaces:**
- Consumes: `GroupInviteCodeDao` from Task 3; `InviteCodeGenerator` from Task 2.
- Produces:
  - `IssuedInvite(long inviteId, String code, Instant expiresAt)`
  - `GroupInviteService.mint(long callerId, long conversationId, Long expiresInMinutes) -> IssuedInvite`
  - `GroupInviteService.revoke(long callerId, long conversationId) -> void`
  - `AppConfig.DEFAULT_INVITE_TTL_MIN = 1440L`
  - `AppConfig.MAX_INVITE_TTL_MIN = 43200L`

- [ ] **Step 1: Write the failing mint/revoke tests**

In `GroupInviteServiceIntegrationTest`:

```java
@Test
void ownerMintsOneActiveCodeAndRevokesIt() {
    long groupId = createGroup(aliceId);
    IssuedInvite first = service.mint(aliceId, groupId, 60L);

    assertEquals(12, first.code().length());
    assertTrue(first.expiresAt().isAfter(Instant.now().plusSeconds(3_500)));
    assertTrue(inviteDao.findActiveByHash(hash(first.code())).isPresent());

    IssuedInvite second = service.mint(aliceId, groupId, null);
    assertTrue(inviteDao.findActiveByHash(hash(first.code())).isEmpty());
    assertTrue(inviteDao.findActiveByHash(hash(second.code())).isPresent());
    assertTrue(second.expiresAt().isAfter(Instant.now().plusSeconds(23 * 3_600)));

    service.revoke(aliceId, groupId);
    service.revoke(aliceId, groupId);
    assertTrue(inviteDao.findActiveByHash(hash(second.code())).isEmpty());
    assertTrue(publisher.events.isEmpty(), "mint and revoke publish no events");
}

@Test
void mintRejectsInvalidLifetimeNonOwnerAndDirectConversation() {
    long groupId = createGroup(aliceId);
    assertThrows(ValidationException.class, () -> service.mint(aliceId, groupId, 0L));
    assertThrows(ValidationException.class, () -> service.mint(aliceId, groupId, 43_201L));
    assertThrows(ForbiddenException.class, () -> service.mint(bobId, groupId, null));
    long directId = createDirect(aliceId, bobId);
    assertThrows(ValidationException.class, () -> service.mint(aliceId, directId, null));
}

@Test
void expiredUnrevokedCodeDoesNotBlockANewMint() {
    long groupId = createGroup(aliceId);
    IssuedInvite old = service.mint(aliceId, groupId, 1L);
    expireCode(old.inviteId());
    assertNotNull(service.mint(aliceId, groupId, null));
}
```

`createGroup` inserts a `GroupConversation` and the owner row directly through
`ConversationDao`; `createDirect` inserts a `DirectConversation` and both member
rows. `hash(String)` is
`InviteCodeGenerator.hash(InviteCodeGenerator.normalize(code))`. Define a
test-local `RecordingConversationEventPublisher` that implements
`ConversationEventPublisher` and records reason, epoch, affected user, and
roster. `expireCode` runs
`UPDATE group_invite_codes SET created_at = now() - interval '2 minutes',
expires_at = now() - interval '1 minute' WHERE invite_id = ?`.

- [ ] **Step 2: Run and verify it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.GroupInviteServiceIntegrationTest"`
Expected: FAIL because `GroupInviteService` does not exist.

- [ ] **Step 3: Implement `AppConfig` constants and mint/revoke**

Add the two public constants. Implement `GroupInviteServiceImpl` with:

```java
public IssuedInvite mint(long callerId, long conversationId, Long expiresInMinutes) {
    long ttl = resolveTtl(expiresInMinutes);
    return database.inTransaction(connection -> {
        Conversation conversation = requireLockedConversation(conversationId);
        requireGroup(conversation);
        requireOwner(conversationId, callerId);
        inviteCodeDao.revokeActiveByConversation(conversationId);
        String code = InviteCodeGenerator.generate();
        GroupInviteCode invite = inviteCodeDao.insert(conversationId,
                InviteCodeGenerator.hash(code), callerId,
                Instant.now().plus(ttl, ChronoUnit.MINUTES));
        return new IssuedInvite(invite.getInviteId(), code, invite.getExpiresAt());
    });
}

public void revoke(long callerId, long conversationId) {
    database.inTransaction(connection -> {
        Conversation conversation = requireLockedConversation(conversationId);
        requireGroup(conversation);
        requireOwner(conversationId, callerId);
        inviteCodeDao.revokeActiveByConversation(conversationId);
        return null;
    });
}
```

`resolveTtl`: null -> default; outside `1..43200` -> `ValidationException`.
`requireOwner`: `findMember` absent or not owner -> `ForbiddenException`.
`requireGroup`: `supportsGroupMetadata()` false -> `ValidationException`.
No event publisher calls in mint/revoke.

- [ ] **Step 4: Run the mint/revoke tests**

Run: `.\gradlew.bat test --tests "com.kiwi.server.GroupInviteServiceIntegrationTest"`
Expected: PASS for the three tests above.

- [ ] **Step 5: Commit**

```powershell
git add src/main/java/com/kiwi/server/invite/IssuedInvite.java `
  src/main/java/com/kiwi/server/invite/GroupInviteService.java `
  src/main/java/com/kiwi/server/invite/GroupInviteServiceImpl.java `
  src/main/java/com/kiwi/server/config/AppConfig.java `
  src/test/java/com/kiwi/server/GroupInviteServiceIntegrationTest.java
git commit -m "feat(invite): mint and revoke group invites"
```

---

### Task 5: Join with a code

**Files:**
- Modify: `src/main/java/com/kiwi/server/invite/GroupInviteService.java`
- Modify: `src/main/java/com/kiwi/server/invite/GroupInviteServiceImpl.java`
- Modify: `src/test/java/com/kiwi/server/GroupInviteServiceIntegrationTest.java`

**Interfaces:**
- Consumes: `ConversationDao.lockConversation`, `findMember`, `findMemberIds`,
  `addMember`, `bumpEpoch`; `GroupInviteCodeDao.findByHash`, `findActiveByHash`.
- Produces: `GroupInviteService.join(long callerId, String rawCode) -> ConversationDetails`.

- [ ] **Step 1: Write the failing join tests**

```java
@Test
void joinSetsFloorBumpsEpochAndNotifiesEveryMember() {
    long groupId = createGroup(aliceId);
    conversationDao.advanceLastMsgId(groupId, 42L);
    IssuedInvite issued = service.mint(aliceId, groupId, null);

    ConversationDetails details = service.join(bobId, issued.code());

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

    assertEquals(1L, service.join(bobId, issued.code())
            .getConversation().getEpoch());
    assertEquals(2L, service.join(charlieId, issued.code())
            .getConversation().getEpoch());

    int events = publisher.events.size();
    ConversationDetails again = service.join(bobId, issued.code());
    assertEquals(2L, again.getConversation().getEpoch());
    assertEquals(events, publisher.events.size());

    service.revoke(aliceId, groupId);
    assertEquals(2L, service.join(bobId, issued.code())
            .getConversation().getEpoch(), "existing member D8 exception");
}

@Test
void joinRejectsExpiredRevokedUnknownAndMalformedCodes() {
    long groupId = createGroup(aliceId);

    IssuedInvite expired = service.mint(aliceId, groupId, 1L);
    expireCode(expired.inviteId());
    assertThrows(NotFoundException.class, () -> service.join(bobId, expired.code()));

    IssuedInvite revoked = service.mint(aliceId, groupId, null);
    service.revoke(aliceId, groupId);
    assertThrows(NotFoundException.class, () -> service.join(bobId, revoked.code()));

    assertThrows(NotFoundException.class,
            () -> service.join(bobId, "ZZZZZZZZZZZZ"));
    assertThrows(ValidationException.class, () -> service.join(bobId, "abc"));
}

@Test
void concurrentJoinsAddBothMembers() throws Exception {
    long groupId = createGroup(aliceId);
    IssuedInvite issued = service.mint(aliceId, groupId, null);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
        CountDownLatch start = new CountDownLatch(1);
        Future<ConversationDetails> bob = pool.submit(() -> {
            start.await(5, TimeUnit.SECONDS);
            return service.join(bobId, issued.code());
        });
        Future<ConversationDetails> charlie = pool.submit(() -> {
            start.await(5, TimeUnit.SECONDS);
            return service.join(charlieId, issued.code());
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

    assertThrows(NotFoundException.class, () -> racing.join(bobId, issued.code()));
}
```

Add imports for `ExecutorService`, `Executors`, `CountDownLatch`, `Future`, and
`TimeUnit`. `RevokeOnFindDao` delegates every method to `inviteDao` except
`findByHash`, which calls
`inviteDao.revokeActiveByConversation(found.getConversationId())` before
returning the found row.

- [ ] **Step 2: Run and verify it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.GroupInviteServiceIntegrationTest"`
Expected: FAIL because `join` is missing.

- [ ] **Step 3: Implement `join`**

```java
public ConversationDetails join(long callerId, String rawCode) {
    String normalized;
    try {
        normalized = InviteCodeGenerator.normalize(rawCode);
    } catch (IllegalArgumentException e) {
        throw new ValidationException("Invite code is invalid");
    }
    if (!InviteCodeGenerator.hasValidShape(normalized)) {
        throw new ValidationException("Invite code is invalid");
    }
    String codeHash = InviteCodeGenerator.hash(normalized);

    JoinOutcome outcome = database.inTransaction(connection -> {
        GroupInviteCode invite = inviteCodeDao.findByHash(codeHash)
                .orElseThrow(() -> new NotFoundException("Invite not found"));
        Conversation conversation = requireLockedConversation(
                invite.getConversationId());
        requireGroup(conversation);

        ConversationMember existing = conversationDao.findMember(
                invite.getConversationId(), callerId).orElse(null);
        if (existing != null) {
            return new JoinOutcome(details(conversation,
                    conversationDao.findMemberIds(invite.getConversationId()),
                    existing.getRole()), false);
        }

        inviteCodeDao.findActiveByHash(codeHash)
                .orElseThrow(() -> new NotFoundException("Invite not found"));

        long joinPoint = conversation.getLastMsgId();
        if (!conversationDao.addMember(invite.getConversationId(), callerId,
                ConversationMember.ROLE_MEMBER, joinPoint)) {
            throw new ConflictException("Already a member");
        }
        long epoch = conversationDao.bumpEpoch(invite.getConversationId());
        conversation.setEpoch(epoch);
        return new JoinOutcome(details(conversation,
                conversationDao.findMemberIds(invite.getConversationId()),
                ConversationMember.ROLE_MEMBER), true);
    });

    if (outcome.joined()) {
        eventPublisher.conversationChanged(
                outcome.details().getConversation().getConversationId(),
                outcome.details().getMemberIds(), "MEMBER_JOINED",
                outcome.details().getConversation().getEpoch(), callerId);
    }
    return outcome.details();
}
```

Add `private record JoinOutcome(ConversationDetails details, boolean joined) {}`
in `GroupInviteServiceImpl`.

- [ ] **Step 4: Run the join tests**

Run: `.\gradlew.bat test --tests "com.kiwi.server.GroupInviteServiceIntegrationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add src/main/java/com/kiwi/server/invite/GroupInviteService.java `
  src/main/java/com/kiwi/server/invite/GroupInviteServiceImpl.java `
  src/test/java/com/kiwi/server/GroupInviteServiceIntegrationTest.java
git commit -m "feat(invite): join group by invite code"
```

---

### Task 6: Kick revokes the code

**Files:**
- Modify: `src/main/java/com/kiwi/server/service/ConversationServiceImpl.java`
- Modify: `src/main/java/com/kiwi/server/Main.java`
- Modify: `src/test/java/com/kiwi/server/ConversationServiceIntegrationTest.java`
- Modify: `src/test/java/com/kiwi/server/MessageServiceIntegrationTest.java`
- Modify: `src/test/java/com/kiwi/server/SyncIntegrationTest.java`
- Modify: `src/test/java/com/kiwi/server/GroupInviteServiceIntegrationTest.java`

**Interfaces:**
- Consumes: `GroupInviteCodeDao.revokeActiveByConversation`.
- Produces:
  `ConversationServiceImpl(Database, ConversationDao, UserDao, GroupInviteCodeDao, ConversationEventPublisher)`.

- [ ] **Step 1: Write the failing kick test**

Add to `GroupInviteServiceIntegrationTest`:

```java
@Test
void kickRevokesTheActiveCode() {
    long groupId = createGroup(aliceId);
    IssuedInvite issued = service.mint(aliceId, groupId, null);
    service.join(bobId, issued.code());

    conversationService.kick(aliceId, groupId, bobId);

    assertTrue(inviteDao.findActiveByHash(hash(issued.code())).isEmpty());
    assertThrows(NotFoundException.class, () -> service.join(bobId, issued.code()));
}

@Test
void failedKickLeavesTheCodeActive() {
    long groupId = createGroup(aliceId);
    IssuedInvite issued = service.mint(aliceId, groupId, null);

    assertThrows(NotFoundException.class,
            () -> conversationService.kick(aliceId, groupId, charlieId));

    assertTrue(inviteDao.findActiveByHash(hash(issued.code())).isPresent());
}
```

- [ ] **Step 2: Run and verify it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.GroupInviteServiceIntegrationTest"`
Expected: FAIL because kick does not revoke the code.

- [ ] **Step 3: Inject the DAO and revoke inside kick**

Change the constructor to five arguments and remove the old constructors. In
`kick`, after the target checks pass and before removing the member, call:

```java
inviteCodeDao.revokeActiveByConversation(conversationId);
```

The call stays inside the existing `database.inTransaction` block. No
`KickResult` or publisher change.

Update `Main` to create one `GroupInviteCodeDao` and pass it to
`ConversationServiceImpl` and `GroupInviteServiceImpl`.

Update every test constructor call to pass
`new GroupInviteCodeDaoImpl(database)`; `GroupInviteServiceIntegrationTest` also
constructs `ConversationServiceImpl` with a recording publisher.

- [ ] **Step 4: Run affected tests**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ConversationServiceIntegrationTest" --tests "com.kiwi.server.MessageServiceIntegrationTest" --tests "com.kiwi.server.SyncIntegrationTest" --tests "com.kiwi.server.GroupInviteServiceIntegrationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add src/main/java/com/kiwi/server/service/ConversationServiceImpl.java `
  src/main/java/com/kiwi/server/Main.java `
  src/test/java/com/kiwi/server/ConversationServiceIntegrationTest.java `
  src/test/java/com/kiwi/server/MessageServiceIntegrationTest.java `
  src/test/java/com/kiwi/server/SyncIntegrationTest.java `
  src/test/java/com/kiwi/server/GroupInviteServiceIntegrationTest.java
git commit -m "feat(invite): revoke invite code on kick"
```

---

### Task 7: HTTP routes

**Files:**
- Create: `src/main/java/com/kiwi/server/dto/CreateInviteRequest.java`
- Create: `src/main/java/com/kiwi/server/dto/InviteResponse.java`
- Create: `src/main/java/com/kiwi/server/dto/RevokeInviteResponse.java`
- Create: `src/main/java/com/kiwi/server/dto/JoinConversationRequest.java`
- Modify: `src/main/java/com/kiwi/server/http/ConversationServlet.java`
- Modify: `src/main/java/com/kiwi/server/Main.java`
- Modify: `src/test/java/com/kiwi/server/ConversationHttpIntegrationTest.java`

**Interfaces:**
- Consumes: `GroupInviteService` mint/revoke/join.
- Produces:
  - `POST /api/conversations/{id}/invites` -> `201 {inviteId, conversationId, code, expiresAt}`
  - `DELETE /api/conversations/{id}/invites` -> `200 {conversationId, revoked: true}`
  - `POST /api/conversations/join` body `{code}` -> `200` conversation object.

- [ ] **Step 1: Write the failing HTTP tests**

Add to `ConversationHttpIntegrationTest`:

```java
@Test
void groupInviteRoutesMintJoinRotateRevokeAndRespectOwnership() throws Exception {
    long groupId = data(post("/api/conversations/group", aliceToken,
            JsonUtil.json("encryptedMeta", "invite-group")))
            .get("conversationId").getAsLong();

    HttpResponse<String> mint = post("/api/conversations/" + groupId + "/invites",
            aliceToken, "{\"expiresInMinutes\":60}");
    assertEquals(201, mint.statusCode());
    assertEquals("no-store", mint.headers().firstValue("Cache-Control").orElse(""));
    JsonObject minted = data(mint);
    assertEquals(groupId, minted.get("conversationId").getAsLong());
    String firstCode = minted.get("code").getAsString();
    assertEquals(12, firstCode.length());
    assertTrue(Instant.parse(minted.get("expiresAt").getAsString())
            .isAfter(Instant.now().plusSeconds(3_500)));

    HttpResponse<String> secondMint = post(
            "/api/conversations/" + groupId + "/invites", aliceToken,
            "{\"expiresInMinutes\":60}");
    assertEquals(201, secondMint.statusCode());
    String secondCode = data(secondMint).get("code").getAsString();

    assertEquals(404, post("/api/conversations/join", charlieToken,
            JsonUtil.json("code", firstCode)).statusCode());

    HttpResponse<String> bobJoin = post("/api/conversations/join", bobToken,
            JsonUtil.json("code", secondCode));
    assertEquals(200, bobJoin.statusCode());
    assertEquals(1L, data(bobJoin).get("epoch").getAsLong());
    assertEquals(2, data(bobJoin).getAsJsonArray("memberIds").size());

    HttpResponse<String> bobAgain = post("/api/conversations/join", bobToken,
            JsonUtil.json("code", secondCode));
    assertEquals(200, bobAgain.statusCode());
    assertEquals(1L, data(bobAgain).get("epoch").getAsLong());

    assertEquals(200, delete("/api/conversations/" + groupId + "/members/"
            + bobId, aliceToken).statusCode());
    assertEquals(404, post("/api/conversations/join", bobToken,
            JsonUtil.json("code", secondCode)).statusCode());
    assertEquals(404, post("/api/conversations/join", charlieToken,
            JsonUtil.json("code", secondCode)).statusCode());

    assertEquals(200, delete("/api/conversations/" + groupId + "/invites",
            aliceToken).statusCode());

    long ownedGroup = data(post("/api/conversations/group", aliceToken,
            JsonUtil.json("encryptedMeta", "owner-only"))).get("conversationId")
            .getAsLong();
    assertEquals(200, post("/api/conversations/" + ownedGroup + "/members",
            aliceToken, "{\"userId\":" + charlieId + "}").statusCode());
    assertEquals(403, post("/api/conversations/" + ownedGroup + "/invites",
            charlieToken, "{}").statusCode());

    long directId = data(post("/api/conversations/direct", aliceToken,
            "{\"peerId\":" + bobId + "}")).get("conversationId").getAsLong();
    assertEquals(400, post("/api/conversations/" + directId + "/invites",
            aliceToken, null).statusCode());
}

@Test
void groupInviteDefaultsAndValidation() throws Exception {
    long groupId = data(post("/api/conversations/group", aliceToken,
            JsonUtil.json("encryptedMeta", "defaults"))).get("conversationId")
            .getAsLong();

    HttpResponse<String> defaultMint = post(
            "/api/conversations/" + groupId + "/invites", aliceToken, null);
    assertEquals(201, defaultMint.statusCode());
    assertTrue(Instant.parse(data(defaultMint).get("expiresAt").getAsString())
            .isAfter(Instant.now().plusSeconds(23 * 3_600)));

    assertEquals(400, post("/api/conversations/" + groupId + "/invites",
            aliceToken, "{\"expiresInMinutes\":0}").statusCode());
    assertEquals(400, post("/api/conversations/" + groupId + "/invites",
            aliceToken, "{\"expiresInMinutes\":43201}").statusCode());
    assertEquals(400, post("/api/conversations/join", bobToken,
            JsonUtil.json("code", "abc")).statusCode());
    assertEquals(404, post("/api/conversations/join", bobToken,
            JsonUtil.json("code", "ZZZZZZZZZZZZ")).statusCode());
}
```

Use `import java.time.Instant;`.

- [ ] **Step 2: Run and verify it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ConversationHttpIntegrationTest"`
Expected: FAIL with `404`/`405` for the new routes.

- [ ] **Step 3: Implement DTOs and routes**

DTOs:

```java
public record CreateInviteRequest(Long expiresInMinutes) {}
public record InviteResponse(long inviteId, long conversationId, String code,
                             Instant expiresAt) {}
public record RevokeInviteResponse(long conversationId, boolean revoked) {}
public record JoinConversationRequest(String code) {}
```

In `ConversationServlet`, add `JOIN = "join"` and `INVITES = "invites"`.
Handle `join` in the one-segment branch before the delete/get branches. Handle
`invites` in the two-segment branch. Method:

```java
private void invite(HttpServletRequest req, HttpServletResponse res, String rawId)
        throws Exception {
    long callerId = requireUserId(req);
    long conversationId = parseConversationId(rawId);
    if ("POST".equalsIgnoreCase(req.getMethod())) {
        CreateInviteRequest body = req.getContentLengthLong() <= 0
                ? new CreateInviteRequest(null)
                : readJson(req, CreateInviteRequest.class);
        IssuedInvite issued = groupInviteService.mint(callerId, conversationId,
                body.expiresInMinutes());
        res.setHeader("Cache-Control", "no-store");
        writeJson(res, 201, ApiResponse.ok(new InviteResponse(issued.inviteId(),
                conversationId, issued.code(), issued.expiresAt())));
        return;
    }
    if ("DELETE".equalsIgnoreCase(req.getMethod())) {
        groupInviteService.revoke(callerId, conversationId);
        writeJson(res, 200, ApiResponse.ok(
                new RevokeInviteResponse(conversationId, true)));
        return;
    }
    throw new MethodNotAllowedException("POST, DELETE");
}
```

`join` uses `requireMethod(req, "POST")`, reads
`JoinConversationRequest`, calls `groupInviteService.join(callerId, body.code())`,
and writes `200` with `ConversationViewMapper.toResponse(details)`.

Update the `ConversationServlet` constructor to accept `GroupInviteService` and
wire it in `Main`.

- [ ] **Step 4: Run the HTTP suite**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ConversationHttpIntegrationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git add src/main/java/com/kiwi/server/dto/CreateInviteRequest.java `
  src/main/java/com/kiwi/server/dto/InviteResponse.java `
  src/main/java/com/kiwi/server/dto/RevokeInviteResponse.java `
  src/main/java/com/kiwi/server/dto/JoinConversationRequest.java `
  src/main/java/com/kiwi/server/http/ConversationServlet.java `
  src/main/java/com/kiwi/server/Main.java `
  src/test/java/com/kiwi/server/ConversationHttpIntegrationTest.java
git commit -m "feat(invite): expose group invite HTTP routes"
```

---

### Task 8: Documentation and full verification

**Files:**
- Modify: `README.md`
- Modify: `MVP.md`
- Modify: `expected_flow.md`
- Modify: `docs/architecture.md`
- Modify: `docs/database.md`
- Modify: `docs/security.md`
- Modify: `docs/testing.md`
- Modify: `docs/websocket.md`
- Modify: `docs/api/README.md`
- Modify: `docs/api/conversations.md`
- Modify: `docs/features/README.md`
- Modify: `src/main/resources/schema.sql`

**Interfaces:**
- None.

- [ ] **Step 1: Update current-state docs**

- `README.md`: add both invite routes to the API table; add `V4` to the
  migration list; state codes are owner-only, hashed, unlimited-use, default
  24h, one active per group, and kick revokes.
- `MVP.md`: add `group_invite_codes` to the schema section, `V4` to migration
  history, both invite routes to the HTTP table, and invite coverage to
  acceptance.
- `expected_flow.md`: add a "Joining by Invite Code" subsection after "Adding
  Member". Owner mints, default 24h, users redeem, join uses the same epoch bump
  and key exchange as owner-add, kick revokes.
- `docs/architecture.md`: update the owner-controlled membership goal to mention
  invite joins.
- `docs/database.md`: add `group_invite_codes` fields/indexes, add `V4` to
  migration history, and add mint/revoke/join/kick locking to transactions.
- `docs/security.md`: add invite code hashing to allowed crypto, mint/revoke and
  join to the authorization table, and raw-code logging to logging rules.
- `docs/testing.md`: add `InviteCodeGeneratorTest`,
  `GroupInviteCodeDaoIntegrationTest`, `GroupInviteServiceIntegrationTest`, and
  the invite cases in `ConversationHttpIntegrationTest` to the suite map.
- `docs/websocket.md`: add `MEMBER_JOINED` to the reasons list.
- `docs/api/README.md`: add invite mint to the `201` list.
- `docs/api/conversations.md`: add mint/revoke/join sections, add
  `MEMBER_JOINED`, and note kick revokes the code. Add invite errors to the
  table.
- `docs/features/README.md`: add the two HTTP rows and the invite behavior/event
  rows.
- `src/main/resources/schema.sql`: add `V4__restore_group_invites.sql` to the
  canonical schema list.

Do not rewrite historical specs/plans under `docs/superpowers/`.

- [ ] **Step 2: Check for stale current-state claims**

Run:

```powershell
Select-String -Path README.md,MVP.md,expected_flow.md,docs\*.md,docs\api\*.md,docs\features\*.md `
  -Pattern "invites absent|invite-code membership|owner-add only|V3__remove_group_invites.sql.*drops"
```

Expected: no stale claim remains outside `docs/superpowers/` historical files.

- [ ] **Step 3: Run the full suite**

Run:

```powershell
.\gradlew.bat clean test
```

Expected: BUILD SUCCESSFUL. With the test DB variables set, no database suite is
skipped.

- [ ] **Step 4: Verify migrations twice**

Run: `.\gradlew.bat migrate`
Run: `.\gradlew.bat migrate`
Expected: the second run reports zero applied migrations and no checksum error.

- [ ] **Step 5: Commit**

```powershell
git add README.md MVP.md expected_flow.md docs src/main/resources/schema.sql
git commit -m "docs(invite): document group invite codes"
```
