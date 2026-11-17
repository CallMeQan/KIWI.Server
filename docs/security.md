# Security

## Model

KIWI is a blind relay. Clients perform all content cryptography. The server
authenticates users, enforces membership and ownership, persists opaque bytes,
and routes messages. Private keys and plaintext never reach the server.

## Security invariants

1. No content cryptography on the server.
2. `ciphertext`, `iv`, `encryptedMeta`, public keys, and file bytes round-trip
   verbatim.
3. Sender identity is derived from the authenticated session, never from the
   request body.
4. Every send, fetch, sync, and socket message checks membership.
5. `SENDER_KEY` is stored with `recipient_id` and delivered only to that user.
6. Owner-only group operations are enforced server-side.
7. Logs never contain passwords, raw JWTs, ciphertext, IVs, keys, raw delivery
   tokens, or raw invite codes.
8. Invite codes are bearer secrets stored only as SHA-256 hashes.
9. `SecurityInvariantTest` scans `service`, `http`, `dao`, `delivery`, `view`,
   and `ws` for forbidden content-crypto imports.

## Allowed cryptography

| Use | Implementation |
|---|---|
| Password hashing | BCrypt, cost 12, 72-byte cap |
| Access token | HS256 JWT via jjwt |
| Delivery token hashing | SHA-256, lowercase hex |
| Invite code hashing | SHA-256, lowercase hex |
| Random invite code | `SecureRandom`, 12 Crockford Base32 characters |
| Random upload token | `SecureRandom`, 32 bytes, base64url |

The JWT implementation lives in `auth`; token hashing lives in `delivery`.
Those packages are outside the content-crypto scan by design.

## Authentication

- HS256 JWT with issuer `kiwi-server`.
- Claims: user ID subject, `username`, server session UUID `sid`, issued-at,
  expiration.
- Minimum secret length: 32 UTF-8 bytes.
- The JWT is verified for signature, issuer, and expiry.
- The session row must exist, be unexpired, and be unrevoked.
- The user must exist and not be soft-deleted.
- One active session per user. Login revokes older sessions.
- Logout revokes the current session.
- Session revocation and token expiry close the user's WebSocket.

## Authorization

| Operation | Rule |
|---|---|
| Read conversation | Member |
| Send message | Member |
| Read history | Member |
| Sync | Membership-filtered |
| Update metadata | Group owner |
| Add member | Group owner |
| Mint/revoke invite | Group owner |
| Join by invite | Authenticated user with an active code |
| Kick member | Group owner; target cannot be an owner |
| Delete group | Group owner |
| Leave | Member; owner only when last member |
| Search user by exact username | Authenticated user |
| Fetch key bundle | Authenticated user |
| Upload/download file | Authenticated user; upload uses a delivery token |
| Health | Public |

Direct conversations have no owner and reject group-only operations.

## Sender-key protection

`SENDER_KEY` messages:

- Require a group conversation.
- Require a recipient who is a current member.
- Cannot target the sender.
- Are stored with `recipient_id`.
- Are pushed only to that recipient.
- Are returned by history and sync only to that recipient.
- Use the recipient in the dedup key.

This prevents a group member from receiving another member's sender-key package.

## File security

- Upload tokens are 32 random bytes, single-use, and expire after 10 minutes.
- Only SHA-256 hashes of tokens are stored.
- Tokens are not linked to a user.
- File metadata has no uploader field.
- Blob paths are resolved under the upload root and checked against traversal.
- Downloads require a bearer token and set `no-store` and `nosniff`.

A download is not checked against conversation membership or uploader identity.
File IDs are sequential. Clients must keep file IDs and keys inside encrypted
messages.

## Logging

- Passwords, password hashes, raw JWTs, ciphertext, IVs, public keys, raw
  delivery tokens, and raw invite codes are never logged.
- User IDs, conversation IDs, message IDs, sizes, statuses, and error classes are
  logged for operations.
- Unexpected failures log a stack trace on the server; clients receive a generic
  `500` message.
- Authentication failures log a rejection without the credential value.

## Database security

- All queries use `PreparedStatement`.
- Transactions are explicit and roll back on failure.
- The database password is required at startup.
- Session and delivery-token state is server-side and revocable.
- Soft-deleted users are rejected by authentication.

## Known gaps and non-goals

- No rate limiting or abuse throttling. Invite-code join attempts are not
  throttled; a valid code is unlimited-use by design.
- No CORS configuration.
- No TLS termination; deploy behind a reverse proxy for `https` and `wss`.
- No automatic cleanup scheduler for expired sessions, tokens, or orphan files.
- No multi-device support; one active session per user.
- No content key verification, delivery receipts, read receipts, presence, or
  push notifications.
- WebSocket fan-out is single-instance only.
- `V2` migration is destructive by design for this development project.
- File downloads are not tied to conversation membership.

## Operational recommendations

- Generate a long random `KIWI_JWT_SECRET` and keep it out of source control.
- Use TLS in front of the server.
- Restrict database and upload-volume access.
- Rotate the JWT secret to invalidate all sessions; expect all clients to log in
  again.
- Back up PostgreSQL and the upload volume together for consistent file
  metadata.
