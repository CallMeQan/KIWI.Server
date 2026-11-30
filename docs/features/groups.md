# Groups

How group conversations work, and why the server does some things the way it
does. For exact requests and answers see
[Conversations](../api/conversations.md).

## Direct chats and groups

| | DIRECT | GROUP |
|---|---|---|
| Members | Exactly two | One or more |
| Roles | Both `MEMBER` | One `OWNER` (the creator), the rest `MEMBER` |
| `encryptedMeta` | `null` | Set by the owner |
| Epoch | Not used (messages have no `epoch`) | Used |
| Changing members | Not possible | Add, join, leave, kick |
| Created by | `POST /api/conversations/direct`, safe to repeat | `POST /api/conversations/group` |

The server stores the smaller user id and the larger user id of a direct chat,
and a unique index allows only one row per pair. If two users open the chat at
the same moment, both get the same conversation.

## Owner

- The creator is the owner. There is one owner per group, and the role cannot be
  given to someone else.
- Owner-only actions: change info, add a member, kick a member, make or revoke
  an invite code, delete the group.
- The owner cannot kick themselves and cannot be kicked.
- The owner can leave only when no one else is in the group, which deletes the
  group. Otherwise the owner must kick the others, or delete the group.

## Group info (`encryptedMeta`)

The name, picture, and similar details are one encrypted text made by the
client. The server stores it and returns it. Only the owner can replace it. A
change sends `CONVERSATION_CHANGED` with reason `META` and does not change the
epoch.

## Epoch

The epoch is a counter that starts at `0`. It goes up by one when:

- the owner adds a member,
- someone joins with an invite code,
- a member leaves,
- the owner kicks a member.

Why it exists: group encryption keys are usually tied to who is in the group.
When the member list changes, clients make new keys. The epoch tells clients
which "generation" a message belongs to.

Rules the server enforces:

- A group message must carry an `epoch`.
- The `epoch` must not be higher than the group's current epoch. Otherwise the
  server answers `409` "Message epoch is ahead of the conversation".
- Older epochs are accepted. A message made just before a change can still be
  sent.

The server does not check what the epoch means for the keys. That is up to the
clients. Every event that changes the epoch is pushed to members so they can
react.

## History floor

When a member is added or joins, the server saves the id of the newest message
at that moment as the member's **history floor**. That member gets only messages
with a higher id, in history, in sync, and in realtime pushes. This keeps new
members away from old conversations.

If a member is removed, their membership is gone, so they can no longer read
anything from that group, old or new.

## Adding people

There are two ways:

1. **Owner adds a user.** `POST /api/conversations/{id}/members` with the
   user's id (find it with [user search](../api/users.md)).
2. **Invite code.** The owner makes a code, shares it outside the server, and
   others call `POST /api/conversations/join`.

Invite code facts:

- One active code per group. A new code revokes the old one.
- It works many times until it expires (default 24 hours, at most 30 days) or
  is revoked.
- Kicking a member revokes the active code, so the person cannot return with it.
- The server stores only a SHA-256 hash. The full code is shown once, when it is
  made.
- Joining again when you are already a member changes nothing.

## Leaving, kicking, deleting

| Action | Who | Result for the group | Events |
|---|---|---|---|
| Leave | Member | Member removed, epoch +1 | `MEMBER_LEFT` to the others, `CONVERSATION_REMOVED` (`LEFT`) to the leaver |
| Leave | Owner, alone | Group deleted | `CONVERSATION_DELETED` |
| Leave | Owner, with others | Refused (`403`) | none |
| Kick | Owner | Member removed, invite revoked, epoch +1 | `MEMBER_KICKED` to the others, `CONVERSATION_REMOVED` (`KICKED`) to the removed user |
| Delete | Owner | Group, members, messages, and invites deleted | `CONVERSATION_DELETED` to all former members |

Deleting a group does not remove its files from disk.

## Safe changes at the same time

Every change to a group first locks the conversation row in PostgreSQL. Two
requests at the same moment (for example, a send and a kick) run one after the
other. This keeps the epoch, the member list, and the history floor correct.
