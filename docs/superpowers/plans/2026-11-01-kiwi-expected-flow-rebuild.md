# KIWI Expected-Flow Rebuild Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the KIWI server implement `expected_flow.md` — attributed messages, group epochs, recipient-routed sender-key packages, owner-adds-member with epoch bump, a client-cursor sync stream, and register-with-keys-returning-JWT.

**Architecture:** In-place rebuild of an existing Jetty 12 / PostgreSQL / plain-JDBC MVC server. Layers stay: `http`/`ws` controllers → `service` interfaces → `dao` interfaces → PostgreSQL, with `view` mappers and POJO DTOs. Two new destructive migrations (V2, V3) reset the dev data, reshape `messages` and `key_bundles`, add `conversations.epoch`, drop `last_delivered_msg_id` and `group_invite_codes`, then the layers are updated task by task.

**Tech Stack:** Java 21, Gradle (Groovy), Jetty 12 ee10 + native WebSocket, Gson, jjwt HS256, PostgreSQL, `PreparedStatement` only (no ORM), BCrypt, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-11-01-kiwi-expected-flow-rebuild-design.md` (authority order: `expected_flow.md` > spec > everything else). Read both before starting.

## Global Constraints

- **No git operations.** Do not add, commit, branch, or stash; use file edits only. Every task ends with a green test run instead of a commit.
- **No content cryptography.** `service/`, `http/`, `dao/`, `ws/`, `delivery/`, `view/` must not import `Cipher` or `Signature`. Only `auth/services/JwtTokenService` (HMAC) and token hashing may use crypto.
- **Verbatim storage.** `ciphertext`, `iv`, `encryptedMeta` are never trimmed, decoded, parsed, or re-encoded.
- **Always authenticate.** Every API and WS operation uses the Bearer JWT; sender identity always comes from the authenticated session, never from the request body.
- **Interfaces stay interfaces.** Every DAO and domain service remains an interface plus an `Impl`. `Main` stays the only composition root.
- **Limits:** ciphertext ≤ 1,000,000 chars; `iv` and `clientMsgId` ≤ 64 chars; message page `limit` default 100, **max 1000**; upload cap stays 25 MiB.
- **Message types:** exactly `TEXT`, `SENDER_KEY`, `FILE_KEY`. `SENDER_KEY_DIST` and `SYSTEM` no longer exist.
- **Test DB:** integration tests skip unless `KIWI_TEST_DB_URL`, `KIWI_TEST_DB_USER`, `KIWI_TEST_DB_PASSWORD` are set. Unit tests must pass without them.
- **Run:** `.\gradlew.bat test --tests "com.kiwi.server.<Class>"` for a single suite; `.\gradlew.bat test` for everything.
- **Migration immutability:** never edit `db/migration/V1__initial_schema.sql`; all schema change goes in V2.

## Review Focus

1. A `SENDER_KEY` package sent to a non-member, to the sender themselves, or in a DIRECT conversation must be rejected with 400/403 and never stored — otherwise a member can leak or receive a key package outside its recipient.
2. Two concurrent owner requests adding the same user must produce exactly one membership row and exactly one epoch bump (one 200, one 409).
3. Sync at the limit boundary: `limit` = 1000, `hasMore` true/false flip, `since` beyond the newest message, and a new member's history floor must all return the expected stream without moving any server-side state.
4. Group message epoch: `epoch == current` and `epoch < current` accepted; `epoch > current` rejected with 409 and nothing stored.
5. Owner leave: with other members present it is rejected; as the last member it deletes the group and every member/message row cascades away.

---

### Task 1: Data layer — V2 migration, attributed messages, epochs

**Files:**
- Create: `db/migration/V2__expected_flow.sql`
- Create: `src/test/java/com/kiwi/server/ExpectedFlowSchemaTest.java`
- Modify: `src/main/java/com/kiwi/server/model/Message.java` (add `senderId`, `recipientId`, `epoch`)
- Modify: `src/main/java/com/kiwi/server/model/Conversation.java` (add `epoch`)
- Modify: `src/main/java/com/kiwi/server/model/ConversationMember.java` (remove `lastDeliveredMsgId`)
- Modify: `src/main/java/com/kiwi/server/dao/ConversationDao.java` + `ConversationDaoImpl.java`
- Modify: `src/main/java/com/kiwi/server/dao/MessageDao.java` + `MessageDaoImpl.java`
- Modify: `src/main/java/com/kiwi/server/service/MessageService.java` + `MessageServiceImpl.java` (compile-only: drop `advanceCursor`, `since` defaults to 0 — fully rewritten in Task 5)
- Modify: `src/main/java/com/kiwi/server/service/ConversationServiceImpl.java` + `src/main/java/com/kiwi/server/invite/GroupInviteServiceImpl.java` (call-site arity for `addMember`)
- Modify: `src/main/java/com/kiwi/server/http/MessageServlet.java` (remove the post-write cursor advance)
- Modify: `src/main/java/com/kiwi/server/dto/ConversationResponse.java`, `src/main/java/com/kiwi/server/view/ConversationViewMapper.java` (expose `epoch`)
- Test: `ConversationViewMapperTest`, `SchemaMigratorTest`

**Interfaces:**
- Consumes: existing `Database.withConnection` / `inTransaction`.
- Produces:
  - `Conversation#getEpoch()/setEpoch(long)`; `Message#getSenderId()/setSenderId(long)`, `Message#getRecipientId()/setRecipientId(Long)`, `Message#getEpoch()/setEpoch(Long)`.
  - `ConversationDao.addMember(long conversationId, long userId, String role, long historyFloorMsgId)` (drops the old `initialCursor` parameter).
  - `ConversationDao.long bumpEpoch(long conversationId)` — `UPDATE conversations SET epoch = epoch + 1 WHERE conversation_id = ? RETURNING epoch`.
  - `MessageDao.Optional<Message> findByClientMsgId(long conversationId, long senderId, Long recipientId, String clientMsgId)`.
  - `MessageDao.List<Message> findAfter(long conversationId, long viewerUserId, long afterMessageId, int limit)` — recipient-filtered history read.
  - `MessageDao.List<Message> findSyncAfter(long userId, long afterMessageId, int limit)` — all-membership stream.
  - `MessageDao.advanceCursor(...)` is deleted.
  - `ConversationResponse` gains `long epoch` (constructor order: after `myRole`); the mapper fills it.

