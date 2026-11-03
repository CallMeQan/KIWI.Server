# Group Chat Invite Codes — Design

Date: 2026-11-03
Status: approved
Scope: KIWI server group membership

## 1. Why

Group owners currently have exactly one way to add a member: look up a user id
and call `POST /api/conversations/{id}/members`. That requires knowing the
person's account in advance.

This change adds an owner-issued invite code so a user can join a group
themselves. Owner-initiated adds remain available. The code is a shareable
secret: the owner sends it out-of-band, and any authenticated user who presents
it before it expires joins the group.

This deliberately reverses the `V3` decision recorded in
`docs/superpowers/specs/2026-11-01-kiwi-expected-flow-rebuild-design.md`
(decision D5a), which removed invite codes. Invite-based joins and
owner-added members now coexist.

## 2. Goals

- An owner can mint one invite code for a group.
- The owner chooses the lifetime, with a default of 24 hours.
- The owner can revoke the code before it expires.
- Any authenticated user can join the conversation with a valid code, any
  number of times while the code is valid.
- Joining behaves like any other membership addition: history starts at the
  current message boundary, the conversation epoch bumps once, and every member
  receives a realtime notification.
- The raw code is never stored or logged.

## 3. Non-goals

- Multiple simultaneous codes per group.
- Per-code usage limits, usage counts, or usage history.
- An endpoint that returns an existing raw code again. Minting a new code is the
  only way to rotate.
- A status/list endpoint for invites. The mint response is the only read of an
  invite.
- Invites for direct conversations.
- Invite links, email delivery, QR codes, or deep-link formats.
- Rate limiting join attempts. Recorded here as a known gap, not built here.
- Ban lists or any other way to keep a kicked user out after the owner shares a
  new code.
- Changes to leave, delete, metadata, messages, sync, or owner-add rules. Kick's
  membership behavior is unchanged, but kick now also revokes the active code
  (D15).

## 4. Decisions

| # | Decision |
|---|---|
| D1 | One active code per group. Minting a new code revokes the previous one in the same transaction. |
| D2 | Owner-only mint and revoke. Non-owner members get `403`; non-members get `403`; direct conversations get `400`. |
| D3 | The code is 12 Crockford Base32 characters (no `I`, `L`, `O`, `U`). Input is normalized by uppercasing and stripping hyphens/whitespace. |
| D4 | Only the lowercase SHA-256 hex digest is stored. The raw code appears only in the mint response, with `Cache-Control: no-store`. |
| D5 | Lifetime is expressed in minutes, matching project config conventions. Default `1440` (24 hours). Allowed range `1..43200` (1 minute to 30 days). Invalid values return `400`. |
| D6 | Codes are unlimited-use until expiry or revocation. |
| D7 | Revoking is idempotent: `200` even when no unrevoked code exists. |
| D8 | Redeeming a code while already a member is idempotent: `200` with the conversation, no epoch bump, no notification. This holds even when that code has since expired or been revoked, because the caller already has access to the conversation. |
| D9 | For callers who are not already members, unknown, expired, and revoked codes all return the same `404 Invite not found`. |
| D10 | Invalid code shape returns `400` before any lookup. |
| D11 | Mint and revoke publish no WebSocket event. Membership only changes on join. |
| D12 | A successful join publishes `CONVERSATION_CHANGED` with reason `MEMBER_JOINED`, the new epoch, and `affectedUserId = caller`. |
| D13 | The owner-add endpoint and its `MEMBER_ADDED` reason are unchanged. |
| D14 | No raw code, code hash, or derived secret is logged. Logs may contain conversation id, invite id, and user id. |
| D15 | A successful kick revokes the group's active code in the same transaction. No WebSocket event and no kick response change. This closes the obvious kicked-user-rejoin path, but it is not a ban list: a kicked user who receives a newly minted code can join again. |

## 5. Data model

`V3__remove_group_invites.sql` has already been applied and must not be edited.
Add a new forward-only migration.

### `V4__restore_group_invites.sql`

Recreates `group_invite_codes`:

