# Security

This page explains what the server protects, how, and what it leaves to you.

## The blind relay rule

The server is a "blind relay". It never needs to read your content, so it does
not try.

| Data | What the server does |
|---|---|
| `ciphertext`, `iv` | Stores and returns the text exactly as received. |
| `encryptedMeta` (group info) | Same. |
| Public keys | Stores and returns them. Does not check that they are real keys. |
| File bytes | Writes and reads bytes. Does not look inside. |
| Sender key packages | Treated as a normal message. Not opened, not checked. |
| Private keys, plain text | Never received. |

Because the server does not verify keys, a client must verify other users' keys
itself (for example by comparing fingerprints). A wrong or swapped key from the
server is not detected by the server.

`SecurityInvariantTest` enforces this rule. It fails the build if code in
`service`, `http`, `dao`, or `ws` uses `Cipher`, `Signature`, `KeyFactory`, or
Base64 decoding. `MessageDigest` (SHA-256) is allowed only in `TokenHasher` and
`InviteCodeGenerator`, because they hash tokens and codes.

## Passwords

- Stored as BCrypt hashes, cost 12.
- Length: 8 to 72 characters (an emoji counts as one). BCrypt only reads the
  first 72 bytes, so a password longer than 72 bytes is first shortened with
  SHA-256 and then hashed. Every character still counts. Passwords of 72 bytes
  or less are hashed directly.
- Login gives the same answer ("Invalid username or password") for an unknown
  user, a wrong password, or a too-long password. For an unknown user the
  server still does one BCrypt check on a dummy hash, so response time does not
  reveal whether the user exists.

## Login tokens and sessions

- A login token is a JWT signed with HS256 and `KIWI_JWT_SECRET`. The issuer
  must be `kiwi-server`. Claims: subject (user id), `username`, `sid` (session
  id), issued-at, and expiry.
- A valid signature is **not enough**. Every request also checks the database:
  the session must be active and the user must not be deleted. This lets the
  server end a session at once.
- **One active session per user.** Logging in revokes the old session and
  closes its WebSocket. The database enforces this with a unique index.
- Logout revokes the session and closes its WebSocket.
- The token lifetime is `KIWI_TOKEN_TTL_MIN` (default 24 hours). There is no
  refresh endpoint. After expiry, log in again.
- The secret must be at least 32 bytes. The server will not start with a shorter one.

## Who can do what

| Action | Allowed for |
|---|---|
| Health, register, login | Anyone |
| Upload a file (`POST /api/files`) | Anyone with a valid single-use upload token |
| Get an upload token, download a file | Any signed-in user |
| Read a user's key bundle, search users | Any signed-in user |
| Read or send messages in a conversation | Members of that conversation |
| Read one's own conversations | Members |
| Change group info, add members, make or revoke invites, kick, delete group | The group owner only |
| Leave a group | Any member. The owner can leave only when alone, and that deletes the group. |

Checks happen in the services, on the server, for HTTP and WebSocket alike.

Other protections:

- The sender of a message is always the signed-in user. A client cannot send a
  `senderId`.
- A `SENDER_KEY` message is returned and pushed only to its `recipientId`. Not
  even other group members, and not the sender, can read it back.
- A new group member cannot read messages sent before they joined (history
  floor). A removed member cannot read the conversation at all.
- A non-member gets `403`. A conversation that does not exist gets `404`.

## File safety

- Files are encrypted by the client. The server cannot read them.
- Upload tokens are 32 random bytes, valid for 10 minutes, and used once. Only
  the SHA-256 hash is stored. The server checks the declared size (25 MiB max)
  before it spends the token, and it also limits the bytes it really receives.
- Downloads are sent as `application/octet-stream` with
  `Content-Disposition: attachment`, `X-Content-Type-Options: nosniff`, and
  `Cache-Control: no-store`.
- Stored paths are checked: no absolute paths, no `..`, no symbolic links, and
  they must stay inside the upload folder.
- Any signed-in user who knows a `fileId` can download that file. Only the
  encrypted bytes are exposed, and the key is shared inside encrypted messages.
  File ids are small numbers, so do not treat an id as a secret.

## Invite codes

- 12 characters from a 32-character alphabet (no `I`, `L`, `O`, `U`), made with
  `SecureRandom`.
- Only the SHA-256 hash is stored. The full code is returned once, when it is
  made (`Cache-Control: no-store`).
- A group has at most one active code. Making a new one revokes the old one.
  Kicking a member also revokes it.
- A code works many times until it expires or is revoked.

## Logging

Logs contain ids, counts, and event names. They never contain passwords, JWTs,
upload tokens, ciphertext, IVs, keys, file contents, or invite codes. A search
logs only the matching user id, at `DEBUG` level. Unexpected errors are logged
with a stack trace; the client only sees "Internal server error".

## What the server does not protect (known gaps)

| Gap | What to do |
|---|---|
| **No HTTPS.** Jetty serves plain HTTP and `ws://`. | Put a TLS reverse proxy in front. Without it, tokens and metadata are visible on the network. |
| **WebSocket token is in the URL** (`/ws?token=...`). Proxies may log URLs. | Do not log query strings in your proxy. |
| **No rate limiting.** Login, registration, and search can be repeated without limit. | Limit requests in your proxy. |
| **No CORS headers.** `OPTIONS` skips login but gets no CORS answer. | Add CORS at the proxy if a browser client needs it. |
| **Metadata is visible to the server:** who talks to whom, when, group membership, message sizes, and message types. | This is not hidden by E2EE. |
| **No key checking.** The server cannot tell a real key from any other text. | Clients must verify keys. |
| **Usernames can be guessed.** User search tells whether a name exists. | Accept this, or add limits at the proxy. |
| **Data on disk is not encrypted by the server.** Messages are ciphertext, but metadata is plain in PostgreSQL. | Use disk or database encryption if needed. |
| **No automatic clean-up** of old sessions, tokens, or unused files. | Run your own job. See [Database](database.md). |
| **Single process.** | Do not run several copies for realtime use. |

## Checklist before you go live

1. Set a long, random `KIWI_JWT_SECRET` and a strong database password.
2. Run behind HTTPS (TLS) and set limits on requests.
3. Do not publish the database port.
4. Keep `.env` out of Git and out of images (`.dockerignore` already skips it).
5. Back up PostgreSQL and the upload folder together.
6. Consider setting the `com.kiwi` log level to `INFO` in `logback.xml`.