- [ ] **Step 1: Write the failing schema test**

```java
// ExpectedFlowSchemaTest: asserts the V2 shape on a migrated test DB.
@Test void expectedFlowColumnsExist() {
    // conversations.epoch exists and defaults to 0
    // messages has sender_id NOT NULL, recipient_id, epoch
    // conversation_members has no last_delivered_msg_id
    // key_bundles has encryption_public_key + identity_signing_public_key
}
```

Query `information_schema.columns` / `to_regclass('group_invite_codes')` through `Database.withConnection`; `assumeTrue` the three `KIWI_TEST_DB_*` variables exactly as the existing integration tests do.

- [ ] **Step 2: Run it and confirm it fails**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ExpectedFlowSchemaTest"`
Expected: FAIL — `epoch` column missing / legacy key-bundle columns present.

- [ ] **Step 3: Write `db/migration/V2__expected_flow.sql`**

Header comment: "Destructive reshape to the expected_flow contract; dev data may be reset." Statements in this order:

```sql
-- Destructive dev reset: key material and message identity are rebuilt below,
-- so old accounts cannot re-register or fetch bundles. Clear all user-owned
-- data (CASCADE clears profiles, conversations, members, sessions, invites,
-- and the old key_bundles/messages rows).
TRUNCATE TABLE users RESTART IDENTITY CASCADE;

ALTER TABLE conversations ADD COLUMN epoch BIGINT NOT NULL DEFAULT 0;
ALTER TABLE conversations ADD CONSTRAINT ck_conversations_epoch_nonneg CHECK (epoch >= 0);

DROP TABLE key_bundles;
CREATE TABLE key_bundles (
    user_id BIGINT PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    encryption_public_key TEXT NOT NULL,
    identity_signing_public_key TEXT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE conversation_members DROP COLUMN last_delivered_msg_id;

DROP TABLE messages;
CREATE TABLE messages (
    message_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id BIGINT NOT NULL REFERENCES conversations (conversation_id) ON DELETE CASCADE,
    sender_id BIGINT NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    recipient_id BIGINT REFERENCES users (id) ON DELETE CASCADE,
    epoch BIGINT,
    ciphertext TEXT NOT NULL,
    iv VARCHAR(64) NOT NULL,
    msg_type VARCHAR(20) NOT NULL,
    client_msg_id VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_messages_type CHECK (msg_type IN ('TEXT', 'SENDER_KEY', 'FILE_KEY')),
    CONSTRAINT ck_messages_client_msg_id_len CHECK (char_length(client_msg_id) BETWEEN 1 AND 64),
    CONSTRAINT ck_messages_epoch_nonneg CHECK (epoch IS NULL OR epoch >= 0),
    CONSTRAINT ck_messages_sender_key_recipient CHECK (
        (msg_type = 'SENDER_KEY' AND recipient_id IS NOT NULL)
        OR (msg_type <> 'SENDER_KEY' AND recipient_id IS NULL))
);
CREATE UNIQUE INDEX ux_messages_dedup ON messages
    (conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id);
CREATE INDEX idx_messages_conv_id ON messages (conversation_id, message_id);
CREATE INDEX idx_messages_sync ON messages (message_id) WHERE recipient_id IS NULL;
```

- [ ] **Step 4: Apply the migration**

Run: `.\gradlew.bat migrate`
Expected: `V2` applied and logged; a second run is a no-op.

- [ ] **Step 5: Run the schema test to confirm it passes**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ExpectedFlowSchemaTest"`
Expected: PASS.