| Column | Type | Notes |
|---|---|---|
| `invite_id` | identity primary key | |
| `conversation_id` | FK `conversations`, `ON DELETE CASCADE` | |
| `code_hash` | `TEXT NOT NULL` | unique, lowercase SHA-256 hex |
| `created_by` | FK `users`, `ON DELETE CASCADE` | owner who minted |
| `created_at` | `TIMESTAMPTZ NOT NULL DEFAULT now()` | |
| `expires_at` | `TIMESTAMPTZ NOT NULL` | must be after `created_at` |
| `revoked_at` | `TIMESTAMPTZ NULL` | non-null means revoked |

Constraints and indexes:

- `UNIQUE (code_hash)`;
- `CHECK (expires_at > created_at)`;
- `CHECK (revoked_at IS NULL OR revoked_at >= created_at)`;
- `CHECK (code_hash ~ '^[0-9a-f]{64}$')`;
- partial unique index on `(conversation_id) WHERE revoked_at IS NULL`, which
  enforces one active row per group;
- non-unique index on `(conversation_id)`.

An expired-but-unrevoked row still occupies the partial unique index. Mint
revokes every unrevoked row for the conversation before inserting, so this is
safe. `V4` also restores the table/column comments from `V1`, updated to say
join is epoch-aware.

`V4` is destructive only in the sense that it recreates an empty table; no user
data exists in it because `V3` dropped the old one. Fresh databases run
`V1 -> V2 -> V3 -> V4`; existing databases run only `V4`.

## 6. API

All routes require a bearer token and use the normal `ApiResponse` envelope.

### Mint invite

`POST /api/conversations/{id}/invites`

Request:

```json
{"expiresInMinutes": 1440}
```

- Body and `expiresInMinutes` are optional. An empty body, missing field, or
  `null` means `1440`.
- `expiresInMinutes` must be an integer in `1..43200`.
- Group only, owner only.

Response `201`:

```json
{
  "inviteId": 3,
  "conversationId": 12,
  "code": "7Q4M2X9TAB3C",
  "expiresAt": "2026-11-03T12:00:00Z"
}
```

Header: `Cache-Control: no-store`.

Rules:

- Lock the conversation row.
- Require `GROUP`.
- Require the caller is a member with role `OWNER`.
- In the same transaction: update every `revoked_at IS NULL` row for this
  conversation to `now()`, then insert the new code.
- Compute `expiresAt` from the service clock plus the requested minutes.
- Return the raw code exactly once.

Errors: `400` direct conversation or invalid lifetime, `403` non-member or
non-owner, `404` missing conversation.

### Revoke invite

`DELETE /api/conversations/{id}/invites`

Response `200`:

```json
{"conversationId": 12, "revoked": true}
```

Rules:

- Lock the conversation row.
- Require `GROUP`, caller is a member, and caller is `OWNER`.
- Set `revoked_at = now()` on all unrevoked rows for the conversation.
- Idempotent: no active code still returns `200`.
- No WebSocket event.

Errors: `400` direct conversation, `403` non-member or non-owner, `404` missing
conversation.

### Join with a code

`POST /api/conversations/join`

Request:

```json
{"code": "7Q4M2X9TAB3C"}
```

Response `200`: the normal conversation object with the caller in `memberIds`
and `myRole: "MEMBER"`.

Algorithm:

1. Normalize the code. A blank value or a value that is not exactly 12 valid
   alphabet characters after normalization returns `400 Invite code is invalid`.
2. Hash the normalized code with SHA-256.
3. Find the invite row by hash, including revoked/expired rows, to learn its
   `conversation_id`. No row means `404 Invite not found`.
4. Lock the conversation row. Missing conversation means `404`.
5. Require `GROUP`; otherwise `400`.
6. If the caller is already a member, return the conversation details. No epoch
   bump and no event.
7. Re-check that the invite is active (`revoked_at IS NULL AND expires_at > now()`)
   after the lock. A race with mint/revoke must not let a stale lookup join.
8. Insert the membership row with `role = MEMBER` and
   `history_floor_msg_id = conversations.last_msg_id`.
9. Bump the conversation epoch by exactly 1.
10. Return details containing the new epoch and roster.

After commit, publish `CONVERSATION_CHANGED` to all members (including the new
one) with reason `MEMBER_JOINED`, the new epoch, and `affectedUserId = caller`.

