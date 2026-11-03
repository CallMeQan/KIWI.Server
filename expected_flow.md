# Expected Flow — E2EE Messaging App

This document describes the server-side flow for a simple end-to-end encrypted (E2EE) messaging app.

KIWI is a university project for the "OOP with Java" course. The goal is to keep the implementation simple and practical while preserving essential security principles. The server follows a design inspired by Signal's private messaging architecture: it relays and stores encrypted data without accessing message plaintext or private keys. This project prioritizes clear OOP and MVC structure, understandable code, and core security boundaries over production-level completeness. It is a learning project, not a production-ready messaging service.

Characters: Alice, Bob, Charlie, Dave.

The app uses RSA-OAEP, RSA-PSS, and AES-256-GCM. Each user has two RSA keypairs: one for encryption and one for identity signing. A Sender Key is just a key ID and an AES-256-GCM key. Every signature in message envelopes and Sender Key packages is made with the user's identity signing key.

## Authentication

After registering or logging in, the client receives an access JWT. The client uses it to authenticate API requests and to open an authenticated WebSocket connection.

### Register

1. Alice sends a registration request with her username, password, encryption public key, and signing public key.
2. The server validates the request and checks if the username already exists.
3. The server hashes the password.
4. In one database transaction, the server inserts the user and the public keys.
5. The server returns the user ID, access JWT, and success status.
6. If the username already exists, the server returns an error such as 409 Conflict.
7. The client's private keys are never sent to the server.

### Login

1. Alice sends a login request with her username and password.
2. The server finds the user by username.
3. The server verifies the password against the stored hash.
4. The server creates an authenticated session or issues an access JWT.
5. The server returns the user ID, access JWT, and token expiration information.
6. If authentication fails, the server returns an error.

### Logout

1. Alice sends a logout request with her Bearer JWT.
2. The server checks the JWT and removes the token from its token store.
3. The client closes its WebSocket connection and clears its authentication state.

## One-to-One Conversation

All requests and WebSocket operations require authentication using a Bearer JWT.

### Create or Get Direct Conversation

1. Before Alice sends her first message to Bob, her client fetches Bob's public key bundle.
2. The server returns Bob's verified public encryption key and public identity signing key.
3. Alice's client verifies Bob's public key using the app's key verification mechanism.
4. Alice's client uses Bob's public encryption key to encrypt AES keys.
5. Alice's client uses Bob's public identity signing key to verify signatures from Bob.
6. Alice keeps her own private keys locally. The server never receives them.
7. Alice sends a request to create or get the direct conversation with Bob.
8. The server identifies Alice from her authenticated session.
9. The server validates that Bob exists and is allowed to be contacted.
10. The server checks if a direct conversation between Alice and Bob already exists.
11. If it exists, the server returns its existing conversation ID.
12. Otherwise, the server creates a conversation with type direct and adds both Alice and Bob as members in one database transaction.
13. The server returns the conversation ID and type.
14. Alice's client saves the conversation ID locally, associated with Bob.
15. The server must prevent duplicate direct conversations between the same pair of users, including when both users try to create the conversation at the same time.

### Send a Message

Alice writes a plaintext message. Her client encrypts it locally and sends the encrypted envelope through WebSocket.

Client-side encryption process:

1. Alice generates a random AES-256 key for the message.
2. Alice generates a unique 96-bit nonce.
3. Alice encrypts the plaintext using AES-256-GCM.
4. Alice encrypts the AES key using Bob's public encryption key with RSA-OAEP and SHA-256.
5. Alice signs the message envelope using her private signing key with RSA-PSS and SHA-256.
6. Alice sends the encrypted envelope to the server.
7. Alice generates a clientMessageId when the outgoing message is first created. She must reuse the same ID if she retries sending that message.
8. Never reuse a nonce with the same AES key.

Bob's decryption process:

1. Bob receives the encrypted envelope.
2. Bob verifies Alice's signature using Alice's verified public identity signing key.
3. Bob decrypts the AES key using his private encryption key.
4. Bob decrypts the ciphertext using AES-256-GCM and the received nonce.
5. If signature verification or AES-GCM authentication fails, Bob rejects the message.

