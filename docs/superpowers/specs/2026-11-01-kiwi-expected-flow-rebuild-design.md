# Design — Rebuild KIWI server to implement `expected_flow.md`

**Date:** 2026-11-01
**Status:** Approved by the user ("go with all recommendations"; final-leave auto-delete confirmed). Plan: `docs/superpowers/plans/2026-11-01-kiwi-expected-flow-rebuild.md`.
**Priority order of authority:** `expected_flow.md` > this document > `MVP.md` / `README.md` / `docs/*` (all rewritten by the rebuild).
**Project constraint:** do not use git in any rebuild operation unless user say so.

---

## 1. Intent and why

KIWI is the server half of a university E2EE messaging project ("OOP with Java"). The current codebase was built as a **sealed-sender blind relay**: no sender on messages, invite codes instead of member adds, no epochs, per-conversation fetch with a server-advanced cursor.

`expected_flow.md` describes a different, explicit model — Signal-style **Sender Keys with attributes**:

- messages carry a server-derived sender id and a group **epoch**,
- sender-key packages are addressed to a single **recipient_id** and routed only to that recipient,
- one **global sync endpoint** with a client-managed cursor (limit 1000),
- owner adds members by userId; a membership change **bumps the epoch**, which drives clients to re-key,
- registration stores the user's **two public keys** in the same transaction and returns the **JWT**,
- key bundles are **public encryption key + public identity signing key** (two RSA keypairs per user).

The rebuild makes the server **implement `expected_flow.md` exactly**, on top of the parts of the current system that already comply.

## 2. Goals, non-goals, anti-goals

**Goals**

1. Every numbered step of `expected_flow.md` that is server-side work is implemented and testable.
2. The existing stack, MVC structure, OOP-evidence patterns (interface + Impl, polymorphic `Conversation`, composition root in `Main`) survive — the rebuild should not make them worse.
3. The server still performs **no content cryptography**: ciphertext, IV, and inner package signatures stay opaque. Only JWT HMAC and SHA-256 token hashing remain allowed.
4. Tests remain the verification story: existing suites are updated or deleted alongside their features; every behavioral change gets coverage.
5. Docs reflect reality after the rebuild: README, MVP.md, feature docs; the dated review doc and old stage plan are marked historical.

**Non-goals (unchanged out-of-scope)**

- Client-side crypto (X3DH, Sender Keys, key verification UI), push notifications, presence, typing, read receipts, multi-device, rate limiting, CORS, cleanup scheduler, CI.

**Anti-goals (would make this a failure even if it compiles)**

- Serving or parsing any message content on the server (incl. sender-key package inner fields).
- Breaking the verbatim storage invariant on `ciphertext` / `iv` / `encrypted_meta`.
- Losing the race-safety guarantees that already exist (direct-pair uniqueness, dedup insert-or-return).
- Introducing half-states where multiple valid designs coexist (e.g. invites kept *and* member-add added).
- Cursor semantics that move server-side before the client has durably saved (that was the old bug shape; the expected flow explicitly forbids it).

## 3. Constraints

| Constraint           | Detail                                                                                                                                                                                                        |
|----------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Stack                | Java 21, Gradle (Groovy), Jetty 12 ee10 + native WebSocket, Gson, jjwt HS256, PostgreSQL, plain JDBC (`PreparedStatement`, no ORM — course rule), BCrypt, SLF4J/Logback                                       |
| Security             | No `Cipher`/`Signature` in `service`, `http`, `dao`, `ws`, `delivery`, `view` — `SecurityInvariantTest` keeps scanning (drops `invite` after removal); JWT HMAC + SHA-256 of tokens are the only allowed uses |
| Identity of the flow | `expected_flow.md` wording wins over convenience; where it is silent, the current conventions win (envelope `{"success","message","data"}`, status codes, validation style)                                   |
| Data                 | Dev-only databases; **destructive migrations are acceptable** (fresh tables, empty history). No production data exists; test DBs create/delete their own rows                                                 |
| Interfaces           | Every DAO/service stays interface + Impl; `Main` remains the only composition root                                                                                                                            |
| Crypto shape         | Per user: one RSA keypair for encryption (RSA-OAEP SHA-256 on the client), one for identity signing (RSA-PSS SHA-256 on the client). Bearer JWT for HTTP, token query param for WS upgrade                    |