- [ ] **Step 6: Update the models, then the DAOs, to the new SQL**

Model getters/setters per the Interfaces block. `ConversationMember` loses `lastDeliveredMsgId` entirely.

`ConversationDaoImpl`: every conversation `SELECT`/`RETURNING` gains `epoch`; `mapConversation` sets it; `ADD_MEMBER_SQL` drops the cursor column; add `bumpEpoch` with the SQL above. `MessageDaoImpl`: map `sender_id`, `recipient_id`, `epoch`; rewrite the insert to include all columns and `ON CONFLICT (conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id) DO NOTHING`; history read adds `AND (recipient_id IS NULL OR recipient_id = ?)`; new sync query:

```sql
SELECT ms.message_id, ms.conversation_id, ms.sender_id, ms.recipient_id, ms.epoch,
       ms.ciphertext, ms.iv, ms.msg_type, ms.client_msg_id, ms.created_at
FROM messages ms
JOIN conversation_members m ON m.conversation_id = ms.conversation_id
WHERE m.user_id = ?
  AND ms.message_id > ?
  AND ms.message_id > m.history_floor_msg_id
  AND (ms.recipient_id IS NULL OR ms.recipient_id = ?)
ORDER BY ms.message_id ASC
LIMIT ?
```

- [ ] **Step 7: Update the DAO-level suites to the new signatures**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ConversationServiceIntegrationTest" --tests "com.kiwi.server.MessageServiceIntegrationTest"`
Expected: first run FAILS to compile on removed members (`advanceCursor`, `lastDeliveredMsgId`, `addMember` arity). Fix every call site mechanically, delete assertions about the removed cursor, and re-run until the suites compile and pass. These suites are fully rewritten in Tasks 3–5, so a temporary `@Disabled` is not allowed.

- [ ] **Step 8: Verify the whole project still compiles**

Run: `.\gradlew.bat compileJava compileTestJava`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 9: Update the migration test for the new file count**

Change `SchemaMigratorTest.migrateIsIdempotentAndRecordsTheBaseline` so it asserts the V1 row is recorded exactly once (query `schema_migrations` by description/version) instead of asserting the table holds exactly one row; V2 now adds a second row.

Run: `.\gradlew.bat test --tests "com.kiwi.server.config.SchemaMigratorTest"`
Expected: PASS.

---

### Task 2: Key bundle shape + register with keys returning JWT

**Files:**
- Modify: `src/main/java/com/kiwi/server/model/KeyBundle.java`
- Modify: `src/main/java/com/kiwi/server/dto/KeyBundleRequest.java`, `KeyBundleResponse.java`
- Modify: `src/main/java/com/kiwi/server/service/KeyValidator.java`, `KeyService.java`, `KeyServiceImpl.java`
- Modify: `src/main/java/com/kiwi/server/dao/KeyBundleDaoImpl.java`
- Modify: `src/main/java/com/kiwi/server/view/KeyViewMapper.java`
- Modify: `src/main/java/com/kiwi/server/http/KeyBundleServlet.java`
- Modify: `src/main/java/com/kiwi/server/dto/RegisterRequest.java`
- Modify: `src/main/java/com/kiwi/server/auth/AuthService.java`, `AuthServiceImpl.java`
- Modify: `src/main/java/com/kiwi/server/http/AuthServlet.java`
- Modify: `src/main/java/com/kiwi/server/Main.java`
- Test: `KeyBundleIntegrationTest`, `KeyHttpIntegrationTest`, `KeyViewMapperTest`, `KeyValidatorTest`, `AuthHttpIntegrationTest`, `AuthServiceIntegrationTest`, `AuthSerializationTest`

**Interfaces:**
- Consumes: `AuthSessionDao`, `TokenService`, `ProfileDao`, `UserDao` already injected into `AuthServiceImpl`.
- Produces:
  - `KeyBundle#getEncryptionPublicKey()/setEncryptionPublicKey(String)`, `KeyBundle#getIdentitySigningPublicKey()/setIdentitySigningPublicKey(String)`.
  - `KeyService#upload(long userId, String encryptionPublicKey, String identitySigningPublicKey) -> KeyBundle`.
  - `KeyValidator#requireValid(String encryptionPublicKey, String identitySigningPublicKey)` (both required, ≤ 16_384 chars; `MAX_SIGNATURE_CHARS` removed).
  - `AuthService#register(String username, String password, String encryptionPublicKey, String identitySigningPublicKey) -> LoginResult`.
  - `RegisterRequest(String username, String password, String encryptionPublicKey, String identitySigningPublicKey)`.

- [ ] **Step 1: Write the failing tests**