Server flow:

1. The server authenticates Alice using the WebSocket connection.
2. The server verifies that Alice is a member of the specified conversation.
3. The server checks whether this sender has already submitted the same clientMessageId.
4. If it is a retry, the server returns the original message ID and sequence instead of inserting a duplicate.
5. Otherwise, the server stores the ciphertext and generates a server-side message ID.
6. The server assigns the message a synchronization sequence according to its cursor design.
7. The server acknowledges acceptance to Alice.
8. If Bob is online, the server delivers the message through Bob's WebSocket. Otherwise, the server retains it for offline synchronization.
9. The server derives the sender ID from the authenticated connection, not from a sender ID supplied by Alice.
10. The server stores only encrypted content. It cannot read the plaintext.

### If Bob Is Online

1. The server delivers the envelope to Bob through WebSocket.
2. Bob's client deduplicates the message, saves it locally, and decrypts it.
3. Bob's client acknowledges successful receipt.
4. The server records the delivery status if delivery tracking is implemented.

### If Bob Is Offline

1. The server stores each message in the database.
2. Bob opens his desktop app and authenticates.
3. Bob's client connects to WebSocket and buffers incoming events.
4. Bob's client requests messages after its last saved synchronization cursor.
5. The server identifies Bob from his authenticated session and returns messages Bob is authorized to receive after the cursor.
6. Each returned message includes its messageId, conversationId, sender information, ciphertext, and sequence.
7. Bob's client deduplicates and saves the messages locally, then decrypts them.
8. Bob's client advances its cursor only after the corresponding messages have been safely saved.
9. Bob's client acknowledges delivery where required.
10. The sync endpoint returns messages from all of Bob's conversations, not only one-to-one conversations.
11. The sync response includes both regular messages and sender-key messages addressed to the authenticated user in a single ordered stream. The client distinguishes them by type and processes them accordingly. Sender-key messages not addressed to the authenticated user are never returned.
12. WebSocket provides real-time delivery, while database-backed synchronization recovers messages sent while Bob was offline.
13. The maximum fetch limit is 1000.

## Group Conversation

All requests and WebSocket operations require authentication using a Bearer JWT.

Group conversations use the same conversation and message storage as direct conversations. A conversation's type distinguishes direct from group.

Sender Key packages travel as messages. A package is stored with a type and a recipient_id identifying its single intended recipient. It uses the same clientMessageId, the same WebSocket delivery, the same offline sync endpoint, and the same cursor mechanism as regular messages.

The only routing difference is that the server delivers a sender_key message only to its recipient_id, never to the whole group. A member syncing a conversation receives only the sender-key messages addressed to them; the server filters by recipient_id equal to the authenticated user.

### Create a Group

1. Alice enters a group name and clicks Create Group.
2. Alice's client sends a request to the server to create the group.
3. The server authenticates Alice.
4. The server validates the group name.
5. The server begins a database transaction.
6. The server creates a conversation with type group.
7. The server adds Alice to the conversation members with the role owner.
8. The server commits the transaction.
9. The server returns the group ID and metadata.
10. Alice's client saves the group ID locally.
11. Initially, Alice is the only member. Adding members while creating a group is not supported yet.
12. On group creation, the server initializes the group's epoch to 0.
13. Alice's client generates a random AES-256-GCM Sender Key.
14. Alice's client generates a unique Sender Key ID to identify this key.
15. Alice's client stores the Sender Key and its ID locally, associated with the group ID and epoch 0.
16. Alice uses her existing RSA signing keypair to sign group messages. The signing keypair is separate from the Sender Key.
17. No Sender Key or private key is sent to the server.
18. Initially, Alice is the only member, so there are no other members who need to receive her Sender Key.
19. When the first member is added, Alice distributes her current Sender Key to that member using the signed and encrypted Sender Key package process described below.
20. Each Sender Key has its own AES-GCM key.
21. Whenever a member encrypts a group message:
   1. Generate a new random 96-bit nonce.
   2. Encrypt the message using AES-256-GCM and the current Sender Key.
   3. Include the nonce and ciphertext in the message envelope.
   4. Never reuse a nonce with the same Sender Key.
