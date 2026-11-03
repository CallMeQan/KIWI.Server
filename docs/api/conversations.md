# Conversation API

Routes: `/api/conversations/*`. All require a bearer token.

## Conversation object

```json
{
  "conversationId": 12,
  "type": "GROUP",
  "encryptedMeta": "<opaque metadata>",
  "createdAt": "2026-11-02T03:52:13Z",
  "memberIds": [1, 4, 9],
  "myRole": "OWNER",
  "epoch": 3,
  "lastMsgId": 87
}
```

- `type` is `DIRECT` or `GROUP`.
- `encryptedMeta` is `null` for direct conversations and opaque for groups.
- `memberIds` is the current roster.
- `myRole` is `OWNER` or `MEMBER`. Direct conversations have no owner.
- `epoch` starts at `0` and bumps on membership changes.
- `lastMsgId` is the highest committed message ID.

## Create or reopen direct conversation

`POST /api/conversations/direct`

Request:

```json
{"peerId": 2}
```

Response `200`: the conversation object with `type: "DIRECT"`, ordered
`memberIds`, `myRole: "MEMBER"`, and `encryptedMeta: null`.

Behavior:

- Idempotent and race-safe. Concurrent calls for the same pair return one row.
- The pair is stored as `(min(userId, peerId), max(userId, peerId))`.
- Self conversation is rejected with `400`.
- Unknown or soft-deleted peer returns `404`.
- A `CONVERSATION_CHANGED` event with reason `CREATED` is published for the
  returned conversation, including on reopen.

## Create group

`POST /api/conversations/group`

Request:

```json
{"encryptedMeta": "<opaque metadata>"}
```

Response `201`: the conversation object with `type: "GROUP"`, the caller as the
only `OWNER`, one member ID, epoch `0`, and `lastMsgId: 0`.

Rules:

- `encryptedMeta` is required, non-blank, and at most 1,000,000 characters.
- The creator is the only initial member. Add others through the member endpoint.
- A `CONVERSATION_CHANGED` event with reason `CREATED` is published.

## List conversations

`GET /api/conversations`

Response `200`: an array of conversation objects for every membership. Ordering
is by `lastMsgId` descending, then creation time.

## Read one conversation

`GET /api/conversations/{id}`

Response `200`: the conversation object.

Errors: `400` invalid ID, `403` caller is not a member, `404` missing
conversation.

## Replace group metadata

`PUT /api/conversations/{id}/meta`

Request:

```json
{"encryptedMeta": "<replacement opaque metadata>"}
```

Response `200`: the updated conversation object.

Rules:

- Group only; direct conversations return `400`.
- Owner only; other members get `403`.
- Metadata is required, non-blank, and at most 1,000,000 characters.
- The value is stored verbatim.
- A `CONVERSATION_CHANGED` event with reason `META` is published to all members.

## Add member

`POST /api/conversations/{id}/members`

Request:

```json
{"userId": 7}
```

Response `200`: the updated conversation object.

Rules:

- Group only.
- Owner only. Non-owners get `403`.
- The target must exist and not be soft-deleted; otherwise `404`.
- An existing member returns `409`.
- The new member's `historyFloorMsgId` is set to the conversation's current
  `lastMsgId`, so they cannot fetch pre-join messages.
- Membership insert and epoch bump happen in one transaction. A concurrent
  double-add produces one success and one `409`, with one epoch bump.
- A `CONVERSATION_CHANGED` event with reason `MEMBER_ADDED`, the new epoch, and
  `affectedUserId` is sent to every member including the new one.

## Mint invite code

`POST /api/conversations/{id}/invites`

Request (optional):

```json
{"expiresInMinutes": 1440}
```

Response `201`:

```json
{
  "inviteId": 3,
  "conversationId": 12,
  "code": "7Q4M2X9TAB3C",
  "expiresAt": "2026-11-03T12:00:00Z"
}
```

Rules:

- Group only; direct conversations return `400`.
- Owner only. Non-members and non-owners get `403`.
- Empty body or omitted `expiresInMinutes` means `1440` (24 hours).
- Allowed lifetime is `1..43200` minutes; anything else returns `400`.
- Minting revokes the previous active code in the same transaction.
- Only the SHA-256 hash is stored. The raw code is returned once with
  `Cache-Control: no-store`.
- Mint publishes no WebSocket event.

## Revoke invite code

`DELETE /api/conversations/{id}/invites`

Response `200`:

```json
{"conversationId": 12, "revoked": true}
```

Rules:

- Group only and owner only, with the same status codes as mint.
- Revokes the active code. Idempotent when no code is active.
- Publishes no WebSocket event.

## Join by invite code

`POST /api/conversations/join`

Request:

```json
{"code": "7Q4M2X9TAB3C"}
```

Response `200`: the conversation object with the caller in `memberIds` and
`myRole: "MEMBER"`.

Rules:

- Authenticated users only.
- Codes are normalized by uppercasing and removing hyphens/whitespace. A blank
  or malformed code returns `400`.
- Unknown, expired, and revoked codes return `404` for non-members.
- An existing member redeeming a known code gets the conversation without an
  epoch bump or event.
- A successful join sets `historyFloorMsgId` to the current `lastMsgId`, bumps
  the epoch once, and publishes `CONVERSATION_CHANGED` with reason
  `MEMBER_JOINED`, the new epoch, and `affectedUserId`.
- Codes are unlimited-use while active.

## Leave group

`POST /api/conversations/{id}/leave`

Response `200`:

```json
{"conversationId": 12, "left": true}
```

Rules:

- Group only; direct conversations return `400`.
- Caller must be a member; otherwise `403`.
- A non-owner member is removed and the epoch bumps once.
- An owner with other members remaining gets `403`.
- An owner who is the last member deletes the group. Members, messages, and
  related rows cascade away.
- Normal leave publishes `CONVERSATION_CHANGED` with `MEMBER_LEFT` to remaining
  members and `CONVERSATION_REMOVED` with reason `LEFT` to the leaving user.
- Final owner leave publishes `CONVERSATION_DELETED` to the leaving owner only.
- The HTTP response is `left: true` in both cases. A later `GET` returns `404`
  if the group was deleted.

## Kick member

`DELETE /api/conversations/{id}/members/{userId}`

Response `200`:

```json
{
  "conversationId": 12,
  "memberIds": [1, 9],
  "epoch": 4,
  "removedUserId": 7
}
```

Rules:

- Group only.
- Owner only. Non-owners get `403`.
- Owner cannot kick themselves or another owner; both return `400`.
- Target must be a current member; otherwise `404`.
- Removal and epoch bump happen in one transaction.
- Kicking also revokes the group's active invite code in that transaction.
- Publishes `CONVERSATION_CHANGED` with `MEMBER_KICKED` to remaining members and
  `CONVERSATION_REMOVED` with reason `KICKED` to the removed user.

## Delete group

`DELETE /api/conversations/{id}`

Response `200`:

```json
{"conversationId": 12, "deleted": true}
```

Rules:

- Group only.
- Owner only.
- Hard delete; members and messages cascade.
- Publishes `CONVERSATION_DELETED` to all former members.

## Errors

| Status | Condition |
|---|---|
| `400` | Invalid ID, missing or oversized metadata, invalid invite code or lifetime, group-only operation on a direct conversation, owner self-kick or owner-as-target |
| `401` | Missing or invalid bearer token |
| `403` | Not a member, not an owner, or non-final owner leave |
| `404` | Missing conversation, member, target user, or active invite code |
| `409` | Target is already a member |
| `405` | Wrong method |

## Related

- [WebSocket events](../websocket.md) for `CONVERSATION_CHANGED`,
  `CONVERSATION_REMOVED`, and `CONVERSATION_DELETED`.
- [Messages](messages.md) for the epoch rule.
