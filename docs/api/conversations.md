# Conversations

A conversation is either **DIRECT** (two users) or **GROUP** (one owner and
members). All routes need a Bearer token. See [conventions](README.md) first.
For the ideas behind groups (epoch, history floor, invites) read
[Groups](../features/groups.md).

## The conversation object

Most routes below return this object in `data`:

```json
{
  "conversationId": 12,
  "type": "GROUP",
  "encryptedMeta": "<opaque text or null>",
  "createdAt": "2026-11-02T03:52:13.116Z",
  "memberIds": [7, 9, 15],
  "myRole": "OWNER",
  "epoch": 3,
  "lastMsgId": 345
}
```

| Field | Meaning |
|---|---|
| `type` | `DIRECT` or `GROUP` |
| `encryptedMeta` | Group info (name, picture, and so on), encrypted by the client. `null` for direct chats. |
| `memberIds` | User ids of the members, sorted from low to high |
| `myRole` | The caller's role: `OWNER` or `MEMBER`. In direct chats it is always `MEMBER`. |
| `epoch` | Starts at `0`. Goes up by one when the member list changes. |
| `lastMsgId` | Id of the newest message. `0` if there are none. |

## Rules for roles

- The user who creates a group is its only `OWNER`. Ownership cannot be moved.
- Only the owner can: change the info, add members, kick, make or revoke
  invites, and delete the group.
- Direct conversations support none of the group routes. They return `400`
  "Direct conversations do not support this operation" (or "...invites").

## Direct conversations

### `POST /api/conversations/direct`

Open the 1:1 conversation with another user. It is safe to repeat: if the
conversation already exists, you get the same one back.

```json
{"peerId": 9}
```

Answer `200` with the conversation object (the status is `200` even when it is
newly created).

Errors: `400` "peerId must be positive" or "Cannot create a direct conversation
with yourself"; `404` "User not found" (no such user, or the user is deleted).

Realtime: `CONVERSATION_CHANGED` (`CREATED`) goes to both users.

## Groups

### `POST /api/conversations/group`

Create a group. You become the owner and the only member.

```json
{"encryptedMeta": "<opaque text>"}
```

`encryptedMeta` is required, not blank, at most 1,000,000 characters.

Answer `201` with the conversation object (`epoch` is `0`).

### `PUT /api/conversations/{id}/meta`

Replace the group info. Owner only. The epoch does **not** change.

```json
{"encryptedMeta": "<opaque text>"}
```

Answer `200` with the conversation object. Realtime: `CONVERSATION_CHANGED`
(`META`).

### `POST /api/conversations/{id}/members`

Add a user to the group. Owner only.

```json
{"userId": 15}
```

Answer `200` with the conversation object. The epoch goes up by one. The new
member cannot read older messages.

Errors: `400` "userId must be positive"; `404` "User not found"; `409`
"Already a member". Realtime: `CONVERSATION_CHANGED` (`MEMBER_ADDED`).

### `DELETE /api/conversations/{id}/members/{userId}`

Remove a member. Owner only. Any active invite code is revoked, and the epoch
goes up by one.

Answer `200`:

```json
{
  "success": true,
  "message": null,
  "data": {"conversationId": 12, "memberIds": [7, 9], "epoch": 4, "removedUserId": 15}
}
```

Errors: `400` "The owner cannot kick themselves" or "The owner cannot be kicked";
`404` "Member not found". Realtime: `CONVERSATION_CHANGED` (`MEMBER_KICKED`) to
the remaining members, and `CONVERSATION_REMOVED` (`KICKED`) to the removed
user.

### `POST /api/conversations/{id}/leave`

Leave a group. Any member. No body.

- A normal member is removed and the epoch goes up by one.
- The owner can leave only when they are the **only** member. Then the group is
  deleted.
- The owner with other members gets `403` "The owner cannot leave while other
  members remain". They must kick the others or delete the group.

Answer `200`:

```json
{"success": true, "message": null, "data": {"conversationId": 12, "left": true}}
```

Realtime: `CONVERSATION_CHANGED` (`MEMBER_LEFT`) to the remaining members and
`CONVERSATION_REMOVED` (`LEFT`) to the user who left. If the group was deleted,
`CONVERSATION_DELETED` to the owner instead.

### `DELETE /api/conversations/{id}`

Delete the whole group. Owner only. Members, messages, and invite codes are
deleted too. Files on disk are not touched.

Answer `200`:

```json
{"success": true, "message": null, "data": {"conversationId": 12, "deleted": true}}
```

Realtime: `CONVERSATION_DELETED` to all former members.

## Reading conversations

### `GET /api/conversations`

List every conversation of the caller (direct and group). The newest activity
comes first (sorted by `lastMsgId`, then by creation time).

Answer `200`: an array of conversation objects.

### `GET /api/conversations/{id}`

Get one conversation.

Errors: `404` "Conversation not found"; `403` "Not a conversation member".

## Invite codes

An invite code lets someone join a group without the owner adding them.

- 12 characters from `0123456789ABCDEFGHJKMNPQRSTVWXYZ`. When you type or
  show a code you can add dashes or spaces and use any letter case. They are
  ignored.
- A group has at most one active code. Making a new one revokes the old one.
- A code works for many people until it expires or is revoked.
- The server stores only a hash. The full code is returned **once**, in the
  answer to the make request. Save it then.

### `POST /api/conversations/{id}/invites`

Make a code. Owner only. The body is optional.

```json
{"expiresInMinutes": 60}
```

`expiresInMinutes` is from `1` to `43200` (30 days). The default is `1440`
(24 hours).

Answer `201` (with `Cache-Control: no-store`):

```json
{
  "success": true,
  "message": null,
  "data": {
    "inviteId": 3,
    "conversationId": 12,
    "code": "7K3M9Q2XB8TD",
    "expiresAt": "2026-11-03T03:52:13.116Z"
  }
}
```

### `DELETE /api/conversations/{id}/invites`

Revoke the active code. Owner only. It succeeds even if there is no active code.

Answer `200`:

```json
{"success": true, "message": null, "data": {"conversationId": 12, "revoked": true}}
```

Other methods on `/invites` return `405` with `Allow: POST, DELETE`.

### `POST /api/conversations/join`

Join a group with a code. Any signed-in user.

```json
{"code": "7K3M-9Q2X-B8TD"}
```

Answer `200` with the conversation object (`myRole` is `MEMBER`). The epoch
goes up by one. The new member cannot read messages sent before they joined.

Errors:

| Status | Message | Cause |
|---|---|---|
| `400` | Invite code is invalid | Wrong length or wrong characters |
| `404` | Invite not found | Unknown, expired, or revoked code |

If you are already a member and the code is one the server knows, you get the
conversation back and nothing changes (no new epoch, no event).

Realtime: `CONVERSATION_CHANGED` (`MEMBER_JOINED`).

## Errors that apply to many routes

| Status | Message | Cause |
|---|---|---|
| `400` | Invalid conversation ID | `{id}` is not a positive number |
| `400` | Direct conversations do not support ... | Group route used on a direct chat |
| `403` | Not a conversation member | Caller is not in the conversation |
| `403` | Only the group owner can ... | Owner-only route used by a member |
| `404` | Conversation not found | No such conversation |
| `405` | Method not allowed | Wrong method. See the `Allow` header. |