22. The receiver uses the received nonce to decrypt the message.
23. When a Sender Key is replaced, the new key starts with its own nonce usage.

### Adding Member

Only the owner has permission to add new members. Suppose the group has Alice, Charlie, and Dave, and Alice adds Bob:

1. Alice's client sends a request to add Bob's user ID to the group.
2. The server authenticates Alice and checks that she is an owner of the group.
3. The server checks that Bob is not already a member.
4. The server begins a transaction by inserting Bob into the conversation members and increasing the conversation's epoch by 1.
5. The server commits and sends a WebSocket notification to all members, including Bob.
6. Each existing member creates a Sender Key package containing group ID, current group epoch, sender ID, keyId, and the AES-256-GCM Sender Key.
7. Each existing member signs the package using their identity private RSA signing key with RSA-PSS and SHA-256.
8. Each existing member encrypts the package and its signature using Bob's public encryption key with RSA-OAEP and SHA-256.
9. Each existing member sends the encrypted package to the server as a sender-key message addressed to Bob (type = sender_key, recipientId = Bob), using the same send path as regular messages.
10. Bob generates his own Sender Key and creates a package for each existing member using the same process, each sent as a sender-key message addressed to its recipient.
11. The server stores these sender-key messages and delivers them through the same online WebSocket or offline sync path used for all messages.
12. Each client stores received keys locally under the new epoch.
13. Until a pair has exchanged keys, their messages to each other are undecryptable, but nothing is lost.
14. Basically, when someone joins, everyone shares their current key with the new member, and the new member shares their new key with everyone else.
15. If Alice is offline, Bob's key exchange waits until her client comes online. Messages Bob sends meanwhile use his key, but Alice cannot read them until she receives it.
16. The server commits the add and bumps the epoch. Then three pairwise exchanges must happen:
   1. Alice – Bob
   2. Charlie – Bob
   3. Dave – Bob
17. Charlie and Dave learn about Bob from the server notification (epoch bump), not from Alice. So even if Alice is offline, Charlie and Dave can still exchange keys with Bob on their own.

### Joining by Invite Code

The owner can also let a user join with a short invite code. A group has at most
one active code at a time.

1. The owner requests an invite code and may choose a lifetime in minutes. The
   default is 24 hours.
2. The server authenticates the owner, checks that they own the group, revokes
   any previous code, and returns a new raw code exactly once. Only the code's
   SHA-256 hash is stored.
3. The owner shares the code out-of-band.
4. An authenticated user sends the code to the join endpoint.
5. The server normalizes the code, finds its group, locks the conversation, and
   re-checks that the code is still active.
6. The server inserts the membership row with the current `last_msg_id` as the
   history floor and bumps the epoch by 1.
7. The server sends the same membership notification as owner-add. Existing
   members and the new member then perform the Sender Key exchange described in
   "Adding Member".
8. The owner can revoke the code at any time. Kicking a member also revokes the
   active code so the kicked user cannot immediately rejoin with it.
9. The code has no usage limit while it is active. Revoked, expired, or unknown
   codes return the same `404` to non-members.

### Receiving a Sender Key Package

Sender Key packages arrive through the normal message delivery path: a WebSocket event when the recipient is online, or the sync endpoint when the recipient was offline. Each package is a message of type sender_key.

When a member receives an encrypted Sender Key package:

1. Decrypt the package using their private RSA encryption key with RSA-OAEP and SHA-256.
2. Verify the package signature using the sender's verified public RSA signing key with RSA-PSS and SHA-256.
3. Check that the group ID, epoch, sender ID, and Sender Key ID are valid.
4. If verification fails or the package metadata is invalid, reject the package.
5. If everything is valid, store the Sender Key locally under the corresponding group, epoch, and sender ID.
6. The server only stores and delivers encrypted packages. It cannot read the Sender Keys or verify their signatures.

### Remove Member / Member Leave

Removal forces a full key reset for everyone who stays.

Trigger: member leaves by themselves, or owner kicks a member.

The owner cannot leave the group chat until all members are gone.

Process:

1. The server checks the request's authentication.
2. The server checks whether the request is a kick or a leave. If it is a kick, the server checks that the user is an owner.
3. The server begins a transaction: delete the member's row from the conversation members and increase the epoch by 1.
4. The server sends a WebSocket message to everyone, including the removed member, so the removed member's client marks that the group was left or kicked.
5. Remaining members do the following on their clients (the server does nothing here):
   1. On receiving the epoch-bump notification, destroy their old send key.
   2. Delete their own Sender Key for the group and generate a brand-new Sender Key bundle (new AES key and new keyId).
   3. Clear all stored member Sender Keys. The removed member's key must go, and everyone else's old keys are now stale too.
   4. Create a new Sender Key package containing the group ID, new epoch, sender ID, Sender Key ID, and new AES-256-GCM Sender Key.
   5. Sign the package using the sender's private RSA signing key with RSA-PSS and SHA-256.
   6. Encrypt the package and its signature using each recipient's public encryption key with RSA-OAEP and SHA-256.
   7. Send each encrypted package to the server as a sender-key message addressed to its recipient (type = sender_key, recipientId = target member).
   8. Store everything under the new epoch.

### Sending Messages in Group Chat

Assume the group contains Alice, Bob, Charlie, and Dave.

Each member has:

1. Their own AES-GCM Sender Key.
2. Their own RSA signing keypair, used for RSA-PSS with SHA-256.
3. The other members' Sender Keys, received through encrypted key distribution.

Each member encrypts messages using their own Sender Key, not one shared group key.

Alice sends a message to the group chat:

1. Alice's client gets the corresponding Sender Key from her local database and generates a fresh 96-bit nonce.
2. Alice's client encrypts the message with AES-256-GCM.
3. Alice's client creates a message envelope containing conversation ID, epoch, sender ID, nonce, and ciphertext (and possibly more).
4. Alice's client signs the envelope using Alice's RSA-PSS private signing key.
5. Alice's client sends the encrypted signed envelope through WebSocket.

Server flow for a group message:

1. The server authenticates Alice using her WebSocket connection.
2. The server checks that Alice belongs to the specified group.
3. The server checks that the message epoch is allowed.
4. The server checks that clientMessageId has not already been processed by Alice.
5. The server stores the encrypted message.
6. The server assigns a message ID and synchronization sequence.
7. The server acknowledges Alice.
8. The server delivers the encrypted message to all other online group members.
9. The server derives Alice's user ID from the authenticated connection, not from the senderId supplied in the request.
10. The server delivers the same encrypted envelope to Bob, Charlie, and Dave.

Each recipient performs the following steps:

1. Check that the message belongs to the correct group and epoch.
2. Find Alice's Sender Key using keyId.
3. Verify Alice's RSA-PSS signature using Alice's verified signing public key.
4. Decrypt the ciphertext using Alice's Sender Key and the received nonce.
5. Save the plaintext message locally.
6. Send a delivery acknowledgment to the server.

Important: Bob, Charlie, and Dave must already have Alice's Sender Key. Otherwise, they cannot decrypt her message.

The server handles sender_key messages through the same pipeline:

1. Authenticate the sender from the WebSocket connection.
2. Check that the sender is a member of the group.
3. Deduplicate by clientMessageId.
4. Store the encrypted package as a message with type sender_key and the supplied recipientId.
5. Assign a sequence.
6. Acknowledge the sender.
7. Deliver only to recipientId.
8. The server treats the package as an opaque RSA-OAEP blob. It cannot read the Sender Key or verify the inner signature.

#### What If Dave Is Offline While Group Chat Is Chatting?

Suppose Dave is offline when Alice sends the message.

1. The server stores Alice's messages (always encrypted).
2. Bob and Charlie receive the message through WebSocket.
3. Dave connects later.
4. Dave receives the message by requesting through the sync endpoint.
5. The server returns Alice's encrypted message.
6. Dave finds Alice's Sender Key in local storage.
7. Dave verifies the signature and decrypts the message.
8. Dave saves the message and advances his synchronization cursor.
9. This uses the same offline synchronization mechanism already designed for direct messages.