## 4. Decided (user-confirmed decisions, in conversation order)

- **D1 In-place rebuild.** Keep Jetty 12/Postgres/MVC skeleton, auth core, direct-conversation mechanics, send mechanics. Replace: key bundle shape, message metadata, membership lifecycle, sync/cursor design. New migrations under `db/migration/` (V2…); never edit applied files. Note: because the schema migrator checksums applied files and DB changes are destructive-acceptable (see constraints), existing dev data may be reset by migrations; this is documented as intended.
- **D2 Attributed messages.** Messages store `sender_id`, server-derived from the JWT (never from the request). Sync output and WS push include sender info. MVP.md invariant "no sender attribution" is replaced by "sender attribution is server-derived; content stays sealed".
- **D3 Recipient-bound sender_key.** Messages gain nullable `recipient_id`. Messages with type `SENDER_KEY` must carry it; delivery (WS push and sync filtering) goes **only** to that user; the group is never fanned out. Regular messages and `FILE_KEY` have `recipient_id = NULL`.
- **D4 Epoch mechanics.** `conversations.epoch BIGINT NOT NULL DEFAULT 0`. Bumped by exactly 1 in the **same transaction** as member add / kick / leave. Message rows carry the client-supplied `epoch` for group conversations (required, non-negative); the server accepts a message when `epoch ≤ conversations.epoch` and rejects a future epoch (HTTP 409, WS `ERROR`). Direct messages ignore epoch (column stays NULL). Changed-conversation WS notifications carry the new epoch.
- **D5 Membership lifecycle.** (a) **Invite codes deleted entirely** — `invite/` package, `group_invite_codes` table, mint/revoke/join endpoints, related tests and doc sections. (b) New **owner-only** `POST /api/conversations/{id}/members` body `{userId}`: authenticate → owner check → member-not-already-present (409 otherwise) → one transaction: insert member with `history_floor_msg_id = conversations.last_msg_id` **and bump epoch** → WS notify **all members including the new one** (event carries new epoch + the added user id). Same-userId add by a non-owner → 403; new member doesn't exist / soft-deleted → 404. (c) Leave rule: the owner **may leave only when no other member remains**; non-owner members can leave freely as today. **A final leave (last member = the owner) auto-deletes the group** — same transaction removes the member row and hard-deletes the conversation (cascading members/messages), and the server emits `CONVERSATION_DELETED` (to the leaving owner's socket) instead of `LEFT`; no epoch bump is needed since the conversation ceases to exist. Outside the final-leave case, kick/leave bump the epoch exactly once. (d) Kick stays owner-only, deletes the member row and bumps the epoch in the same transaction; notification to everyone including the removed member.
- **D6 Sync endpoint.** New `GET /api/sync?since=&limit=`:
  - one ordered stream over **every conversation the caller is a member of** (direct and group), ordered ascending by global message id;
  - includes regular messages and `FILE_KEY` messages of member conversations, plus `SENDER_KEY` messages **only where `recipient_id = caller`**; a member never receives someone else's key package from the stream;
  - group messages below the caller's `history_floor_msg_id` (that conversation) are not returned;
  - `since` = last message_id the client durably processed (exclusive), clamped to ≥ 0, **server never advances any cursor**;
  - `limit` default 100, maximum **1000**; response is the existing page shape `{messages[], nextCursor, hasMore}` where `nextCursor = max(sequence)`, `hasMore = more available above limit`;
  - per-item payload: `messageId, sequence, conversationId, senderId, type, recipientId?, epoch?, ciphertext, iv, clientMsgId, createdAt`.
  - The per-conversation `GET /api/messages/{conversationId}?since=&limit=` stays as a history read (since-default 0, floor-clamped, never moves anything), with `limit` max raised to 1000.
  - `conversation_members.last_delivered_msg_id` is retired (dropped); `history_floor_msg_id` stays.