```java
// KeyHttpIntegrationTest
@Test void bundleRoundTripsBothPublicKeys() {
    // PUT /api/keys/bundle {"encryptionPublicKey":"enc-key","identitySigningPublicKey":"sig-key"}
    // -> 200, both values byte-identical
    // GET /api/keys/bundle/{userId} -> same two values
}
@Test void bundleRejectsMissingSigningKey() {
    // {"encryptionPublicKey":"enc-key"} -> 400
}

// AuthHttpIntegrationTest
@Test void registerStoresKeysAndReturnsJwt() {
    // POST /api/auth/register with username/password + both keys
    // -> 201, data.token non-blank, data.userId > 0, data.expiresAt present
    // GET /api/auth/me with that token -> 200
    // GET /api/keys/bundle/{userId} -> both keys identical to registration
}
@Test void duplicateUsernameStillConflicts() {
    // second register with same username -> 409
}
```

- [ ] **Step 2: Run them and confirm they fail**

Run: `.\gradlew.bat test --tests "com.kiwi.server.KeyHttpIntegrationTest" --tests "com.kiwi.server.AuthHttpIntegrationTest"`
Expected: FAIL — `token` field unknown / absent from the register response.

- [ ] **Step 3: Reshape the bundle through every layer**

`KeyBundleDaoImpl`: columns `encryption_public_key`, `identity_signing_public_key`; upsert `ON CONFLICT (user_id) DO UPDATE` updating both key columns and `updated_at`; `findByUserId` keeps the `users.deleted_at IS NULL` join. Update `KeyViewMapper` and `KeyBundleServlet` to the two-field request. `KeyValidator.requireValid` validates exactly two values with `MAX_KEY_CHARS`.

- [ ] **Step 4: Implement register-with-keys-and-JWT**

`AuthServiceImpl` gains a `KeyBundleDao` constructor dependency (add it to both constructors; `Main` passes `keyBundleDao`). Before the transaction, run `KeyValidator.requireValid(encryptionPublicKey, identitySigningPublicKey)` so registration rejects missing/oversized keys exactly like `PUT /api/keys/bundle`. Inside the existing `database.inTransaction`:

1. insert user, insert empty profile, `keyBundleDao.upsert(bundle with both keys)`;
2. create a session row exactly like `login` does (`findActiveByUserId` → `revokeAllActive` → `insert`) and revoke the previous socket via the existing `onSessionRevoked` callback after commit;
3. issue the JWT after commit with `tokenService.issue(userId, username, sessionId, issuedAt, expiresAt)`; if issuance throws, revoke the just-created session before rethrowing (mirror `login`);
4. return `LoginResult`.

`AuthServlet.register` writes `201` with `AuthViewMapper.toAuthResponse(result)`.

- [ ] **Step 5: Run the suites**

Run: `.\gradlew.bat test --tests "com.kiwi.server.KeyHttpIntegrationTest" --tests "com.kiwi.server.KeyBundleIntegrationTest" --tests "com.kiwi.server.AuthHttpIntegrationTest" --tests "com.kiwi.server.AuthServiceIntegrationTest"`
Expected: PASS (after updating the older key/auth suites to the new field names and the token-returning register).

- [ ] **Step 6: Verify no crypto imports appeared**

Run: `.\gradlew.bat test --tests "com.kiwi.server.SecurityInvariantTest"`
Expected: PASS.

---

### Task 3: Send path — sender attribution, epoch rule, recipient routing

**Files:**
- Modify: `src/main/java/com/kiwi/server/service/SendMessageCommand.java`
- Modify: `src/main/java/com/kiwi/server/service/MessageService.java`, `MessageServiceImpl.java`
- Modify: `src/main/java/com/kiwi/server/dto/SendMessageRequest.java`, `MessageResponse.java`, `WsEnvelope.java`
- Modify: `src/main/java/com/kiwi/server/view/MessageViewMapper.java`
- Modify: `src/main/java/com/kiwi/server/http/MessageServlet.java`
- Modify: `src/main/java/com/kiwi/server/ws/ChatWebSocket.java`, `WsSessionRegistry.java`
- Test: `MessageServiceIntegrationTest`, `MessageViewMapperTest`, `WebSocketIntegrationTest`, `ws/WsSessionRegistryTest`

**Interfaces:**
- Consumes: `ConversationDao.findMember`, `ConversationDao.findById` (now carries `epoch`), `MessageDao.insertIfAbsent`/`findByClientMsgId`.
- Produces:
  - `SendMessageCommand(long conversationId, String ciphertext, String iv, String messageType, String clientMsgId, Long epoch, Long recipientId)`.
  - `SendResult(Message message, boolean duplicate)` unchanged.
  - `MessageResponse(long messageId, long sequence, long conversationId, long senderId, String type, Long recipientId, Long epoch, String ciphertext, String iv, String clientMsgId, Instant createdAt)`.
  - `WsEnvelope` gains `senderId`, `recipientId`, `epoch`, `sequence`.

- [ ] **Step 1: Write the failing tests**

