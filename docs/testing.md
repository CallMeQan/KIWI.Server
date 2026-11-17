# Testing

## Run

```powershell
.\gradlew.bat test
```

Single suite:

```powershell
.\gradlew.bat test --tests "com.kiwi.server.MessageServiceIntegrationTest"
```

## Database-backed tests

Integration suites require a real PostgreSQL database. Set:

```powershell
$env:KIWI_TEST_DB_URL="jdbc:postgresql://localhost:5432/kiwi_test"
$env:KIWI_TEST_DB_USER="postgres"
$env:KIWI_TEST_DB_PASSWORD="<password>"
.\gradlew.bat cleanTest test
```

Without these variables, database-backed suites skip. Unit tests still run.

Use a dedicated test database. Suites create and delete rows and may apply
migrations; never point them at production data.

## Suite map

| Suite group | Coverage |
|---|---|
| `DatabaseConnectionTest`, `ExpectedFlowSchemaTest`, `config.SchemaMigratorTest` | Connectivity, final schema shape, migration idempotency |
| `AuthDaoIntegrationTest`, `auth.AuthServiceIntegrationTest`, `auth.JwtTokenServiceTest`, `auth.BCryptPasswordHasherTest`, `auth.AuthValidatorTest` | Registration, login, sessions, JWT, password rules |
| `AuthHttpIntegrationTest`, `auth.AuthFilterTest`, `auth.AuthSerializationTest` | Auth endpoints, public routes, response shapes |
| `UserServiceIntegrationTest`, `UserSearchHttpIntegrationTest` | Exact username lookup, case sensitivity, soft-delete filtering, query validation, response shape |
| `KeyBundleIntegrationTest`, `KeyHttpIntegrationTest`, `view.KeyViewMapperTest`, `service.KeyValidatorTest` | Two-key bundle storage, rotation, fetch |
| `ConversationServiceIntegrationTest`, `ConversationHttpIntegrationTest`, `view.ConversationViewMapperTest` | Direct/group lifecycle, owner rules, epoch bumps, add/kick/leave/delete, invite routes |
| `invite.InviteCodeGeneratorTest`, `GroupInviteCodeDaoIntegrationTest`, `GroupInviteServiceIntegrationTest` | Invite code shape/hash, one-active persistence, mint/revoke/join, expiry, epoch bump, kick revocation |
| `MessageServiceIntegrationTest`, `view.MessageViewMapperTest` | Send rules, epoch, dedup, sender-key routing, history |
| `SyncIntegrationTest` | Global stream, client cursor, floor, limit, recipient filtering |
| `WebSocketIntegrationTest`, `ws.WsSessionRegistryTest` | Upgrade auth, send/ACK, targeted push, conversation events, session close |
| `FileAttachmentDaoIntegrationTest`, `DeliveryTokenDaoIntegrationTest`, `DeliveryTokenHttpIntegrationTest`, `FileHttpIntegrationTest`, `service.FileServiceTest`, `delivery.DeliveryTokenServiceTest`, `delivery.TokenHasherTest`, `util.FileUtilTest` | Tokens, upload, download, storage limits, path safety |
| `HealthSmokeTest` | Liveness route |
| `SecurityInvariantTest` | Forbidden content-crypto imports in content-handling packages |

## Security invariant test

`SecurityInvariantTest` scans `service`, `http`, `dao`, `delivery`, `view`, and
`ws` for imports including `Cipher`, `Signature`, `KeyFactory`, `MessageDigest`,
and base64 decoders. `TokenHasher` is the allowed hashing exception inside the
scanned packages; `InviteCodeGenerator` hashes invite codes in the unscanned
`invite` package. This guards the blind-relay rule.

## What is not tested here

- A running client-side cryptography implementation.
- Browser CORS and TLS termination.
- Multi-instance WebSocket fan-out.
- Load, soak, and fuzz testing.
- CI pipeline; there is no CI configuration in the repository.

## Manual acceptance

For end-to-end confidence, run a migrated server and two clients:

1. Register and obtain a JWT.
2. Create a direct conversation and a group.
3. Add a member and observe the epoch bump event.
4. Mint an invite code, join with another user, and confirm the epoch bump and
   `MEMBER_JOINED` event. Revoke the code and confirm a non-member gets `404`.
5. Send `TEXT`, `FILE_KEY`, and `SENDER_KEY`; confirm the sender key reaches only
   its recipient.
6. Send with a future epoch and confirm `409`.
7. Pull `/api/sync` with a client cursor and confirm no server-side cursor
   movement.
8. Leave as the final owner and confirm the group is deleted.
9. Upload and download an encrypted blob.

## Related

- [Database](database.md)
- [Security](security.md)
- [Development](development.md)