- **D7 Keys & register.**
  - Registration request gains `encryptionPublicKey` + `identitySigningPublicKey` (opaque, length-validated like today). One transaction: insert user + empty profile + key-bundle row (all-or-nothing; duplicate username → 409 as today).
  - Register responds **201** `{userId, username, token, expiresAt}` under the standard envelope — an access JWT is issued at registration, matching expected flow step 5. Login then behaves as today (revokes older sessions; one active session per user stays: a re-login also closes the old socket).
  - `key_bundles` reshaped to exactly two opaque columns: `encryption_public_key`, `identity_signing_public_key` (+ `updated_at`). Old columns and their data are voided by migration; users re-register. Upsert remains.
  - `PUT /api/keys/bundle` kept for re-upload/rotation; `GET /api/keys/bundle/{userId}` (+ `/api/keys/{userId}` alias) untouched, still returns both keys unverified (verification is a client-side mechanism).
- **D8 Out-of-flow features kept as-is:** encrypted file attachments + single-use delivery tokens (+ `FILE_KEY` message type), profiles, `GET /api/auth/me`, `GET /api/health`, owner-only `PUT meta`, `GET /api/conversations`(+/{id}) list. Direct/messages/files do not change their existing semantics beyond what D2/D3/D6 state.
- **D9 No delivery receipts.** Recipient→server delivery acknowledgments and "delivered status" tracking are not implemented; the client-managed sync cursor covers offline recovery.
- **D10 Transport conventions kept:** WS auth via `?token=` (validated at upgrade; 1008 on failure; per-message re-check), dual send paths (WS `MESSAGE` and `POST /api/messages`) both through `MessageService`, `PING/PONG`, persist-before-push, push best-effort.

**Builder's-call addenda** (settled by the design, flagged as its call in the plan):

- Message types rename to `TEXT`, `SENDER_KEY`, `FILE_KEY` (was `SENDER_KEY_DIST`).
- Dedup index: unique `(conversation_id, sender_id, COALESCE(recipient_id, 0), client_msg_id)` — keeps Bob able to send different packages to different recipients under one `clientMsgId`, while retrying the same package returns the original id + sequence with `duplicate: true` and **no re-push** (retry returns original, exactly as expected flow prescribes).
- WS envelopes gain `senderId`, `epoch`, `recipientId` (server-stamped; client-supplied values of these fields in `MESSAGE` are ignored/overridden — sender always comes from the session).
- `SENDER_KEY` send with `recipient_id` that is not an active member of that conversation → 403; `recipient = sender` → 400.
- Register response shape and login's token-expiry field kept consistent (`LoginResult` carries `expiresAt` already).
- `ConversationResponse` and conversation-detail responses gain `epoch` (clients need current epoch + roster after an offline bump).
- History reads (`GET /api/messages/{conversationId}`) apply the same recipient filter as sync: `SENDER_KEY` rows addressed to other users are never returned by any read surface (packages arrive via WS or sync; the history read neither hides own packages nor leaks foreign ones).
- `sequence` is defined: it equals the global `message_id` (no separate column; both fields are returned with the same value so clients treat `sequence` as the cursor domain).
- Epoch rule is uniform by **conversation type**, not message type: every group message (`TEXT`, `FILE_KEY`, `SENDER_KEY`) requires a valid `epoch ≤ conversations.epoch`; direct messages ignore/never carry epoch.
- Strict-request validation (matches the current "reject cross-type misuse" style): `TEXT`/`FILE_KEY` carrying `recipientId` → 400; `SENDER_KEY` on a DIRECT conversation → 400; `SENDER_KEY` without `recipientId` → 400.

## 5. Contract deltas (summary the plan implements)

**Schema (new migrations; destructive re-creates allowed):**

- `conversations`: + `epoch BIGINT NOT NULL DEFAULT 0`.
- `messages` rebuilt: + `sender_id NOT NULL` (FK users), `recipient_id NULL` (FK users), `epoch NULL`, `msg_type CHECK ('TEXT','SENDER_KEY','FILE_KEY')`; dedup index per addendum; `history` ordering still by `message_id` (identity); per-conv index stays.
- `conversation_members`: drop `last_delivered_msg_id`; keep `history_floor_msg_id`.
- `key_bundles`: rebuild with the two public-key columns.
- `group_invite_codes`: dropped.
- `users`, `profiles`, `auth_sessions`, `delivery_tokens`, `file_attachments`: unchanged.