```java
// MessageServiceIntegrationTest
@Test void senderIsDerivedFromArgumentNotRequest() {
    // Alice sends TEXT in a direct conversation -> stored message.getSenderId() == aliceId
}
@Test void groupMessageAcceptsCurrentAndStaleEpoch() {
    // group epoch 1: send epoch 1 -> ok; send epoch 0 -> ok
}
@Test void groupMessageRejectsFutureEpoch() {
    // group epoch 0: send epoch 1 -> ConflictException, message count unchanged
}
@Test void directMessageIgnoresEpoch() {
    // direct send with epoch 5 -> stored epoch is null
}
@Test void senderKeyRequiresRecipientMember() {
    // SENDER_KEY to non-member -> ForbiddenException
    // SENDER_KEY with recipientId == sender -> ValidationException
    // SENDER_KEY in DIRECT conversation -> ValidationException
    // TEXT with recipientId -> ValidationException
}
@Test void sameClientMsgIdDedupsPerSenderAndRecipient() {
    // Alice sends SENDER_KEY to Bob with clientMsgId X; retry -> duplicate=true, same id, one row
    // Alice sends SENDER_KEY to Charlie with the same clientMsgId X -> new row
}

// WebSocketIntegrationTest
@Test void senderKeyPushGoesOnlyToRecipient() {
    // Alice, Bob, Charlie online in one group; Alice sends SENDER_KEY recipient=Bob
    // Bob receives MESSAGE; Charlie receives nothing; Alice receives ACK with sequence == messageId
}
```

- [ ] **Step 2: Run them and confirm they fail**

Run: `.\gradlew.bat test --tests "com.kiwi.server.MessageServiceIntegrationTest"`
Expected: FAIL — receiver fan-out includes Charlie / epoch unknown.

- [ ] **Step 3: Implement validation in `MessageServiceImpl.send`**

Inside the existing transaction after the membership check:

1. `Conversation conversation = conversationDao.findById(command.conversationId())` — if group, require `command.epoch() != null`, `epoch >= 0`, `epoch <= conversation.getEpoch()`, else `ConflictException("Message epoch is ahead of the conversation")`; if direct, set `epoch = null`.
2. Type/recipient matrix: `SENDER_KEY` requires `recipientId != null`, recipient ≠ sender, conversation is GROUP, and `conversationDao.findMember(conversationId, recipientId)` present, else `ForbiddenException("Recipient is not a conversation member")`; `TEXT`/`FILE_KEY` with a non-null `recipientId` → `ValidationException`.
3. Set `senderId` from the method argument on the `Message` **after** building it from the command, then insert.

Send-result push: keep `eventPublisher.messageCreated(...)` unchanged; the registry applies routing.

- [ ] **Step 4: Apply recipient routing in `WsSessionRegistry.messageCreated`**

If `message.getRecipientId() != null`, send only to that user's sessions (still skipping the submitting `connectionId`); otherwise fan out to all `memberIds` as today.

- [ ] **Step 5: Thread the new fields through DTO/WS/HTTP**

`MessageServlet.send` and `ChatWebSocket.handleMessage` build `SendMessageCommand` with `envelope.getEpoch()` and `envelope.getRecipientId()`. `MessageViewMapper.toResponse` fills the new `MessageResponse` shape with `sequence = message.getMessageId()`. `WsEnvelope.message` and `WsEnvelope.ack` set `senderId`, `recipientId`, `epoch`, `sequence`.

- [ ] **Step 6: Run the suites**

Run: `.\gradlew.bat test --tests "com.kiwi.server.MessageServiceIntegrationTest" --tests "com.kiwi.server.WebSocketIntegrationTest" --tests "com.kiwi.server.MessageViewMapperTest" --tests "com.kiwi.server.ws.WsSessionRegistryTest"`
Expected: PASS.

---

### Task 4: Membership lifecycle — add member, epoch bump, owner leave, no invites

**Files:**
- Delete: `src/main/java/com/kiwi/server/invite/` (all files), `src/main/java/com/kiwi/server/dao/GroupInviteCodeDao.java`, `GroupInviteCodeDaoImpl.java`, `src/main/java/com/kiwi/server/model/GroupInviteCode.java`, `src/main/java/com/kiwi/server/dto/InviteResponse.java`, `JoinConversationRequest.java`
- Delete tests: `src/test/java/com/kiwi/server/GroupInviteServiceIntegrationTest.java`, `src/test/java/com/kiwi/server/invite/InviteCodeGeneratorTest.java`
- Create: `db/migration/V3__remove_group_invites.sql`
- Create: `src/main/java/com/kiwi/server/dto/AddMemberRequest.java`
- Modify: `src/main/java/com/kiwi/server/service/ConversationService.java`, `ConversationServiceImpl.java`, `KickResult.java`, `ConversationEventPublisher.java`, `NoopConversationEventPublisher.java`
- Modify: `src/main/java/com/kiwi/server/http/ConversationServlet.java`
- Modify: `src/main/java/com/kiwi/server/dto/KickMemberResponse.java`
- Modify: `src/main/java/com/kiwi/server/ws/WsSessionRegistry.java`, `dto/WsEnvelope.java`
- Modify: `src/main/java/com/kiwi/server/Main.java`
- Test: `ConversationServiceIntegrationTest`, `ConversationHttpIntegrationTest`, `WsSessionRegistryTest`, `SecurityInvariantTest`