Errors: `400` invalid code, direct conversation, `404` unknown/expired/revoked
code or missing conversation. Existing members are the D8 exception: a known
code in any state still returns their conversation.

### Kick interaction

The existing `DELETE /api/conversations/{id}/members/{userId}` flow gains one
step: after the target is confirmed as a removable member and before commit,
revoke every unrevoked invite row for the conversation. This happens in the
same transaction as the member removal and epoch bump.

- No response field is added.
- No WebSocket event is published for the revocation.
- A kicked user retrying the old code gets `404` (they are no longer a member).
- If a join and a kick race, both lock the conversation row: a join that commits
  first adds the user and is then kicked; a kick that commits first revokes the
  code and the join gets `404`.

Race notes:

- Mint, revoke, and join all lock the conversation row before mutating invite
  or membership state. That serializes the one-active-code invariant and the
  join/revoke race.
- Two concurrent joins by the same user produce one insert and one idempotent
  response. The second waits on the conversation lock, then sees the membership.
- Two concurrent joins by different users each add one member and bump the epoch
  once. They serialize on the conversation lock.
- Two concurrent mints serialize; the later mint revokes the earlier code.

## 7. Code generation and storage

Reuse the deleted `InviteCodeGenerator` from git commit `e7289a4`, in package
`com.kiwi.server.invite`:

- `SecureRandom`;
- 12 characters from `0123456789ABCDEFGHJKMNPQRSTVWXYZ`;
- `normalize(raw)` uppercases and removes `-` and whitespace;
- `hasValidShape(normalized)` checks length 12 and alphabet membership;
- `hash(normalized)` is SHA-256 UTF-8, lowercase hex.

The 12-character alphabet gives 60 bits of entropy. The generator owns the only
`MessageDigest` use for invites; `SecurityInvariantTest` already allowlists
`InviteCodeGenerator.java`.

Do not add collision retry logic. A 60-bit collision is negligible for this
project, and the `UNIQUE (code_hash)` constraint remains the backstop.

## 8. Server structure

New/changed pieces:

- `db/migration/V4__restore_group_invites.sql` — recreate table and indexes.
- `model/GroupInviteCode.java` — invite row model (hash only, never raw code).
- `dao/GroupInviteCodeDao.java` + `Impl`:
  - `insert(conversationId, codeHash, createdBy, expiresAt)`;
  - `findByHash(codeHash)` — any state, used to resolve the conversation;
  - `findActiveByHash(codeHash)` — `revoked_at IS NULL AND expires_at > now()`;
  - `revokeActiveByConversation(conversationId)`.
- `invite/InviteCodeGenerator.java`.
- `invite/GroupInviteService.java` + `Impl` with `mint`, `revoke`, `join`.
- `invite/IssuedInvite.java` record: `inviteId`, `code`, `expiresAt`.
- `dto/CreateInviteRequest.java` (nullable `Long expiresInMinutes`).
- `dto/InviteResponse.java` (`inviteId`, `conversationId`, `code`, `expiresAt`).
- `dto/RevokeInviteResponse.java` (`conversationId`, `revoked`).
- `dto/JoinConversationRequest.java` (`code`).
- `service/ConversationServiceImpl.java` — inject `GroupInviteCodeDao` and call
  `revokeActiveByConversation` inside the existing kick transaction.
- `http/ConversationServlet.java` — add `join` and `invites` routes and the
  service dependency.
- `Main.java` — construct `GroupInviteCodeDaoImpl`, `GroupInviteServiceImpl`,
  pass the service to `ConversationServlet`, and pass the invite DAO to
  `ConversationServiceImpl`.
- `config/AppConfig.java` — `DEFAULT_INVITE_TTL_MIN = 1440`,
  `MAX_INVITE_TTL_MIN = 43200`.

Layering stays as today: servlet -> service interface -> DAO interface ->
PostgreSQL. `GroupInviteServiceImpl` uses `Database.inTransaction`,
`ConversationDao.lockConversation`, and `ConversationDao.bumpEpoch`.

`ConversationDetails`/`ConversationViewMapper` need no shape change; join
returns the existing conversation object.

## 9. Security

- The raw code is a bearer secret. Store only its SHA-256 hash; return the raw
  code only in the `201` mint response; never log it.