**HTTP API changes:**

| Change    | Endpoint                                                                                                                                    |
|-----------|---------------------------------------------------------------------------------------------------------------------------------------------|
| Fixed     | `POST /api/auth/register` (+ keys, returns 201 + token)                                                                                     |
| Removed   | `POST/DELETE /api/conversations/{id}/invites`, `POST /api/conversations/join`                                                               |
| Added     | `POST /api/conversations/{id}/members` (owner-only, epoch bump)                                                                             |
| Added     | `GET /api/sync?since=&limit=` (max 1000, client cursor)                                                                                     |
| Changed   | `GET /api/messages/{id}` (history read, limit max 1000, no cursor movement), both send paths (sender/epoch/recipient metadata in envelopes) |
| Unchanged | auth login/logout/me, keys upload+fetch, direct/group create, leave/kick/delete group, meta, files, health                                  |

**WebSocket changes:**

- `MESSAGE` push includes `senderId`, `epoch`, `recipientId`, `type`, `sequence`; `SENDER_KEY` delivered only to the recipient's sockets.
- `ACK` unchanged in meaning (clientMsgId → messageId, `duplicate` flag) plus `sequence`.
- `CONVERSATION_CHANGED` / `CONVERSATION_REMOVED` carry `epoch` and the affected user id (`MEMBER_ADDED` / `MEMBER_KICKED` / `MEMBER_LEFT` as today, minus invite reasons).

**Server-behavior rules (expectation set for tests):**

1. Sender id always from the authenticated session; request-supplied sender ignored.
2. Epoch rule: group message accepted iff `0 ≤ epoch ≤ conversations.epoch` at insert time (else 409); direct messages recorded with NULL epoch.
3. `SENDER_KEY` routing: stored tagged with `recipient_id`; WS push only to that user; sync returns only addressed-to-me packages; dedup per addendum scope.
4. Sync: single stream over all memberships, floor-clamped per conversation, cursor strictly client-managed; second pull with `since = nextCursor` returns the remainder (`hasMore` handling).
5. Member add: owner-only, same-transaction member-insert + epoch bump, notification to everyone including the new member; concurrent double-add → single success (409 for the loser), epoch bumped once.
6. Owner-leave gate: leaving owner succeeds only when they are the last member, and that final leave **auto-deletes the group** (hard delete + cascade, `CONVERSATION_DELETED` push, no epoch bump — see D5c); kick/leave outside the final case bump the epoch exactly once each.
7. Verbatim storage unchanged for ciphertext/iv/meta; all payloads validated only for shape/length/limits (ciphertext ≤ 1,000,000 chars; iv/send limits kept).
8. Invites absent everywhere (endpoints, table, tests, docs); kick no longer touches invite state.

## 6. Left to the builder

- Exact migration files (numbers, statement order, drop vs re-create choices) given the destructive-OK constraint and checksum immutability of applied files.
- DAO SQL and service orchestration details within the rules above, preserving the current transaction style (`Database.inTransaction`, explicit row locks).
- Test strategy per subsystem: which existing suites transform vs are replaced; new integration suites for epoch, add-member, sync (including 1000-limit and stream-filtering cases), sender-key routing (targeted WS delivery), register-with-keys-JWT.
- README / MVP.md / feature-doc rewrites, including the updated security-invariant list and the removal of the old stage plan's authority.
- Any WS payload size limit (current 1 MB) interplay with larger envelopes.

## 7. Acceptance verification (shape, per existing suite culture)

Live-PostgreSQL integration tests prove: register→JWT round-trip; key bundle shape; add-member lifecycle (owner-only, epoch bump, notification to all incl. new member); epoch rule (accept ≤, reject >); sender-key targeted delivery + sync filtering (recipient-only, never whole group); sync single-stream + client cursor + limit ≤ 1000 + `hasMore`; dedup retry returns original id/sequence with no duplicate insert and no re-push; direct conversation race-safety re-proven; owner-leave gate and final-leave auto-deletion (member rows, messages, conversation gone; `CONVERSATION_DELETED` emitted); ciphertext round-trip verbatim; `SecurityInvariantTest` passes with the new package set.