**Interfaces:**
- Consumes: `ConversationDao.bumpEpoch`, `ConversationDao.addMember(conversationId, userId, role, historyFloorMsgId)`, `UserDao.findById`, `ConversationDao.findMember`.
- Produces:
  - `ConversationService#ConversationDetails addMember(long callerId, long conversationId, long newMemberId)`.
  - `ConversationService#boolean leave(long callerId, long conversationId)` — `true` when the final leave deleted the group.
  - `KickResult(long conversationId, List<Long> memberIds, long epoch, long removedUserId)`.
  - `ConversationEventPublisher#conversationChanged(long conversationId, Collection<Long> memberIds, String reason, long epoch, Long affectedUserId)` — `affectedUserId` is the added/left/kicked user, `null` for `META`/`CREATED`.
  - `ConversationEventPublisher#conversationRemoved(long conversationId, long userId, String reason, long epoch)`.
  - `ConversationEventPublisher#conversationDeleted(long conversationId, Collection<Long> memberIds)` unchanged.
  - `KickMemberResponse(long conversationId, List<Long> memberIds, long epoch, long removedUserId)`.

- [ ] **Step 1: Write the failing tests**

```java
// ConversationServiceIntegrationTest
@Test void ownerAddsMemberAndBumpsEpoch() {
    // group epoch 0, owner Alice, add Bob
    // -> details.epoch == 1, Bob is a member, Bob.historyFloorMsgId == group.lastMsgId
}
@Test void nonOwnerCannotAddMember() { /* Charlie adds Dave -> ForbiddenException */ }
@Test void addingExistingMemberConflicts() { /* second add of Bob -> ConflictException */ }
@Test void addingUnknownUserIsNotFound() { /* add 999999 -> NotFoundException */ }
@Test void concurrentAddOfSameUserBumpsOnce() {
    // two threads add Bob; exactly one succeeds, the other gets ConflictException, epoch == 1
}
@Test void kickBumpsEpochAndReturnsRemovedUser() { /* epoch 1 -> 2, memberIds exclude Bob */ }
@Test void leaveBumpsEpoch() { /* member leave -> epoch + 1 */ }
@Test void ownerCannotLeaveWhileOthersRemain() { /* ForbiddenException */ }
@Test void lastOwnerLeaveDeletesGroup() {
    // owner alone -> leave returns true, conversation gone, members/messages cascaded
}

// ConversationHttpIntegrationTest
@Test void addMemberEndpointIsOwnerOnly() { /* POST /api/conversations/{id}/members */ }
@Test void inviteEndpointsAreGone() {
    // POST /api/conversations/{id}/invites -> 404
    // POST /api/conversations/join -> 404
}
```

- [ ] **Step 2: Run them and confirm they fail**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ConversationServiceIntegrationTest"`
Expected: FAIL — `addMember` missing / owner leave still rejected unconditionally.

- [ ] **Step 3: Delete the invite subsystem**

Create `db/migration/V3__remove_group_invites.sql` containing only `DROP TABLE IF EXISTS group_invite_codes;`, run `.\gradlew.bat migrate`, and assert in `ConversationServiceIntegrationTest` that `to_regclass('group_invite_codes')` is null.

Remove the package, DAO, DTOs, servlet routes (`invite`, `join`), `Main` wiring and constructor parameters, and the two invite test suites. `ConversationServiceImpl` and `ConversationServlet` constructors lose `GroupInviteCodeDao`/`GroupInviteService`. Membership-change reasons become `MEMBER_ADDED`, `MEMBER_KICKED`, `MEMBER_LEFT`, `META`, `CREATED`.

- [ ] **Step 4: Implement `addMember`**

```java
ConversationDetails addMember(long callerId, long conversationId, long newMemberId)
```

One transaction: lock the conversation, require GROUP, require caller is a member with `isOwner()`, reject `newMemberId == 0` (400), `conversationDao.findMember(conversationId, newMemberId).isPresent()` → `ConflictException("Already a member")`, `userDao.findById(newMemberId)` non-deleted else `NotFoundException`, then `boolean added = addMember(conversationId, newMemberId, ROLE_MEMBER, conversation.getLastMsgId())`. If `added` is false (a concurrent add won the race), throw `ConflictException("Already a member")` **before** bumping. Only when `added` is true call `long epoch = conversationDao.bumpEpoch(conversationId)`. After commit publish `conversationChanged(conversationId, memberIds, "MEMBER_ADDED", epoch, newMemberId)` to **all** members including the new one.

- [ ] **Step 5: Implement leave/kick epoch + auto-delete**