- Owner checks are server-side, based on the authenticated JWT user id.
- Join requires an authenticated user; no anonymous redemption.
- For non-members, expired and revoked codes are indistinguishable from unknown
  codes (`404`).
- The code does not bypass the history floor: `history_floor_msg_id` is set to
  the current `last_msg_id`, so a joiner cannot read pre-join ciphertext.
- The code does not bypass epoch rules: join bumps the epoch like owner-add.
- Revocation cuts off future joins immediately because the active check runs
  after the conversation lock. Kick uses the same revocation path, so a kicked
  member cannot immediately rejoin with the code they already know.
- There is no ban list. After a kick, a new code shared with the wrong person
  still admits them.
- Mint/revoke responses are not pushed over WebSocket, so the code never
  reaches other members' sockets.
- Existing blind-relay invariant is unchanged: the server still never reads
  message content or key material.

## 10. Docs and tests

### Docs to update

- `README.md` — route table, invite rules, migration list.
- `MVP.md` — invite endpoint summary and security invariant wording.
- `expected_flow.md` — add the invite join path alongside owner add.
- `docs/database.md` — `group_invite_codes` section and `V4` migration history.
- `docs/api/conversations.md` — mint/revoke/join routes, errors, event reason.
- `docs/websocket.md` — add `MEMBER_JOINED`.
- `docs/features/README.md` — feature/event table.
- `docs/security.md` — invite-code secret handling.
- `src/main/resources/schema.sql` — migration list note.
- Historical specs/plans under `docs/superpowers/` are not rewritten. The new
  spec records that it supersedes the earlier "invites removed" decision.

### Tests

- `InviteCodeGeneratorTest`: shape, normalization, alphabet, known SHA-256.
- `GroupInviteServiceIntegrationTest`:
  - owner mint; response expiry approximately now + TTL;
  - default lifetime is 24h; custom lifetime honored;
  - invalid lifetime (`0`, negative, `> 43200`) rejected;
  - non-owner mint/revoke `403`; direct conversation `400`;
  - one active code: second mint invalidates the first;
  - revoke invalidates the code; revoke is idempotent;
  - expired code rejected (set `expires_at` in the past through SQL);
  - join inserts membership with `history_floor_msg_id = lastMsgId`, bumps epoch
    once, and emits `MEMBER_JOINED` to every member;
  - code works repeatedly for different users;
  - already-member join is idempotent with no epoch bump/event;
  - concurrent joins serialize correctly;
  - kick revokes the active code; the kicked user's old code returns `404`;
  - owner-add still works and still emits `MEMBER_ADDED`.
- `ConversationHttpIntegrationTest` (or a new invite HTTP suite): status codes,
  response shapes, `Cache-Control: no-store`, auth requirement, malformed code.
- Migration test/schema assertion: `group_invite_codes` exists after `V4` with
  one-active index.
- `SecurityInvariantTest`: unchanged and still passing; no new content-crypto
  imports outside the allowlisted generator.

## 11. Acceptance

1. An owner mints a code and receives it once with an expiry.
2. A second mint revokes the first code; only the newest code joins.
3. A non-owner cannot mint or revoke.
4. A custom lifetime is honored; the default is 24 hours; out-of-range values
   are rejected.
5. A valid code joins any authenticated user, repeatedly, until expiry or
   revocation.
6. A join sets the history floor to the current `lastMsgId`, bumps epoch once,
   and notifies every member with `MEMBER_JOINED`.
7. An expired or revoked code returns `404` and adds nobody.
8. Redeeming a code while already a member returns the conversation without
   bumping the epoch.
9. Owner add-by-userId still works unchanged.
10. Kicking a member revokes the active code; the kicked user cannot rejoin with
    that code.
11. Raw codes and hashes never appear in logs, WebSocket events, or non-mint
    responses.
12. All existing tests plus the new invite tests pass, and migrations apply on
    a fresh database and on a database already at `V3`.

## 12. Left to the builder

- Exact SQL formatting and comment text in `V4`.
- Exact class names/DTO field ordering within the structure above.
- Which existing test suite hosts HTTP cases versus a new suite.
- Whether to expose TTL constants through `AppConfig` getters or keep them as
  static constants used by `GroupInviteServiceImpl`.
- Error message wording consistent with existing servlet exceptions.