`leave`: in one transaction lock, require GROUP, require membership; if the caller is the owner and `findMemberIds(...).size() > 1` → `ForbiddenException("The owner cannot leave while other members remain")`; if the caller is the owner and the only member → `deleteById` and return `true`; otherwise remove the member, `bumpEpoch`, return `false`. After commit: deleted case publishes `conversationDeleted(conversationId, List.of(callerId))` only (the owner's own socket gets `CONVERSATION_DELETED`); normal case publishes `conversationChanged(conversationId, remainingMembers, "MEMBER_LEFT", epoch, callerId)` and `conversationRemoved(conversationId, callerId, "LEFT", epoch)`.

`kick`: replace the invite-revoke block with `conversationDao.bumpEpoch(conversationId)` and return `KickResult(conversationId, memberIds, epoch, targetUserId)`; publish `conversationChanged(conversationId, result.memberIds(), "MEMBER_KICKED", epoch, targetUserId)` and `conversationRemoved(conversationId, targetUserId, "KICKED", epoch)`.

- [ ] **Step 6: Wire the HTTP route and WS envelopes**

`ConversationServlet`: `POST /api/conversations/{id}/members` with `AddMemberRequest(long userId)` → 200 `ConversationResponse` (now including `epoch`). `KickMemberResponse` becomes `(conversationId, memberIds, epoch, removedUserId)`. `WsEnvelope.changed(...)` and `removed(...)` take and serialize `epoch`; `changed(...)` also serializes `affectedUserId`, and `removed(...)` also sets `userId`. Update every remaining `conversationChanged` caller: `createGroup`/`createDirect` pass epoch `0` and `null` affected user, `updateMeta` passes the current epoch and `null` affected user.

- [ ] **Step 7: Run the suites**

Run: `.\gradlew.bat test --tests "com.kiwi.server.ConversationServiceIntegrationTest" --tests "com.kiwi.server.ConversationHttpIntegrationTest" --tests "com.kiwi.server.ConversationViewMapperTest" --tests "com.kiwi.server.ws.WsSessionRegistryTest"`
Expected: PASS.

- [ ] **Step 8: Drop `invite` from the security scan and run it**

Run: `.\gradlew.bat test --tests "com.kiwi.server.SecurityInvariantTest"`
Expected: PASS with `SCANNED_PACKAGES = {"service","http","dao","delivery","view","ws"}`.

---

### Task 5: Sync stream and history read

**Files:**
- Modify: `src/main/java/com/kiwi/server/service/MessageService.java`, `MessageServiceImpl.java`
- Modify: `src/main/java/com/kiwi/server/http/MessageServlet.java`
- Create: `src/main/java/com/kiwi/server/http/SyncServlet.java`
- Modify: `src/main/java/com/kiwi/server/Main.java`
- Create: `src/test/java/com/kiwi/server/SyncIntegrationTest.java`
- Test: `MessageServiceIntegrationTest`

**Interfaces:**
- Consumes: `MessageDao.findSyncAfter(userId, afterMessageId, limit)`, `MessageDao.findAfter(conversationId, viewerUserId, afterMessageId, limit)`.
- Produces:
  - `MessageService#MessagePage sync(long userId, Long since, int limit)`.
  - `MessageService#MessagePage fetch(long userId, long conversationId, Long since, int limit)` — history read only; `since` defaults to 0, clamped up to `history_floor_msg_id`; no cursor writes.
  - `MessageServlet` uses `MAX_LIMIT = 1000`; `SyncServlet` mapped at `/api/sync`, `GET` only, params `since` and `limit`.

- [ ] **Step 1: Write the failing sync tests**

```java
@Test void syncStreamsAllConversationsInOrder() {
    // Alice: 2 directs + 1 group; Bob sends messages in each
    // sync(since=0) -> all messages ascending by messageId, each with sequence == messageId,
    //                  conversationId, senderId, type, ciphertext, iv, clientMsgId
}
@Test void syncReturnsOnlySenderKeysAddressedToCaller() {
    // Alice->Bob SENDER_KEY, Alice->Charlie SENDER_KEY in one group
    // Bob.sync -> contains Bob's package, never Charlie's
}
@Test void syncRespectsHistoryFloor() {
    // Bob added to a group with existing history -> Bob.sync(since=0) returns only post-join messages
}
@Test void syncHasMoreAndNextCursor() {
    // 3 messages, limit 2 -> 2 items, hasMore true, nextCursor = 2nd id
    // sync(since=nextCursor, limit 2) -> 1 item, hasMore false
}
@Test void syncNeverMovesServerCursor() {
    // sync twice with the same since -> identical result both times
}
@Test void historyReadFiltersForeignSenderKeys() {
    // GET /api/messages/{group}?since=0 as Bob -> contains own package, never Charlie's
}
@Test void limitAbove1000IsRejected() { /* limit=1001 -> ValidationException */ }
```

- [ ] **Step 2: Run and confirm failure**

Run: `.\gradlew.bat test --tests "com.kiwi.server.SyncIntegrationTest"`
Expected: FAIL — `sync` undefined.

- [ ] **Step 3: Implement `MessageServiceImpl.sync` and rewrite `fetch`**

`sync`: validate `since >= 0` (null → 0) and `1 <= limit <= 1000`; query `findSyncAfter(userId, since, limit + 1)`; trim to `limit`; `nextCursor` = last returned `messageId` or `since`; `hasMore` = rows exceeded limit.

`fetch`: validate; `since == null` → 0; then `cursor = Math.max(since, member.getHistoryFloorMsgId())`; call `findAfter(conversationId, userId, cursor, limit + 1)`. Delete `advanceCursor` from the interface and `MessageServlet`'s post-write cursor call.

- [ ] **Step 4: Add the servlet and route**

`SyncServlet` reads `since`/`limit` with the same parsing/validation style as `MessageServlet` (`DEFAULT_LIMIT = 100`, `MAX_LIMIT = 1000`), calls `messageService.sync(userId, since, limit)`, writes `200` `MessagePageResponse`. Register `new SyncServlet(messageService)` at `/api/sync` in `Main`.

- [ ] **Step 5: Run the suites**

Run: `.\gradlew.bat test --tests "com.kiwi.server.SyncIntegrationTest" --tests "com.kiwi.server.MessageServiceIntegrationTest"`
Expected: PASS.

---

### Task 6: Documentation and final verification

**Files:**
- Rewrite: `README.md`, `MVP.md`
- Modify: `docs/group-chat-websocket.md`, `docs/key-bundle-and-file-attachments.md`, `docs/auth/README.md`
- Modify: `docs/rebuild-stage-plan.md` header only (mark historical/superseded — do not delete)
- Modify: `src/test/java/com/kiwi/server/SecurityInvariantTest.java` (only if Task 4 did not already update the package set)

- [ ] **Step 1: Rewrite the contracts**

`MVP.md` and `README.md` must state the new reality: attributed messages with server-derived `senderId`; `SENDER_KEY` routing to `recipient_id` only; `conversations.epoch` and the `epoch ≤ current` rule; owner-adds-member with epoch bump as the only membership entry; owner-leave gate and final-leave auto-delete; `GET /api/sync` with client-managed cursor and limit 1000; register returns 201 with keys stored and a JWT; key bundle = encryption + identity signing public keys; invites removed everywhere; no delivery receipts. Update the security-invariant list (replace "no sender attribution" with "sender attribution is server-derived; content sealed") and the endpoint table.

- [ ] **Step 2: Verify no stale references remain**

Run: `Get-ChildItem -Recurse src,db,docs -Include *.java,*.sql,*.md | Select-String -Pattern "SENDER_KEY_DIST|group_invite|GroupInvite|invites|/join|last_delivered_msg_id|advanceCursor"`
Expected: only historical mentions inside `docs/rebuild-stage-plan.md` and `docs/review-2026-10-28.md` (both marked historical).

- [ ] **Step 3: Run the complete suite**

Run: `.\gradlew.bat test`
Expected: PASS with zero failures. Report the exact test count; DB-backed suites must run (not skip) when `KIWI_TEST_DB_*` is set.

- [ ] **Step 4: Verify the full acceptance list from the spec §7 manually**

Run the server (`.\gradlew.bat run`) against a migrated database and check, with two WebSocket clients and HTTP calls: register→JWT; add member→epoch bump notification to all; epoch≤ accepted / epoch> rejected; sender-key delivered only to its recipient; sync stream client-cursor behaviour; final-leave deletion. Record the results in `docs/group-chat-websocket.md` under a verification section.

---

## Self-Review Notes

- Spec coverage: D1 (in-place, V2 migration — Task 1), D2 (attribution — Tasks 1, 3), D3 (recipient routing — Tasks 1, 3, 5), D4 (epoch — Tasks 1, 3), D5 (membership/invites/owner-leave — Task 4, with the invite table dropped by V3 there), D6 (sync — Task 5), D7 (keys/register — Task 2), D8 (kept features untouched), D9 (no receipts — nothing implemented), D10 (transports — Task 3/5 keep WS+HTTP). Docs and invariants — Task 6.
- `sequence` is always `messageId`; no column is added, so no task can drift from that definition.
- The conversation event publisher signature changes in Task 4 are the only cross-task interface change after Task 3; `WsEnvelope` is touched in both Tasks 3 and 4 for different fields, in the order the compiler requires.
- Gap fixes folded in after review: V2 resets users with `TRUNCATE ... CASCADE` (otherwise dropped key bundles leave unusable accounts and stale `last_msg_id`); `addMember` checks the DAO's boolean before bumping so concurrent adds bump once; `conversationChanged` carries `affectedUserId` for `MEMBER_ADDED`; registration validates keys and revokes the new session if JWT issuance fails; the final owner leave notifies only the leaving owner with `CONVERSATION_DELETED`.
