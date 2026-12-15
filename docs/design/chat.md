# Epic Technical Design Document: Myster Chat

**Revision:** Working draft — 6 December 2026\
**Architectural maturity:** Exploring; protocol/session management, client model/view binding, local-send reconciliation, server connection rosters, room storage/cache ownership and conversation-file layout captured, epic design incomplete.\
**Delivery state:** Channel/TLS socket foundation implemented; async service and chat layers deferred to a separate design cycle.\
**Requirements:** [Text-chat specification, revision 0.11](../requirements/chat.md). Its readiness is “Ready with assumptions for epic design”; this is not an approved release baseline.\
**Decision log:** [Chat architectural decisions](chat-decisions.md).\
**Related scope:** [Live voice/video requirements](../requirements/voice-video-chat.md), designed separately using the same host/room foundations.

## 1. Purpose and sources

Continue the design of persistent hosted text chat, recording the maintainer's
protocol, transport, and hosted-room descriptions as the feature takes shape.
The requirements remain authoritative for outcomes, priorities, acceptance
evidence, and product questions. This draft adds technical decisions; it does
not revise those requirements or imply that the whole epic is ready to implement.
“Meister” in the dictated description is normalized to the repository name Myster,
following the specification's A-001.

### Existing HTML prototype

The brainstorming prototype was found in the repository's local working tree:

- [Original conversation sketch](../../.superpowers/brainstorm/323797-1793918026/content/myster-conversations.html).
- [Standalone exported demo](../../.superpowers/brainstorm/323797-1793918026/export/myster-chat-demo/index.html).
- [Demo README](../../.superpowers/brainstorm/323797-1793918026/export/myster-chat-demo/README.txt),
  with interaction instructions and the limits of its simulated behavior.

The demo explores a server window with Chat, History, and Files tabs, an
independent room hierarchy, separate conversation tabs, drafts, history viewed
by “Opened” or “Interacted,” and room-associated calls. It uses sample data and
browser-local workspace state; it has no shared chat service. Calls, ringing,
camera behavior, summaries, and transcription are simulated. Sent sample
messages reset on reload. It is a UX reference, not evidence of a working
transport, durable history, or host-maintained read state.

These files are ignored by `.superpowers/.gitignore`; the links work in this
checkout but the prototype is not a tracked documentation artifact. A portable
copy can be placed under documentation if later required. Its summaries and
cross-server history/search affordances do not add requirements: general AI is
excluded, core search is host-local, and live media has its own baseline.

### Design input and authority

- **C1 — Maintainer's protocol description, 22 November 2026:** TCP connection
  section `6000`; a stream of typed Myster MessagePak objects; protocol controls;
  asynchronous bidirectional commands with a reply Boolean and correlation
  number; and typed one-way events. C16 later distinguishes that protocol capability
  from the normal endpoint role configuration.
- **C2 — Maintainer's server-core clarification, 22 November 2026:** an async core
  receives complete MessagePak objects and dispatches to a handler for each object
  type. Command handling dispatches again by command subtype. Handlers receive a
  context for interacting with server services. A `sendTextMessage` command can
  publish a new-text event to subscribers of the target conversation.
- **C3 — Maintainer's server-I/O proposal, 24 November 2026:** one thread waits
  for activity across connected TCP streams, receives objects for handler
  dispatch, and wakes to send outbound messages submitted through handler context,
  following the existing Myster UDP socket pattern.
- **C4 — Maintainer's framing clarification, 24 November 2026:** use the existing
  `writeMessagePack` format, which writes the encoded byte length with `writeInt`
  before the MessagePak bytes. An async receiver buffers the length prefix and
  then the indicated payload until one complete frame is available.
- **C5 — Maintainer's transport-refactor scope and planning request, 26 November 2026:**
  existing server handlers are blocking and most incoming connections encrypted.
  Plan the shared operator/connection/TLS refactor first, using the existing
  `MysterSocket` abstraction to preserve handler behavior.
- **C6 — Maintainer's transport/API refinement and scope reduction, 30 November 2026:**
  the future I/O owner should act as an actor processing bounded queued commands. Prefer
  direct partial writes that wait for one actor attempt and return a plaintext byte count;
  application buffering belongs above that layer. Retain only the channel/TLS socket and
  internal nonblocking-mode capability in CHAT-00. Remove unused AsyncStream service APIs
  until a production consumer and another design cycle justify them. BufferedOutputStream
  with TCP_NODELAY is a separate follow-up requiring a flush-boundary audit.
- **C7 — Maintainer's hosted-room sketch, 4 December 2026:** `ChatRoomManager`
  holds a `Map<ChatRoomId, ChatRoom>`. Each `ChatRoom` owns a `PersistentChatLog`
  interface to persisted messages and a `ChatMessageCache` for the last X messages
  recently requested or written. Follow-up confirms that stored-message editing
  and hard deletion must also update the cached representation. Storage format,
  cache policy, and threading are not selected by this sketch.
- **C8 — Maintainer's reply-conversation refinement, 4 December 2026:** accepts
  routing message operations through `ChatRoom`, cache-first reads, and persistence
  before cache updates and success/publication. A reply conversation uses the same
  room model with a different `ChatRoomId`. The maintainer tentatively proposes a
  parent relationship, a child-conversation reference on the replied-to message,
  and a richer identifying structure containing a possible UUID, path, and optional
  reply target. C9 settles the identifier/metadata split; C10 selects slash-path syntax.
- **C9 — Maintainer's identifier/metadata selection, 4 December 2026:** confirms
  a UUID-backed `ChatRoomId`, persisted `ChatRoomMetadata` containing the ID, path and
  optional `ReplyTo`, and a `ChatRoom` owning metadata alongside its log and cache.
  The manager remains keyed by the stable ID. C10 refines the path direction;
  storage encoding and resource-lifecycle contracts remain open.
- **C10 — Maintainer's path syntax and standard-library proposal, 4 December 2026:**
  use familiar `/foo/bar/baz`-compatible paths and reuse existing path facilities
  where appropriate. The maintainer suggests `java.nio.file.Path` as the value type;
  C11 subsequently selects an in-repository logical-path value instead.
- **C11 — Maintainer's portable-path direction and reuse investigation, 4 December 2026:**
  accepts a small in-repository path value and points to MessagePak and its MML
  predecessor as possible sources of reusable path handling. C12 clarifies that
  shared code is optional; the exact Java type remains an implementation-design detail.
- **C12 — Maintainer's chat/group path semantics and optional reuse, 4 December 2026:**
  adopt the MML/MessagePak distinction: a path without a trailing `/` identifies a
  chat; a path ending in `/` identifies a group. Code reuse is not mandatory because
  chat and serialization are different domains and their implementations may diverge.
- **C13 — Maintainer's uniform handler registry and correlated results, 5 December 2026:**
  a registry stores named handlers in `Map<HandleName, Handler>`. Commands interpret
  requests and produce results; event handlers perform work without a correlated result.
  `addCommand` registers an adapter around the command; `addHandler` registers the handler
  directly. The selected adapter calls `context.sendResult(request, result)`, leaving the
  context to construct and send the reply for that specific request invocation.
- **C14 — Maintainer's framing, command numbering and session controls, 5 December 2026:**
  confirms the normal four-byte Myster length prefix. Each command invocation carries
  a number echoed by its reply, allowing multiple outstanding commands. Either endpoint
  can send a disconnect object to announce closing the TCP stream. Keep-alive traffic
  supports finite socket/read timeouts while chat remains otherwise idle. Exact field
  names, number width, control encoding and timeout values are not selected here.
- **C15 — Maintainer's asynchronous client API, 5 December 2026:** sending commands
  follows standard Myster/Nuggu asynchronous conventions, like high-level UDP transactions.
  The repository's `MysterDatagram` / `PromiseFuture<T>` APIs supply that concrete pattern;
  chat method names and operation-specific result schemas remain to be designed.
- **C16 — Maintainer's endpoint roles and one-way handler model, 5 December 2026:**
  events and keep-alive are fire and forget at the framework level. Command result
  listeners are attached per invocation through `PromiseFuture`; incoming events need
  registered client handlers. Separate outgoing-command/reply and incoming-command
  execution paths follow the UDP transaction model. The normal client does not register
  command executors, and the normal server does not use command initiation. The similar
  endpoint structures can support either role when explicitly configured. Handler behavior
  and registered event interests are specific to each endpoint role; their event catalogs
  need not be identical.
- **C17 — Maintainer's protocol management, client model and local-send flow, 5 December 2026:**
  reuse Myster stream MessagePak serialization. Both endpoints schedule keep-alive at
  `SO_TIMEOUT / 2`. A new dedicated chat connection is opened by a stream-suite-style
  `connectToChat(...)` entry point returning a `ClientChatManager` with basic protocol
  functionality already installed. `new ChatPane(manager)` binds the view to that model.
  Posting shows a temporary message at the end immediately, then sends the conversation
  address and text. The command acknowledgement contains the message UUID; a message event
  with that UUID may arrive before or after the acknowledgement. Confirmed messages use
  the event timestamp for placement. C18 resolves the temporary matching question;
  timestamp encoding and failure/recovery details remain open.
- **C18 — Maintainer's acknowledgement ordering and temporary ghosts, 5 December 2026:**
  accepts temporary display of both the local entry and confirmed event if needed.
  Normal server sending should put the acknowledgement before the corresponding event
  on the sender's stream. Keep the temporary entry as a ghost until the event supplies
  the authoritative message. Retain the ack UUID approach; a client-generated message
  UUID or extra client send token is not required for immediate early-event matching.
- **C19 — Maintainer's pending-message ownership confirmation, 5 December 2026:**
  confirms that ghosts belong in `ClientChatManager`, with `ChatPane` reflecting model state.
- **C20 — Maintainer's server-scoped connected-people list, 5 December 2026:**
  the GUI displays people currently connected to the server, independently of text-room
  selection. Myster has connections to individual servers, with no network-wide
  available/unavailable state. Displaying this list is P1 / Must. Only an open chat
  connection qualifies; other service connections alone, access grants and past visits
  do not. A person is connected or absent for that server. Future voice participants
  have a separate list within their room. Requirements U14 / REQ-078 capture this scope.
- **C21 — Maintainer's roster command and events, 5 December 2026:**
  a client command returns the complete connected-people list in its response. Clients
  receive events when someone connects or disconnects. Each person object contains CID
  and name, both in the list and in those events. Operation names and encoding remain open.
- **C22 — Maintainer's person-icon command, 5 December 2026:**
  a separate command requests an icon for someone, with a square size up to 128 pixels
  and the formats the client understands. Image data is 32-bit, usually PNG-encoded.
  The maintainer confirms Should priority; requirements U15 / REQ-079 preserve the
  distinction from the P1 / Must roster.
- **C23 — Maintainer's conversation-file layout and date seeking, 6 December 2026:**
  store each conversation under its UUID filename, with an extension, in a conversations
  subdirectory of Myster's private data directory. A second file with the same UUID stem
  and a different extension contains metadata. The log has a length-prefixed MessagePak
  header, then sync markers alternating with length-prefixed MessagePak entries. Older
  entries precede newly appended entries. Sync markers let readers align after seeking
  near the file end or to a byte position during binary search by date. The illustrative
  marker is a run of dashes; escape occurrences in serialized data by inserting `Z`
  before the final dash. Validate a candidate marker by reading the next four-byte length,
  skipping that payload and checking for the next marker. Exact extensions, marker bytes,
  complete escape rules and final-entry handling are not yet fixed.
- **C24 — Maintainer's trailing-sync selection and escaping refinement, 6 December 2026:**
  confirms keeping a sync marker after the last entry. Initially considers escaping
  values before adding them to MessagePak, then proposes a custom writer taking serialized
  MessagePak bytes, applying the `Z` escaping and writing the resulting binary byte array.
  The reader reverses this. Whole-record escaping and exact framing are refined below;
  exact marker bytes and escape rules remain illustrative.
- **E1 — Repository evidence:** the stream section dispatcher, MessagePak
  codec/framing, TLS identity context, UDP selector/queue pattern, and server-link
  facilities linked below. The current TCP/TLS transport uses blocking streams.
- **Author proposals:** draft protocol field names, frame limits, correlation-number
  allocation rules, session mechanics, path canonicalization, and detailed storage/cache
  contracts are explicitly identified in §4–5 and the decision log. They are not
  additional maintainer confirmations.

## 2. Scope and intended experience

The core experience is a participant opening an existing Myster host, choosing
a room in a nested chat hierarchy, retrieving history, and exchanging persistent
text without joining live audio/video. Existing node identities identify both
the host community and participants. Chat groups and rooms are independent of
shared-file folders.

The complete experience also needs one-level reply conversations, authors editing
and hard-deleting their own messages, pasted images, titled links, Unicode,
rich-text composition, conversation search, persistent per-CID read state,
resume context, next-unread navigation, and room URLs. These remain Musts even
where this initial draft has not yet designed their mechanisms.

Configurable privileges/roles/access rules, private conversations, moderation,
and richer extensions retain their Should/Could priorities. Public MVP rooms
do not depend on implementing them. Live text-reader presence is not required.
C20 adds the P1 / Must server-wide connected-people list under REQ-078: actual chat
connections, independent of room selection, access lists or visit history. Connection
status is binary and meaningful only for that server. Future room-scoped voice
participants remain in the live-media epic. Person icons are a separate Should (REQ-079).

An eventual end-to-end flow is:

1. Discover or open the host through existing Myster discovery, bookmarks, or a URL.
2. Connect and enter chat section `6000`; establish the chat session.
   C17's connection entry point returns a ready `ClientChatManager`, which can then be
   bound to `ChatPane` independently of the transport setup.
3. Request room metadata, history, read state and the server's complete connected-people
   list while receiving live updates. Roster events report people connecting/disconnecting;
   changing text rooms does not change the host roster.
4. Submit commands for operations with results; consume events for notifications.
   C17 adds an immediate temporary entry for local sends; acknowledgement/event UUID
   reconciliation replaces it with the timestamp-ordered confirmed message.
5. Navigate rooms/reply conversations and update host-maintained read state.
6. On connection loss, show the disconnected state and reconcile with hosted
   history on reconnect. Replay, resubscription, and uncertain-send handling still
   need contracts; the object stream alone does not recover missed events.

This is the target flow, not an implemented or fully specified UX. Loading,
empty-room, error, cancellation, and restart behavior need further design.

## 3. Existing system and integration points

| Existing component | Verified behavior | Relevance to chat |
|---|---|---|
| [StreamConstants](../../src/main/java/com/myster/net/stream/StreamConstants.java) | Defines current TCP section numbers; none uses `6000`. | Add chat's section constant during implementation. Section `6000` is not a new listening port. |
| [ConnectionRunnable](../../src/main/java/com/myster/net/server/ConnectionRunnable.java) / [ConnectionSection](../../src/main/java/com/myster/net/server/ConnectionSection.java) | Reads a section number and runs a blocking section with void completion. | A future terminating chat section needs an explicit ownership-transfer integration; none is installed yet. |
| [ServerStreamHandler](../../src/main/java/com/myster/net/stream/server/ServerStreamHandler.java) | Sends and flushes the standard acceptance byte `1` before invoking the section body. | Reuse the existing section-entry convention; no MessagePak frames before acceptance. |
| [ServerFacade](../../src/main/java/com/myster/net/server/ServerFacade.java) | Registers connection sections. | Register the future chat handler through the existing server. |
| [MessagePak](../../src/main/java/com/myster/mml/MessagePak.java) | Existing MessagePack map/tree API and bounded decoder. | Reuse Myster's serializer rather than a second object serialization system. |
| [MysterDataInputStream](../../src/main/java/com/myster/net/stream/client/MysterDataInputStream.java) / [MysterDataOutputStream](../../src/main/java/com/myster/net/stream/client/MysterDataOutputStream.java) | Read/write MessagePak with a four-byte integer length prefix; the reader supports an explicit byte bound. | C4 selects this wire framing; async transport needs an incremental decoder rather than the blocking stream reader. |
| [MysterSocketFactory](../../src/main/java/com/myster/net/stream/client/MysterSocketFactory.java) / [ConnectionContext](../../src/main/java/com/myster/net/server/ConnectionContext.java) | The client factory uses STLS/TLS; the server context carries a caller CID when a TLS peer certificate was obtained. | Ground participant identity in the connection, with explicit handling for missing identity. |
| [AsyncDatagramSocket](../../src/main/java/com/general/net/AsyncDatagramSocket.java) | A selector loop receives packets, hands callbacks to an invoker, and sends from a concurrent queue whose producers call `selector.wakeup()`. | Existing model for separating I/O ownership from handler work and outbound submission. |
| [Operator](../../src/main/java/com/myster/net/server/Operator.java) / [ChannelMysterSocket](../../src/main/java/com/myster/net/server/transport/ChannelMysterSocket.java) | Accepts blocking SocketChannels and negotiates TLS with SSLEngine on the server. | Async handoff keeps the channel, engine and buffered bytes. Existing clients continue to use STLS and SSLSocket. |
| [Resource links](Myster%20Resource%20Links.md) | Existing server/type/file destinations. | Reuse server URLs; room/message/conversation destinations need design. |

See also [codebase structure](../codebase-structure.md). Legacy peer messaging in
`com.myster.message` is existing context, not proof of hosted-room chat support.

## 4. Chat object protocol

### 4.1 TCP section entry and lifetime

**Resolved from C1; [D-001](chat-decisions.md#d-001--tcp-chat-section):**
the connecting endpoint opens a TCP connection to the host's normal Myster
address and selects connection section `6000`. Once the section is accepted,
the connection carries chat objects for the lifetime of that chat session.
The peer roles remain TCP client and host/server even when the host initiates
an application command.

Proposed integration sequence, retaining existing TLS and acceptance conventions:

```text
TCP connection to existing host port
  -> existing STLS negotiation and TLS handshake
  -> writeInt(6000) over the upgraded stream
  <- standard section acceptance byte (1)
  <-> chat object frames, independently in both directions
  -> session termination and socket closure
```

An older host without the section follows the existing unknown-section rejection
path. The client must report unavailable chat rather than start reading object
frames after rejection. The eventual handler must end by closing its dedicated
connection; it must not leave a live chat reader while the outer dispatcher
resumes reading section integers. C6 selects this terminating/non-batchable lifetime;
the exact dispatcher handoff mechanism remains future design, not implemented behavior.

### 4.2 Serialization and object categories

**Resolved from C1; [D-002](chat-decisions.md#d-002--myster-messagepak-objects):**
each application object is one Myster `MessagePak` map serialized using the
existing MessagePack representation. The object's top-level type determines
its schema. This is a logical typed-object protocol, not Java object serialization.

| Object category | Meaning | Fields selected by |
|---|---|---|
| Keep-alive / ping controls | Maintain idle-session liveness with finite read timeouts; selected purpose from C14. | Control object type; exact exchange/fields remain open. |
| Disconnect | Either endpoint announces that it will close the TCP stream; confirmed by C14. | Control object type. |
| Command | An RPC-like request or its reply, initiated by either endpoint. | Command subtype, plus shared correlation fields. |
| Event | A notification with no command reply. | Event subtype. |

The control list is an initial list, not a frozen registry. Exact wire names or
numeric codes are undecided. A command's subtype and an event's subtype are
separate from the top-level object type.

**Framing selected from C4 and reconfirmed by C14, [D-005](chat-decisions.md#d-005--draft-envelope-framing-and-correlation-rules):**
reuse the wire format of `writeMessagePack` / `readMessagePack(maxBytes)`:

```text
[4-byte big-endian encoded byte length][one MessagePak map]
[4-byte big-endian encoded byte length][one MessagePak map]
...
```

TCP is a byte stream; a socket read is not an object boundary. Each direction
needs one frame decoder and serialized whole-frame writes so independent
senders cannot interleave bytes. The length counts only the encoded payload,
excluding the four-byte prefix. Each session's incremental decoder has two states:

1. **Length:** accumulate exactly four bytes, then decode the big-endian integer
   and validate it against the frame bound before allocating payload storage.
2. **Payload:** accumulate exactly that many bytes, then hand the complete frame
   to MessagePak decoding/dispatch and return to the length state. Any remaining
   bytes in the same input buffer can start or complete subsequent frames.

An incomplete prefix or payload stays buffered while the I/O loop services other
connections; it never waits synchronously for that frame to finish. The length
is a byte count, not a delimiter to scan for within the payload. On EOF, a partial
prefix/payload is truncated input, not an object to dispatch. With TLS, feed this
decoder the decrypted application bytes; TLS record boundaries are independent
of MessagePak frame boundaries.

Choose an explicit chat frame bound before
implementation; do not inherit the general reader's default as a product limit.
Encoded text uses UTF-8 under REQ-021; the persistent text format must also
preserve UTF-8 when storage is designed.

### 4.3 Bidirectional asynchronous commands

**Resolved from C1 and reconfirmed by C14; [D-003](chat-decisions.md#d-003--bidirectional-asynchronous-commands):**
a command has a command subtype, a Boolean indicating request versus reply,
and a correlation number linking the pair. The protocol can support an initiating
role at either endpoint. C16 selects the normal wiring: the client initiates commands,
and the server executes them and replies. The client has no command executors registered;
the server's initiating role is unused. Enabling the complementary roles later does not
require a different command envelope. Multiple requests can be outstanding, with replies
completing in a different order from their requests.

C14's command number identifies an invocation: command 1 receives reply 1, command 2
receives reply 2, even if reply 2 arrives first. It is distinct from the command subtype,
room identity, and persistent message identity. Exact key names and numeric width/range
are still open; `id` below is illustrative.

The Boolean means **is reply**, independently of the socket's role. In C16's normal
configuration requests travel client-to-server and replies server-to-client; C1's
reverse-direction capability remains available through explicit role registration.

Proposed common envelope; these field names and sample values are illustrative,
not assigned protocol identifiers:

```json
{"type":"command", "commandType":"exampleOperation", "reply":false, "id":41, "payload":{}}
{"type":"command", "commandType":"exampleOperation", "reply":true,  "id":41, "payload":{}}
```

The subtype defines operation-specific request/reply fields. `payload` is a
proposed grouping of those fields; flattening them into the map remains an
alternative. Result/error encoding and the concrete command catalog are open.

Proposed correlation rules under D-005:

- Each enabled initiating role allocates IDs for its outgoing requests and maintains
  its pending-request table. In the normal configuration that role is on the client.
  The wire integer width/range is still to be selected.
- A reply echoes the request ID and subtype. A received request goes to a command
  handler; a received reply goes to the local pending-request table.
- If initiation is enabled on both endpoints, they may independently use the same
  number. `reply` and the local pending table disambiguate the exchanges. This is a
  protocol capability, not the normal C16 endpoint configuration.
- Do not reuse an ID within a session, including after a timeout, so a late reply
  cannot complete a different request. Exhaustion ends the session rather than
  wrapping. A new session has a new pending table; IDs are not durable message IDs.
- Subtype mismatches, unknown/duplicate replies, request deadlines, and operation
  cancellation need explicit handling before freezing this contract.

Illustrative normal ordering, where A is the connecting client and B the host:

```text
A -> B  request id=41
A -> B  request id=42       (no wait for 41)
B -> A  reply   id=42
B -> A  reply   id=41
```

TCP preserves the byte order sent in each direction. Asynchronous completion
does not promise order across request/reply pairs, nor does it imply an
exactly-once application operation. The reader must continue receiving commands,
replies, controls, and events while handlers perform work; blocking the reader
waiting for a reply would defeat bidirectional RPC.
The same receive progress is necessary in normal client-initiated operation so replies,
events and keep-alive controls continue to be processed while commands are outstanding.

#### Asynchronous client command API

**Selected from C15; [D-015](chat-decisions.md#d-015--asynchronous-client-command-api):**
the client API returns `PromiseFuture<T>`, following the existing high-level
[`MysterDatagram`](../../src/main/java/com/myster/net/client/MysterDatagram.java)
transaction APIs. It returns without waiting for the remote reply and uses the same
result, exception, cancellation, and invoker conventions. This selects the client-facing
async contract; C13's server-side command adapter still invokes a command for its result.
C16 places this outgoing-command and reply-completion role on the normal client;
the normal server does not activate it. The result listener belongs to one invocation,
not to a permanently registered command executor on the client.

Illustrative lower-level shape; method/argument names and result schemas are not frozen:

```java
PromiseFuture<MessagePak> sendCommand(HandleName name, MessagePak arguments);
```

Higher-level operations can return their decoded `PromiseFuture<T>` results as UDP
operations do. The author proposes this mechanism for the selected API:

1. The session owner allocates the command number and registers its promise completion
   before making the request eligible for output. Queue/registration work must not perform
   blocking network I/O on the caller's EDT.
2. Send the framed command request. A received reply selects the pending completion by
   number and resolves it with the decoded result or error. Completion can be out of order.
3. A command timeout or connection failure resolves affected pending promises through the
   existing error path, with concrete error types/encoding to be designed. Keep connection
   liveness and per-command deadlines separate: keep-alive traffic is not a command result.
4. Cancellation follows [`PromiseFuture`](../../src/main/java/com/general/thread/PromiseFuture.java):
   it makes the result moot and does not promise remote work has stopped. Canceling one
   invocation must not close the shared session. Pending-entry cleanup and late replies
   must preserve correlation; no remote cancellation protocol is selected here.

Ordinary result/error listeners use the library's assigned invoker. The UDP reference
[`MysterDatagramImpl.sendPacket()`](../../src/main/java/com/myster/net/datagram/client/MysterDatagramImpl.java)
returns futures with `.useEdt()`; the author recommends matching that at the high-level
chat boundary, with `withInvoker(...)` for callers needing another context. Session/pending
state remains on its owner regardless of the public listener invoker. Exact admission,
disconnect/timeout errors, cancellation cleanup and default-invoker API details remain open.

### 4.4 Events

**Resolved from C1; [D-004](chat-decisions.md#d-004--typed-one-way-events):**
an event has a top-level event category and a separate event subtype determining
its remaining fields. Either endpoint can send it. It is a notification, not a
command/reply pair, and does not require a correlation number or RPC response.
C16 confirms the fire-and-forget framework contract: sending an event does not create
a pending command invocation or result promise. Receivers dispatch events to registered
handlers through the traditional callback/event path.

Illustrative author-proposed envelope:

```json
{"type":"event", "eventType":"exampleNotification", "payload":{}}
```

C1 examples include new-message notifications, a person pinging another person,
conversation/call invitations, and online/offline notifications. These are possible
event subtypes, not commitments to implement every feature. A user-facing ping
is distinct from a transport liveness ping. C20/C21 now select host-scoped chat connection
events for REQ-078; they carry a person's CID and name. Room-scoped voice presence and
media signaling remain in their own feature design.

C2 makes this concrete: a `sendTextMessage` **command** can cause a new-text
**event** to be sent to the target conversation's subscribers. See §4.7 for the
flow. The command's correlated reply is separate from that notification. Exact
wire schemas, subscription operations, event ordering, and duplicate/reconnect
reconciliation remain undecided. Events do not by themselves guarantee durable
delivery or replace hosted history.

#### Incoming events and endpoint roles

**Selected from C16; [D-016](chat-decisions.md#d-016--endpoint-roles-and-incoming-event-handlers).**
Both endpoints use similar framing, session, sending and incoming-handler machinery.
Command initiation and execution are separate roles, as in the UDP transaction system:

| Responsibility | Normal client | Normal server |
|---|---|---|
| Encode/send commands, decode replies, complete per-invocation promises | Enabled | Unused |
| Execute registered incoming commands and send their correlated results | Unregistered | Enabled |
| Dispatch incoming events and session controls to registered handlers | Enabled | Enabled |

Client and server supply their own handler implementations, registrations and context
bindings. The registry/dispatch abstraction is shared; each role registers the event
types relevant to its responsibilities. Some control types can be common without making
the application event catalogs identical. The concrete event lists remain to be designed.

The client registers handlers for server events. Those registrations handle unsolicited
updates independently of outstanding commands. A command reply instead looks up the
pending invocation by number and completes its existing `PromiseFuture`; it does not
require registering that command's server-side executor on the client.

Common incoming dispatch distinguishes command replies, new command requests, and
events/controls before selecting their destinations. Named event/control handlers can
use the same handler/registry abstraction as the server, with client-appropriate context
and invoker dispatch. Host conversation services are bindings of the server execution
role, not prerequisites for client event handling. Handler registration lifetime/removal
and exact client context types remain API details.

Either complementary command role can be installed explicitly if a future consumer
needs it. The normal client does not accept incoming commands through an implicit
fallback executor. Unsupported-request behavior stays under the protocol error policy;
such a request must not be mistaken for a reply completing a pending promise. Shared
structure does not require activating unused command machinery on both endpoints.

### 4.5 Protocol controls

**Purposes confirmed by C14.** Keep-alive and disconnect objects operate at session
level and use the same framed MessagePak stream as other objects.

- **Disconnect:** either the server or client announces that it will close the TCP
  stream. It is a notification of shutdown; C14 does not select a separate acknowledgment
  exchange. Drain policy, pending-command disposition, reason fields, and close deadlines
  still need a concrete lifecycle contract. Socket closure must also be handled when no
  disconnect object arrives.
- **Keep-alive:** send fire-and-forget control traffic during otherwise idle periods so finite
  socket/read timeouts can coexist with a long-lived chat connection. The exchange shape
  (including any ping/response controls) remains open. C17 selects the timer interval
  on both endpoints as half the configured socket/read timeout. C16
  selects plain handler dispatch with no per-command promise or pending command number
  allocated for keep-alive. If a control handler emits another control object, that is
  still a control exchange, not the command invocation/result API. The author
  proposes sending before the peer's idle deadline and scheduling this independently of
  slow command/storage work. Keep-alives must preserve frame ordering and do not complete
  or extend a particular command's result deadline merely by arriving.

Blocking stream integration must retain its read-timeout behavior; the future selectable
I/O owner needs explicit deadline handling. For a positive finite timeout `T`, schedule
keep-alive at `T / 2`, through the protocol/session owner rather than blocking command work
or Swing callbacks. Cancel its scheduled work when that session closes. The existing
[`Timer`](../../src/main/java/com/general/util/Timer.java) dispatches on the EDT by default;
its default callback path must not make keep-alive depend on UI responsiveness.

The rule assumes both peers use a compatible receive-timeout budget. Accepted sockets and
outgoing TLS currently both configure 120 seconds, but the permanent chat timeout value
and any negotiation/configuration policy are not selected. Different peer deadlines and
disabled/infinite timeout settings still need explicit behavior. Normal finite-timeout
sessions send periodically at `T / 2`. A disabled timeout must not create a zero-period
timer. These details do not reopen C17's half-timeout cadence for finite chat sessions.

Do not confuse these objects with outer Myster section numbers `1` and `2`:
after entering section `6000`, controls are MessagePak objects on that session.

Session version/capability negotiation, unknown object/subtype policy, required
field validation, error responses, and limits also remain open. The illustrative
JSON above represents maps for review; the wire representation is MessagePack.

### 4.6 Async server core and handler context

**Selected direction from C2/C13/C16; [D-007](chat-decisions.md#d-007--async-dispatch-and-handler-context):**
the server core reads complete MessagePak objects from the chat connection and
dispatches them through a registry with one handler for each supported top-level
object type. Named command requests and events use a common handler registry, with
commands adapted to the same handler shape during registration. Handlers receive a
context through which they interact with the rest of the server.

This is the server view of the common incoming machinery. C16 enables command execution
on the normal server and event/control handlers on both endpoints. The pending-command
reply route below is active only when a command-initiating role is configured; normal
server operation does not need that role.

```mermaid
flowchart TD
    TCP[Chat TCP connection] --> Decode[Read and decode one complete MessagePak]
    Decode --> Dispatch[Dispatch by object type]
    Dispatch --> Controls[Ping, response, disconnect handlers]
    Dispatch --> Command[Command handler]
    Dispatch --> Event[Event handler]
    Command --> Kind{Reply?}
    Kind -->|Yes| Pending[Complete pending request when initiator role is enabled]
    Kind -->|No| Subtype[Named handler registry]
    Event --> Subtype
    Subtype --> Send[sendTextMessage command adapter]
    Subtype --> Other[Other command adapters and event handlers]
    Send --> Services[Server services through handler context]
    Other --> Services
```

The receive path handles framing and decoding; the dispatcher selects handlers;
command handlers implement operations using server services. Handler work must
not hold up reception while waiting for storage, another command's reply, or an
outbound subscriber. C3 refines this direction to a shared I/O thread across chat
connections, with handler execution separated from that thread; see §4.8.
The handler executor and future API remain implementation choices to settle
with the lifecycle and queue contracts.

The command object handler first distinguishes replies from requests. Replies
complete the session's pending requests; they do not invoke a command as a fresh
operation. Requests and events resolve their named operation in the common registry.
Every supported control type has its own
handler; unsupported types follow the still-open unknown-type policy.

#### Uniform handler registry and command adapter

**Selected from C13; D-007.** The registry stores `Map<HandleName, Handler>`.
A handler receives the incoming message and chat context and has no returned result.
`addHandler` stores a handler directly, including an event/control callback or an
operation managing its own reply. `addCommand` wraps a command returning
an operation result in a handler with this behavior:

```java
(request, context) -> {
    var result = command.invoke(request, context);
    context.sendResult(request, result);
}
```

The command returns operation data. The selected `sendResult(request, result)` call
builds the correlated command-reply envelope and submits it through the originating
session's serialized writer. It uses the original request's correlation ID and command
subtype, marks the object as a reply, and attaches the operation result. Exact field
names and result/error encoding remain under D-005; the adapter does not need a
separate public reply-builder call. Events registered directly have no automatic
correlated reply.

C18's posting flow needs acknowledgement before event publication. The author proposes
registering `sendChatMessage` as a direct `Handler`: persist the message, call the existing
`sendResult(request, ack)` and then publish its event. This uses the common registry and
context without a new generic post-reply abstraction. Ordinary value-returning commands
retain the adapter above. The exact registration/API implementation remains a local choice.

The client uses the same direct-handler mechanism for incoming server events and controls;
it does not call `addCommand` for host operations in the normal configuration. Outgoing
request encoding/reply decoding belongs to its separate initiating role under D-015/016.

A registered command object may serve multiple simultaneous invocations. The original
request and session identify the invocation being answered. Keep the request stable
through handling/completion and pass it explicitly to `sendResult`; a mutable shared
"current request" field would not preserve that binding for overlapping work. A later
asynchronous completion must retain the same request/session binding. The synchronous
lambda illustrates adaptation and does not select an executor or future-returning API.

Top-level replies still complete pending requests before operation dispatch. Operation
name/category scoping must keep command and event registrations unambiguous; exact
`HandleName` representation, duplicate-registration behavior, and unsupported-operation
policy remain protocol/API details. Expected command failures need correlated error
results when D-005 defines them. Handler execution and failure-isolation policy remain
open; this sketch does not install a catch-all exception wrapper.

#### Context responsibilities

The correlated-result operation is selected from C13. The remaining capability/API
details refine C2's server-integration context:

| Capability | Purpose |
|---|---|
| Session and participant identity | Identify the caller and originating session using the connection's trusted identity. |
| Request/reply and outbound object submission | `sendResult(request, result)` sends a correlated reply through session-owned output. Event/control sending is fire and forget. Command initiation belongs to the separately configured initiating role; it is unused on the normal server. |
| Conversation/message services | Resolve conversations and perform host-side reads/mutations through the domain service boundary. |
| Subscription/event publication service | Publish a conversation event to its subscribed sessions without a command handler walking raw sockets. |
| Session lifecycle/cancellation | Detect closure and release work/subscriptions associated with that session. |

This chat-handler context is conceptually distinct from the existing
`ConnectionContext` used to enter a section. It can be constructed from that
context plus chat services. `ChatContext` is a working name; C13 selects the request-aware
`sendResult` call, while exact message/result types and other method signatures remain open.
Per-request subtype/ID metadata accompanies request handling so asynchronous
completion replies to the originating exchange. Shared services remain host-owned;
per-session state remains session-owned. The receive loop hands off ownership of
each decoded object and must not mutate it while a handler uses it.

Outbound replies, controls, and events go through each recipient session's
serialized writer. Proposed bounded work/output queues keep slow handlers or
recipients from consuming unbounded memory. Queue sizes, overload policy,
per-conversation mutation ordering, and isolation of handler failures remain
explicit design tasks; async dispatch alone does not define them.

### 4.7 Conversation subscriptions and text publication

**Selected direction from C2; [D-008](chat-decisions.md#d-008--conversation-subscriptions-and-text-events):**
conversation subscriptions determine the live recipients of a new-text event.
The `sendTextMessage` handler uses its context to interact with host conversation
services and publish that event to people subscribed to the target conversation.

The following is a proposed detailed flow around that selected direction;
`sendTextMessage` is the maintainer's example name, not a frozen wire schema:

1. The core decodes a command object; the command handler routes its request to
   the `sendTextMessage` handler using the command subtype.
2. The handler uses its context to identify the caller, resolve the conversation,
   and validate the content and operation. Any implemented access restrictions
   apply here; public-room MVP does not require the optional privilege system.
3. The conversation service accepts and persists the message with its host-side
   identity and authorship through the owning room's log/cache coordination. C8 selects
   persistence before cache updates and success/publication; the precise storage
   commitment and failure contract remain open under §5.2.
4. Queue the correlated acknowledgement, containing the accepted message's UUID, through
   `context.sendResult(originalRequest, ack)` before publishing the corresponding event.
   C18 selects this normal ordering on the sender's session. A direct posting handler
   is the author's proposed way to express it using the existing registry/context API.
5. Publish the accepted message through the context's subscription service, which enqueues
   a new-text event for each eligible subscribed session. The sender receives it through
   its active conversation subscription. Expected acceptance/storage failures need a
   correlated error result under the still-open error schema and produce no new-text event.

Command success means host acceptance, not acknowledgment from every subscriber.
Publishing must not wait for all recipients to read their sockets. The result
must be queued before the corresponding event on the sender's serialized stream. Client
state reconciliation still handles either callback order under C18. This does not order
network delivery across different subscribers' connections. Exact event schema and failure
recovery still need design. Disconnect after acceptance can still leave the sender uncertain
about its command result. Publication
or sender-output failure must not reinterpret an accepted stored message as uncommitted;
history/reconnect recovery and any publication retry need their own concrete contract.

Propose a host subscription service mapping conversation identities to active
chat sessions. Subscription is distinct from the per-CID read state, optional
room permissions, and joining live media. Being subscribed does not itself mark
messages read or make a participant a live-media member. Remove session-scoped
subscriptions on disconnect; reconnect must establish subscriptions again and
reconcile history. Subscription commands, initial history/live handoff, permission
revocation when controls exist, and slow-recipient recovery remain open contracts.

### 4.8 Shared TCP I/O actor and layered stream API

**Selected direction from C3/C6; [D-009](chat-decisions.md#d-009--shared-server-io-loop),
[D-010](chat-decisions.md#d-010--actor-ownership-and-direct-partial-writes) and
[D-011](chat-decisions.md#d-011--transport-only-implementation-boundary).**
This is the target design for a later cycle, not an implemented async service. CHAT-00 retains
only channel acceptance, the encrypted blocking socket and a package-private quiescent mode
switch with shared TLS record state. AsyncStreamService/Session/Handler and the experimental
section-result wiring are removed because no production operation consumes them.

#### Current transport foundation

Operator accepts physically blocking SocketChannels. ConnectionRunnable performs STLS and
optional peer authentication through ChannelMysterSocket/SSLEngine, and existing handlers use
blocking MysterSocket streams. A same-package driver can retire stream I/O, switch the channel
to nonblocking mode and retain the channel, TLS engine, peer identity and buffered bytes.
No selector, callback executor or admission service starts as a result. Closing the socket
still closes the channel after switching; a nonblocking driver owns any orderly TLS close.
Existing section dispatch does not transfer ownership yet. See the
[transport summary](../impl_summary/server-channel-transport.md) for its measured coverage.

#### Future I/O actor

One I/O thread owns mutable state for its registered connections: channel I/O, selector
interests, TLS progress and connection lifetime. Other threads submit short commands rather
than changing session flags/queues and asking the I/O thread to infer the operation. Enqueue
before selector.wakeup(); the owner executes the command when it services the mailbox.
Registration, write attempts, close requests and worker-completion results follow this path.
The mailbox is internal to the transport, not an executor for arbitrary application code.

Every command has bounded work and bounded outstanding admission. The loop services commands
and ready channels fairly with per-turn/per-connection budgets; a continuously replenished
mailbox must not defer network readiness indefinitely. There is no deliberate batching timer
or requirement to wait for a full buffer. A programmer must not submit an actor command that
blocks on another command, a callback or network readiness.

TLS delegated tasks, bandwidth waits, storage and application handlers stay on workers. Their
results return as commands, and the actor applies them only if the connection is still live.
Per-session callback ordering and cancellation stay explicit. Workers do not mutate actor-owned
TLS buffers or connection queues. Retained transport progress is different from cross-thread
notification flags; real TLS/EOF/partial-record state still exists under one owner.

#### Future direct partial-write contract

The selected low-level direction is a synchronous rendezvous with the I/O actor for one
bounded nonblocking attempt, conceptually returning a count from write(ByteBuffer). The caller
waits for that command to execute, not for the entire source to be sent or for the peer to read.
A large source is allowed; the attempt consumes a bounded prefix and returns the plaintext
count, possibly zero, advancing the source position by that count. It does not retain the
caller's source after returning or copy whole application submissions into an outbound queue.
The caller or a higher layer retains and retries the remaining suffix on writable notification.
This replaces the removed experimental all-or-nothing ACCEPTED/FULL/CLOSED submission design.
Names and the final public interface are not frozen before the next design cycle.

For TLS, the count is plaintext consumed by encryption, not ciphertext handed to TCP. A
partially written encrypted record remains in bounded transport-owned storage and must drain
in order. The actor cannot touch the caller's source after a normal, interrupted or failed
call returns. Calls from the actor itself execute directly rather than enqueue-and-wait;
no caller holds a lock needed by the actor while waiting. Exact interruption, shutdown,
error/admission and bandwidth-grant semantics must be settled and tested in that next cycle.
The scheduling round trip is an accepted design tradeoff for the intended chat workload,
not an established performance improvement.

#### Higher-level chat/object layer

A separate layer assembles the four-byte big-endian length prefix and N payload bytes,
validates N before allocating, and handles partial/coalesced input. It dispatches complete
MessagePak objects and manages ordered frames, retries, bounded application output, correlation,
subscriptions and liveness. Message encoding/batching belongs here, so fields can be assembled
before one transport call. A partially sent frame remains the active frame until complete;
other producers cannot interleave a new frame into its suffix.

Chat section 6000 is terminating/non-batchable: after successful ownership transfer the
blocking dispatcher never reads another section integer on that connection. Chat termination
closes it. The future integration must explicitly transfer cleanup/events and preserve the
standard section acceptance before any chat data; it cannot just leave the old dispatcher
running. No new public section or handoff result type is installed by CHAT-00.

#### Separate buffered-output follow-up

C6 also identifies BufferedOutputStream above TLS with TCP_NODELAY enabled as the next shared
transport investigation ([D-012](chat-decisions.md#d-012--explicit-buffered-output-follow-up)).
This is independent of implementing the actor. Audit every request/reply dependency and
mid-section read, section completion, queue update, transfer tail, error and close path before
adding buffering globally. Java flush drains the application buffer; it does not force TCP
transmission. The Linux TCP_NODELAY toggle has a documented pending-output flush side effect,
but equivalent behavior is not established on macOS/Windows and is not a portable flush design.
No buffering or socket-option toggle change is part of CHAT-00.

## 5. Remaining architecture and design boundaries

These are retained obligations and starting boundaries, not completed component designs.

### 5.1 Session identity, execution, and recovery

**Author proposal, [D-006](chat-decisions.md#d-006--session-identity-and-execution-boundary):**
use the existing TLS identity path. Resolve participant identity from the peer
certificate/context, not a self-asserted CID inside a message. A known target host
should be checked against its expected identity using existing facilities. The
chat handler needs an explicit missing-identity policy; normal authorship,
own-message mutation, and per-CID read state depend on a trustworthy identity
even before optional privileges exist.

The async server core, handler registries, and handler context are selected in
§4.6; §4.7 adds subscription-based event publication and §4.8 selects the shared
server I/O loop. Each endpoint still needs a session owner for socket lifetime,
receive/output, and pending requests.
Network I/O and command work run away from Swing's EDT; UI updates marshal to it.
Queue bounds, backpressure, worker ownership, cancellation, shutdown cleanup,
and stale-session UI results still need design. A disconnect must release pending
callers, session subscriptions, and resources. Reconnect needs reconciliation
rather than blindly replaying pending mutations whose result may have been lost.

#### Chat connection factory and ownership

**Selected boundary from C17; [D-017](chat-decisions.md#d-017--chat-connection-and-client-model).**
A stream entry point opens a new dedicated connection and returns `ClientChatManager`
with the command initiator, reply matching, basic incoming event/control handlers and
session keep-alive ready before UI binding. The manager owns the resulting protocol
session; constructing `ChatPane(manager)` binds a view to its state.

The maintainer's `StdStreamSuite.connectToChat(...)` spelling is a sketch. The existing
codec class is `StandardSuiteStream`, exposed to feature code through `MysterStream`.
The author proposes `MysterStream.connectToChat(params)` delegating to the section helper,
following the repository's [stream facade convention](../conventions/myster-important-patterns.md#stream-protocol-facade-and-blocking-calls).
Connection setup stays blocking on a caller-owned worker and throws `IOException`;
UI callers can wrap it with `PromiseFutures.execute(...)` and attach the resulting pane
on the EDT. The manager's subsequent command API remains asynchronous under D-015.

Connection setup must transfer socket ownership to the manager after section acceptance.
The generic open/call/close `MysterStream.doSection(params, ...)` helper closes its socket
on return and cannot retain the chat session unchanged. Failure before ownership transfer
closes the partially established connection. Closing the manager ends the session,
cancels keep-alive work, releases handler bindings and resolves remaining pending callers
under the eventual lifecycle/error contract.

An author-proposed client transport can retain the current TLS/blocking stream path with
background receive/output work; C3's shared server I/O actor does not require a client
selector conversion. Client model mutation and handler delivery need one defined owner,
while socket waits remain off the EDT. Exact worker, invoker and shutdown mechanisms
remain open. View binding must not start a second reader on an already active session.

#### Server connection roster

**Selected from C20/C21; [D-019](chat-decisions.md#d-019--server-scoped-connected-people).**
REQ-078 is P1 / Must. Each host owns its current chat-connection roster; an open
chat connection qualifies a person for that host's list. Access grants, earlier visits,
file transfers and other service connections alone do not. Text-room subscriptions
do not determine membership. The same person can be connected to one host and absent
from another; there is no global Myster availability state or additional away/idle
state for this list. Future room voice participation is separate (companion REQ-030).

The selected protocol is:

1. A client sends a command requesting the complete current list. The correlated
   response contains person objects with CID and name, using the normal command-number
   matching and `PromiseFuture` path.
2. Server events notify clients when people connect or disconnect. Both kinds contain
   the person's CID and name. These are one-way events, independent of room subscriptions
   and command-result promises.
3. `ClientChatManager` mirrors that host's list and notifies its bound views. `ChatPane`
   displays that state across text-room changes. Reconnect obtains a fresh complete list;
   a previous session's list cannot establish current connections.

The author proposes tracking active chat sessions by verified participant CID at the
server session boundary, outside `ChatRoom` and its persistent log/cache. Multiple
sessions for one CID would yield one person entry: first admission adds it, last
session removal removes it. Names are display metadata; CID supplies identity. Normal
close and detected connection loss remove sessions. Exact admission/removal points,
failure-detection timing, name sourcing/changes and missing-identity policy remain open.

The author proposes one owner sequencing roster changes, snapshot capture/reply queueing
and event queueing, so the reply precedes changes after that snapshot on each recipient's
stream. The client must install snapshots and apply events in that order on its model
owner; independently scheduled promise callbacks must not overwrite newer events with
an older snapshot. This consistency mechanism, initial-load/error behavior and exact
schemas still need design. It does not require a permanent-membership database or a
new network-wide presence service.

#### Person-icon command

**Selected from C22; [D-020](chat-decisions.md#d-020--person-icon-retrieval).**
REQ-079 is a Should. A separate client command requests a person's icon, specifying
the target person, a square size up to 128 pixels and the formats understood by the
client. Icons use 32-bit image data, normally PNG-encoded. The response must identify
and use an understood encoding. Exact field names, image-byte representation and
format identifiers remain open.

The CID/name roster remains usable while optional icon requests are pending or absent.
Icons do not need to travel in every roster snapshot/event. The author proposes keeping
icon results in client model state keyed by person and requested representation, so
views share results. Source/storage, resizing, missing-icon/no-common-format responses,
cache invalidation and bounded decoding still need design; no icon-upload or editing
workflow is selected here.

### 5.2 Hosted domain and persistence

#### Selected room ownership

**Selected from C7; [D-013](chat-decisions.md#d-013--room-registry-and-per-room-logcache-ownership):**
the host keeps a room registry, with persistent-message access and a bounded recent-message
cache owned by each room. The sketch describes ownership, not a complete Java API:

```java
class ChatRoomManager {
    Map<ChatRoomId, ChatRoom> rooms;
}

class ChatRoom {
    PersistentChatLog log;
    ChatMessageCache cache;
}
```

`ChatRoomManager` maps room identities to their room objects. `PersistentChatLog` is the
interface through which a room accesses persisted messages. C23 now selects UUID-named
conversation files and a sync-delimited record layout behind that interface, described
below. `ChatMessageCache` holds a bounded working set
of messages recently requested or written. Evicting a cache entry does not delete persisted
history or introduce automatic age-based retention under REQ-012. C7 also confirms that
edits and deletions must update the cache, so later reads cannot serve the old content.

#### Selected store/cache coordination

**Selected at flow level from C8; D-013.** Callers use the room to coordinate
persistence and caching. Exact method signatures and concurrency mechanics remain open:

- Callers read or mutate messages through `ChatRoom`, which coordinates its log and cache.
  A cache hit supplies a read; a miss loads from the log and fills the cache.
- A successful write first stores the message through the log, then updates the cache and
  makes the accepted message available for §4.7's publication flow. A failed store must
  not populate the cache with an accepted message or produce a success/event. The precise
  storage commitment and publication-failure contract remain open.
- An edit replaces or invalidates cached content. A hard deletion removes cached content
  along with persisted content; any retained deleted-parent indicator contains structure,
  not the deleted message body. Reads and mutations need a defined order so an earlier
  history read cannot refill the cache with content superseded by an edit or deletion.

#### Conversation files and seekable record framing

**Selected from C23/C24; [D-021](chat-decisions.md#d-021--conversation-files-and-date-seeking).**
Use the existing private-data root from
[`MysterGlobals.getPrivateDataPath()`](../../src/main/java/com/myster/application/MysterGlobals.java),
with a conversations subdirectory. Each conversation, including a reply conversation,
has a log file and a metadata sidecar sharing its UUID stem. Extensions remain to be chosen:

```text
<Myster private data>/conversations/
    <conversation UUID>.<log extension>
    <conversation UUID>.<metadata extension>
```

Logical chat paths belong in metadata; they do not determine disk directories or filenames.
The sidecar is the selected location for persisted conversation metadata from C9. Its
encoding, update protocol and consistency with log creation remain open. Header fields
are also still to be chosen; the log header and metadata sidecar are distinct.

The selected log shape is:

```text
[header length][escaped header MessagePak bytes]
[SYNC][entry length][escaped entry MessagePak bytes]
[SYNC][entry length][escaped entry MessagePak bytes]
...
[SYNC]
```

**Trailing sync selected from C24.** The final sync terminates the last complete entry;
it is not an empty entry. An empty log contains its header followed by a sync. To append,
the existing trailing sync becomes the new entry's starting boundary: write its length
and payload, then another trailing sync. This preserves the same validation rule for the
newest entry. Interrupted-append handling still needs an explicit recovery contract.

**Whole-record codec proposed from C24:** the author recommends a custom record writer
and reader with this order:

```text
write: MessagePak -> serialize -> escape bytes -> [stored length][escaped bytes]
read:  [stored length][escaped bytes] -> unescape bytes -> deserialize -> MessagePak
```

Lengths use four bytes as in the normal Myster convention. In this proposal the escaped
byte array is written directly after that length; header and entries use the same payload
codec. Unescaping before MessagePak decoding restores its original bytes and internal
lengths. This handles strings, raw binary fields and numeric arrays without transforming
the values held in the model. Escaping values before constructing MessagePak can also
preserve its field lengths, but would require covering every relevant field/serialized
representation; C24's whole-byte alternative puts that responsibility in one codec.
Chat content can contain the marker's original sequence; only its stored representation
must avoid an unescaped marker. This storage layer does not change shared MessagePak
serialization or network framing.

**Implication of C23's skip check:** each stored length counts the physical payload bytes
after escaping, excluding the length itself and sync markers. Otherwise skipping that
many bytes would not reach the next delimiter. Exact byte order, length bounds and byte
stuffing must be frozen together in the disk codec.

**Author proposal for reversible escaping:** if the marker were twelve `-` bytes, insert
`Z` after every eleven consecutive payload dashes, including when the following original
byte is already `Z`. Thus twelve original dashes become `-----------Z-`, while the literal
input `-----------Z-` becomes `-----------ZZ-`. The decoder removes only those inserted
bytes. Escaping only a complete marker would map those two distinct inputs to the same
stored bytes. The exact marker remains illustrative; final codec rules must also handle
long runs, all binary payload values and matches spanning framing boundaries.

For a candidate marker at byte offset `p`, let `S` be the marker width and `L` the following
four-byte stored length. The next marker should be at `p + S + 4 + L`. Reject impossible
lengths, overflow and out-of-file positions before seeking/allocating, then check that
boundary and decode the unescaped record. A matching next marker is a structural check,
not an integrity checksum. C24's trailing sync lets the same check validate the newest
entry. Reaching EOF immediately after the terminal sync is a clean boundary, rather
than a request to read another entry length.

Date seeking requires the stored search date to be nondecreasing in file order. Binary
search seeks to a byte position, scans forward to a validated record, reads its date and
narrows the range. Equal dates need a defined boundary rule and the search must continue
making progress after alignment. Reading recent history seeks back from the end and
finds a valid boundary; the backward window must grow if it begins inside a larger record.
Timestamp representation, assignment/clock rollback, and paging at equal dates remain
open. This gives a concrete route to dated history reads; it does not define full-text
search or per-CID read state.

New messages append in chronological order. Editing and hard deletion still need a
physical mutation strategy compatible with date seeking: appending a deletion record
alone would retain the original content and would not satisfy REQ-018. Rewrite/compaction
or another physical-removal mechanism has not been selected. Concurrent readers need a
defined complete-record boundary while an append is in progress. Interrupted writes,
metadata/log creation consistency, and what persistence must complete before an ACK
remain storage contracts to settle, rather than guarantees supplied by the marker.

#### Reply conversations and identifiers

**Room/reply model and identifier/metadata split selected from C8/C9;
[D-014](chat-decisions.md#d-014--reply-conversations-and-identifying-structure).**
A top-level room and a reply conversation both use `ChatRoom`, each with a distinct
identity and its own log/cache collaborators. The manager can resolve either kind.
Using the same class does not make reply conversations ordinary group-hierarchy entries.

The selected metadata has a single optional reply-target reference containing both
the parent conversation identity and the parent message identity:

```java
record ReplyTo(ChatRoomId parentRoomId, ChatMessageId parentMessageId) {}
```

An ordinary room has no reply target. A reply conversation has one, pointing to a
top-level message in its parent room. Creation enforces REQ-016's single reply level;
using a reusable room class does not enable replies-to-replies. The parent message
exposes an optional child-conversation identity, so clients can discover and open
the reply conversation under REQ-067.

Propose persisting the parent/child association once, with reverse lookup for the
parent message's child reference, rather than independently editing two links. Enforce
at most one child conversation for a given parent message. Deleting the parent body
retains its structural message identity and the association; the child's log/cache
remain available under REQ-070. The storage/index representation and atomic creation
and deletion contracts remain to be designed.

C9 selects a small UUID-backed `ChatRoomId` and persisted room metadata containing
the ID, logical chat path, and optional reply target. The room owns that metadata
alongside its log and cache:

```java
record ChatRoomId(UUID value) {}

record ChatRoomMetadata(ChatRoomId id, ChatPath path, Optional<ReplyTo> replyTo) {}

class ChatRoom {
    ChatRoomMetadata metadata;
    PersistentChatLog log;
    ChatMessageCache cache;
}
```

This is the selected data shape. C23 selects the UUID-named metadata sidecar; its encoding
and operational methods remain open.
The manager remains keyed by `ChatRoomId`; metadata carries the persistent description
needed to reconstruct a room and its reply association. Additional properties can be
added when a requirement needs them. A separate rich identifier duplicating metadata's
fields is not selected. Loading metadata need not load every room's message history;
startup, metadata/log consistency, and lazy resource opening still need contracts.

Recommend the child metadata's `replyTo` as the authoritative parent association, with
reverse lookup supplying the parent's child-conversation reference. The actual persistent
schema and index representation remain open. Use stable UUID identity for manager lookup
and equality; a path change must not silently create a different identity.

#### Hierarchy paths

**Selected from C10–C12; D-014:** use a small in-repository logical-path value with
familiar slash-separated syntax. The trailing slash identifies the hierarchy entry's kind:

| Path | Kind |
|---|---|
| `/` | Root group |
| `/foo/bar/` | Group |
| `/foo/bar/baz` | Chat |

Groups contain groups and chats under REQ-011. A chat's metadata uses a chat path;
group metadata and child indexing still need design. These are logical hierarchy
paths, independent of filesystem locations. `ChatPath` remains the domain name in
the sketch; the exact Java type and representation are local design details.

The trailing slash is meaningful in parsing, comparison, canonicalization, persistence,
and protocol serialization. It must not be stripped in a way that collapses group and
chat paths into the same value. The implementation may retain the slash or represent
the kind explicitly alongside the segments. Later validation must preserve the kind
through a path round trip and distinguish a group lookup from a chat lookup.

**C12 adopts the semantics, with optional code reuse.** Chat may share, adapt, or use
MessagePak/MML parsing as a reference. There is no requirement for one common path type
or parser; the two domains can evolve independently. Native filesystem Path rules do
not define chat-name parsing or comparison.

Repository inspection found reusable lexical handling, rather than a public path value:

- [`MessagePackSerializer.parsePath()`](../../src/main/java/com/myster/mml/MessagePackSerializer.java)
  is package-private and returns `String[]`. It requires a leading slash, rejects empty
  input and doubled slashes, represents `/` as zero segments, and strips a trailing slash
  before splitting names. Serializer methods separately enforce branch/leaf rules.
- [`MML.parsePath()` and its private `PathVector`](../../src/main/java/com/myster/mml/MML.java)
  perform similar validation/tokenization. MML retains an empty final token to distinguish
  a branch path ending in `/` from a leaf path. The private mutable vector is not a
  drop-in shared immutable value. Neither parser applies filesystem-style `.`/`..`
  normalization.

If shared validation/segmentation proves useful, it can be extracted while preserving
existing MessagePak/MML string APIs and error/branch/leaf behavior. Directly reusing the
MessagePak splitter alone would lose the trailing-slash distinction, so the chat value
must retain that information. A separate small implementation is equally valid under C12.
The existing
[`TestMessagePackSerializer`](../../src/test/java/com/myster/mml/TestMessagePackSerializer.java)
covers malformed paths, root directories, nested names, and branch/leaf operations; any
extraction must preserve those behaviors. A broad serializer rewrite is not a chat prerequisite.

Chat canonicalization/name rules, group persistence, and behavior of existing
links if a path changes remain open. No rename/move feature or path redirect is selected.

#### Remaining domain design

Design the host's independent group/room hierarchy, message identifiers, room identifier
encoding, conversation/message records, and the storage schema for room metadata and reply
associations. Settle D-014's path name/normalization rules and persistent metadata representation.
Define cache keys, capacity and eviction, the history/mutation API, per-room mutation ordering,
and room loading/closing across host restart. The map does not settle whether all room
objects remain loaded or acquire resources only when used.

Author hard deletion must remove actual content/images while preserving reply structure;
optional moderator removal retains hidden content. Define storage, transactions, image
ownership/cleanup, restart behavior, and migrations together. C23 selects conversation
log/metadata files and sync-delimited MessagePak records; exact codec, metadata encoding,
mutation and recovery mechanisms remain open. The selected persistence-before-acknowledgement/publication order
in §4.7 needs a concrete
storage/publication failure contract; async command execution does not itself supply atomic
mutation ordering or durable event replay. The selected ownership is partial coverage only;
the affected requirement rows remain `Gap` until these contracts have credible mechanisms.

### 5.3 Content and desktop UI

#### Client model and pane binding

**Model/view boundary selected from C17/C19; D-017.** `ClientChatManager` exposes client chat
state and operations independently of Swing components. `ChatPane` reflects that state
and sends user actions through the manager. Its initial binding must obtain current state
and subsequent change notifications coherently, including events received before any pane
was attached. The exact listener/snapshot API and invoker ownership remain to be designed;
Swing updates belong on the EDT.

Pending local sends belong in the manager's conversation model under C19,
so a pane rebind or second view observes the same pending and confirmed messages. The pane
renders those states rather than maintaining an independent authoritative send queue.
Detaching a pane removes its view callbacks; whether it closes the manager belongs to the
application's explicit connection lifetime, not to a hidden side effect of model binding.

The people list reflects the server-wide roster in §5.1, independent of which text
room the pane shows. It contains current chat connections rather than all authorized
identities or past visitors. When voice is added, that room's active voice participants
are shown within its room, without redefining the server list. Icon retrieval is the
separate Should command; it does not delay the Must CID/name display.

#### Local sends, acknowledgements and message events

**Flow selected from C17; [D-018](chat-decisions.md#d-018--local-send-feedback-and-authoritative-message-events).**
The conceptual posting operation is called `sendChatMessage` in C17; earlier
`sendTextMessage` examples describe the same operation. Wire/API names remain drafts.

1. Return/Send immediately adds a temporary local entry at the conversation's end.
   Under C19, `ClientChatManager` creates this entry and notifies bound views.
2. Send the conversation address and text through the asynchronous command path. Associate
   the temporary entry with that invocation; the wire command number still identifies RPC,
   independently of the persistent message UUID.
3. The server accepts/persists the message through the room and returns an acknowledgement
   whose operation payload contains its message UUID. The normal RPC envelope supplies the
   command number. This confirms acceptance; the timestamped message event supplies the
   authoritative displayed record.
4. The normal sender stream carries the acknowledgement before the event under C18.
   Receiving the ACK completes the command promise and associates its UUID with the
   temporary entry; the ghost remains until the authoritative event is available.
5. Receive the message event with conversation identity, message UUID and timestamp. Insert
   or update one confirmed model record for that UUID in timestamp order, and reconcile its
   temporary local entry. Reconciliation remains tolerant of either callback order.

The author proposes confirmed records indexed by conversation/message identity, with pending
entries retained at the end until reconciled. An ack received first can associate its UUID
with the pending entry before the event arrives. If the event arrives first, retain its
confirmed record and use the later acknowledgement to associate/remove the temporary entry.
Repeated receipt of the same UUID must not create another confirmed message. C18 permits
temporary display of both the early confirmed record and the unmatched ghost. Once ack
and event are associated, retain one confirmed record and remove the temporary entry.
With an ack but no event yet, retain the ghost; the RPC future itself is already complete.
The normal post flow assumes the opened conversation is subscribed so the sender receives its event;
the subscribe/open-history handoff remains under §4.7.

**Matching selected from C18:** retain the UUID in the acknowledgement and tolerate the
temporary ghost instead of adding another matching field. An early event need not be
paired immediately with a local send. The later ack supplies the association. Do not
guess from matching text or arrival order. Client-assigned message UUIDs and a separate
client send token were considered and are not needed for this selected flow.

Confirmed display ordering uses the timestamp in the message event rather than local
receipt order or the temporary entry's local time. The author proposes a host-assigned
message timestamp and a stable UUID tie-breaker for equal timestamps. Timestamp units,
encoding, clock policy and the tie-breaker remain to be specified. Known rejection,
lost acknowledgements, missing events, cancellation and reconnect need explicit pending
state/recovery behavior; a failed future alone cannot prove that the host did not accept
the message. No automatic retry or exactly-once guarantee is added here.

#### Remaining content and UI design

Choose a rich-text editor and durable content representation supporting bold,
italic, underline, Unicode, pasted URLs with titles, and pasted hosted images.
Define safe rendering, failed title lookup, image transfer, and loading/failure
behavior. The prototype's plain textarea and sample local sends do not satisfy
the rich-editor or hosted persistence requirements. Toolkit choice and manual
desktop/accessibility verification remain design work.

### 5.4 History, read state, search, and navigation

Define history paging and live-update handoff, per-CID durable read state,
seen/read advancement, unread-set traversal, and search within rooms and reply
conversations. First visits open at the end without silently marking all older
history read (requirements A-006). Carry A-008's proposed current-host scope for
next-unread navigation. Neither a single scalar read cursor nor any particular
unread batch size is selected yet.

C23's chronological log and sync-aligned date seeking supply the storage direction for
history positioning. The history API must still define date boundaries, equal-date paging,
before/after context and the handoff to live subscriptions; seeking a date does not itself
define what a CID has read or enumerate unread conversations.

### 5.5 Discovery and addressing

Use existing discovery/bookmarks and server destinations as required. Define room
link routing, stable room identity, and deleted/unavailable-target behavior.
The selected room/reply model and identifier/metadata split in §5.2 / D-014
provide stable identities for the target objects. C10/C12 select slash-separated logical
paths with trailing `/` for groups and no trailing `/` for chats. Canonicalization,
routing, and what an old link does if that path changes still need an explicit contract.
Consider the Should UUID/message/conversation-link requirement while designing
identifiers, without making the Must room URL depend on delivering all of it.
Command correlation IDs are separate from room/message/conversation identity.

### 5.6 Optional features and exclusions

Should/Could designs are still open, not silently removed from the epic. Preserve
their priorities and existing issue owners in [requirements §4](../requirements/chat.md#4-questions-decisions-and-assumptions).
In particular, private-conversation policy is Q-004, moderator retained-content
access Q-016, kicks/bans Q-017, retention Q-019, important flags Q-020, arbitrary
upload limits Q-021, and CID grouping Q-023. General privileges remain a Myster-wide
Should with chat as first consumer; existing MEMBER/ADMIN file access is not that
whole model. No Unix-style user-group system is introduced.

Live-media transport, devices, codecs, and call state belong to the companion
epic. It can share room IDs and, if useful, chat-session signaling, but core text
does not depend on it. General AI/summaries, bots/webhooks, monetization, enterprise
administration, new discovery rankings, excessive permission scope, and user
groups remain excluded as specified. The prototype does not override exclusions.

## 6. Requirements coverage

Each text-baseline requirement appears once below. Priorities and source states
are retained; full wording, lineage, dependencies, and acceptance evidence remain
in the specification. `Gap` includes partial design coverage and means more design
is needed, not permission to omit a Must. `Covered` would mean a credible complete
design path, not delivery. No implementation has been verified here. Live-media
requirements retain their separate authoritative rows in the companion.

| Requirement | Priority | Design component | Status |
|---|---|---|---|
| [REQ-001 — Server is community identity](../requirements/chat.md#31-identity-access-and-administration) | Must — Proposed | [Identity/session — proposal](#51-session-identity-execution-and-recovery) | Gap |
| [REQ-002 — Existing participant identities](../requirements/chat.md#31-identity-access-and-administration) | Must — Proposed; U9 preserves identity scope | [Identity/session — proposal](#51-session-identity-execution-and-recovery) | Gap |
| [REQ-003 — Multiple community identities](../requirements/chat.md#31-identity-access-and-administration) | Could — Explicit | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-004 — Separate read/post and file access](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U9 revises former Must | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-005 — Public default and inherited whitelists](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U9 revises U2/U3 priority | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-006 — Manage individuals and access](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U9 revises U2 priority | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-007 — Individual grants](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U9 revises U2/U6 priority | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-008 — Owner chat authority](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U9 revises U3 priority | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-009 — Scoped chat moderators](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U3 scope, qualified by U9 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-045 — Define and assign reusable roles](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U9 revises U6 priority | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-046 — General Myster privilege system, chat first](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U9 revises priority, U8 scope retained | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-047 — Moderator message removal](../requirements/chat.md#31-identity-access-and-administration) | Should — Explicit; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-048 — Chat kicks and bans](../requirements/chat.md#31-identity-access-and-administration) | Should — Proposed priority; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-074 — Additional server administrators](../requirements/chat.md#31-identity-access-and-administration) | Could — Explicit, distant; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-010 — Hosted room conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Proposed; U9 removes access-control prerequisite | [Client model/binding](#client-model-and-pane-binding), [local sends/ack/events](#local-sends-acknowledgements-and-message-events), [async client API](#asynchronous-client-command-api), [dispatch/roles](#incoming-events-and-endpoint-roles), [text publication](#47-conversation-subscriptions-and-text-publication), [hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-011 — Independent chat hierarchy](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [Group/chat path semantics — selected](#hierarchy-paths), [hierarchy persistence — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-012 — Persistent history, no automatic purge initially](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [UUID-named conversation files and chronological records — selected; codec/restart contracts — open](#conversation-files-and-seekable-record-framing), [store/cache coordination](#selected-storecache-coordination) | Gap |
| [REQ-031 — Asynchronous text independent of live presence](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit | [Independent text scope; domain/session design incomplete](#2-scope-and-intended-experience) | Gap |
| [REQ-078 — Server-scoped connected-people list](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U14 (P1) | [Server roster, full-list command and CID/name events — selected; consistency/lifecycle — open](#server-connection-roster), [model/UI binding](#client-model-and-pane-binding) | Gap |
| [REQ-079 — Person-icon retrieval](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Explicit; U15 | [Size/format-aware icon command — selected; representation/cache/errors — open](#person-icon-command) | Gap |
| [REQ-013 — Configurable retention](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Explicit | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-014 — Persistent one-to-one private conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Explicit; U3 revises proposed Must | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-015 — Returning private-message recipients](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Revised with REQ-014; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-016 — One reply level](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U4 confirms | [Shared room/reply model — partial](#reply-conversations-and-identifiers) | Gap |
| [REQ-017 — Deeper replies](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Could — Explicit; U4 retains original scope | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-018 — Hard-delete own messages](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [Cache/persistence coordination](#selected-storecache-coordination), [physical content removal from the log — open](#conversation-files-and-seekable-record-framing), [image lifecycle — open](#53-content-and-desktop-ui) | Gap |
| [REQ-049 — Ad hoc private group conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Explicit; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-067 — Discover reply conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [Parent/child association — proposed](#reply-conversations-and-identifiers) | Gap |
| [REQ-068 — Mark important conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Proposed priority; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-070 — Deleted parents preserve replies](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3/U4 | [Reply identity and retained association — proposed](#reply-conversations-and-identifiers), [deletion/storage — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-071 — Edit own messages](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Proposed, carried forward from REQ-018 | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-019 — Paste URLs](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U3 | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-020 — Paste images](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U3, U9 removes access-control prerequisite | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-021 — Unicode and emoji, UTF-8 standard encoding](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U5 | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-022 — Bold, italic, underline](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U3 confirms | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-023 — Bullet lists](../requirements/chat.md#33-content-formatting-and-search) | Should — Explicit; U3 confirms | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-024 — Tables](../requirements/chat.md#33-content-formatting-and-search) | Could — Explicit; U3 confirms | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-025 — Emoji picker](../requirements/chat.md#33-content-formatting-and-search) | Should — Explicit | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-026 — Mentions](../requirements/chat.md#33-content-formatting-and-search) | Should — Explicit | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-027 — Search one conversation](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U3, U9 removes access-control prerequisite | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-028 — Search across selected histories](../requirements/chat.md#33-content-formatting-and-search) | Should — Explicit; U3 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-063 — Rich link previews](../requirements/chat.md#33-content-formatting-and-search) | Should — Explicit; U3 | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-064 — File-picker uploads and arbitrary attachments](../requirements/chat.md#33-content-formatting-and-search) | Should — Explicit; U3 | [Content/UI — open](#53-content-and-desktop-ui) | Needs decision |
| [REQ-065 — Rich-text composition](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U3 | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-066 — Stored-image lifecycle](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U3 | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-072 — URL titles](../requirements/chat.md#33-content-formatting-and-search) | Must — Explicit; U3 | [Content/UI — open](#53-content-and-desktop-ui) | Gap |
| [REQ-053 — Host-maintained read state](../requirements/chat.md#34-read-state-history-and-notifications) | Must — Explicit; U3 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-054 — Unread and read-position indicators](../requirements/chat.md#34-read-state-history-and-notifications) | Must — Proposed priority; U3 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-055 — Resume history with context](../requirements/chat.md#34-read-state-history-and-notifications) | Must — Proposed priority; U3 | [Sync-aligned date seeking — selected](#conversation-files-and-seekable-record-framing), [read state and context paging — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-075 — Next unread button](../requirements/chat.md#34-read-state-history-and-notifications) | Must — Explicit; U12 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-076 — Ignore conversations for unread navigation](../requirements/chat.md#34-read-state-history-and-notifications) | Could — Explicit; U12 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-069 — Conceptual-person CID grouping](../requirements/chat.md#34-read-state-history-and-notifications) | Should — Proposed priority, future; U3 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Needs decision |
| [REQ-073 — Mention desktop notifications and opt-out](../requirements/chat.md#34-read-state-history-and-notifications) | Should — Proposed priority; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-034 — Existing discovery/bookmarks](../requirements/chat.md#35-discovery-and-links) | Must — Proposed | [Discovery/links — open](#55-discovery-and-addressing) | Gap |
| [REQ-035 — Server URL](../requirements/chat.md#35-discovery-and-links) | Must — Proposed | [Discovery/links — open](#55-discovery-and-addressing) | Gap |
| [REQ-036 — Room URL](../requirements/chat.md#35-discovery-and-links) | Must — Proposed; U9 removes access-control prerequisite | [Discovery/links — open](#55-discovery-and-addressing) | Gap |
| [REQ-077 — UUIDs and direct links for messages and conversations](../requirements/chat.md#35-discovery-and-links) | Should — Explicit; U13 | [Message UUID/ack/event matching](#local-sends-acknowledgements-and-message-events), [direct links — open](#55-discovery-and-addressing) | Gap |
| [REQ-037 — Cross-host chat](../requirements/chat.md#35-discovery-and-links) | Could — Explicit; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-038](../requirements/chat.md#36-exclusions) | Won't this time — Explicit; U1 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Out of scope |
| [REQ-039](../requirements/chat.md#36-exclusions) | Won't this time — Explicit; U1 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Out of scope |
| [REQ-040](../requirements/chat.md#36-exclusions) | Won't this time — Explicit; U1, qualified by U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Out of scope |
| [REQ-041](../requirements/chat.md#36-exclusions) | Won't this time — Explicit; U1 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Out of scope |
| [REQ-042](../requirements/chat.md#36-exclusions) | Won't this time — Explicit; U1/U2, qualified by U6/U8/U9 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Out of scope |
| [REQ-043](../requirements/chat.md#36-exclusions) | Won't this time — Explicit; U1 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Out of scope |
| [REQ-044 — Unix-style user groups](../requirements/chat.md#36-exclusions) | Won't this time — Explicit; U7 supersedes U2/U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Out of scope |

## 7. Open protocol decisions and validation

| Item | Impact | Next resolution / owner |
|---|---|---|
| D-005 envelope, correlation, and limits | C4/C14 select existing length-prefix framing; C14 reaffirms numbered command/reply pairs. Remaining schemas/bounds affect interoperability, image transfer, and memory use. | Protocol foundation: settle key/type registry, limits, ID range, error and late-reply policy. |
| D-006 identity/session proposal | Authorship, mutations, read-state ownership, resource lifetime. | Protocol foundation: specify peer/host verification, missing-identity behavior, queue/worker ownership, shutdown. |
| D-007/008 execution and subscription details | Uniform named handlers, command adapters and request-aware result sending are selected; handler concurrency, remaining context APIs and subscription consistency remain open. | Protocol/domain foundations: specify result/error encoding, operation-name scoping, execution/overload/failure isolation, subscription lifecycle, and mutation/publication consistency. |
| D-009–011 selectable TCP/TLS integration | CHAT-00 provides the channel/TLS blocking socket and internal mode-switch seam only. | A separate design cycle defines the actor mailbox, direct partial-write API, terminating section handoff, higher-level buffering/framing and chat liveness. See §4.8 and the [transport summary](../impl_summary/server-channel-transport.md). |
| Session establishment/versioning | Compatibility and when normal operations may begin. | Protocol foundation: define handshake and unsupported-version/type behavior. |
| Keep-alive/disconnect contracts | C14/C16 select one-way controls; C17 selects keep-alive timers at half the socket/read timeout on both endpoints. | Protocol foundation: finalize control fields, compatible timeout budgets, disabled-timeout policy, timer cancellation and drain/close cleanup. |
| D-015 client async API details | `PromiseFuture<T>` is selected; session admission, pending completion, listener dispatch and cancellation must work together. | Protocol foundation: finalize operation signatures/decoding, result/error completion, per-command deadlines, invocation cleanup and invoker defaults using the existing UDP/future pattern. |
| D-016 endpoint role integration | Normal client initiation/server execution and incoming event/control handlers are selected. | Protocol foundation: finalize role/context bindings, client handler registration lifetime/invokers and unsupported-request handling without activating unused roles. |
| D-017 connection and client model | Dedicated connection, preconfigured manager and pane binding are selected; execution and lifetime APIs need detail. | Protocol/client foundation: finalize facade arguments, ownership handoff, model owner and coherent snapshot/change subscriptions. |
| D-018 local sends and message events | Ack UUID, ghost entries, timestamp placement and normal ack-before-event order are selected. | Hosted conversation/client design: specify ack/event schemas, timestamp encoding/ties, rejection/unknown outcomes and event/history reconciliation. |
| D-019 server roster | P1 / Must active-chat-only list, complete-list command and CID/name connect/disconnect events are selected. | Session/client foundation: settle roster ownership, multiple-session identity handling, snapshot/event ordering, connection-loss cleanup, name sourcing and reconnect refresh. Preserve Q-025's resolved eligibility. |
| D-020 person icons | Separate Should command, requested square size up to 128 pixels, 32-bit image data and client-understood formats are selected. | Client/content design: define format identifiers, image-byte representation, source/resizing, missing/unsupported outcomes, cache invalidation and bounded decoding without delaying roster display. |
| Command/event catalog and recovery | Correct history/live handoff and uncertain writes after connection loss. | Hosted conversation design: complete C17/C18 schemas, publication failure, subscription establishment and reconnect/deduplication without adding an early-event send token. |
| D-013 room storage/cache contracts | Ownership and cache-first/persistence-before-publication flows are selected; storage semantics and concurrent cache updates still affect history, edits, and hard deletion. | Hosted conversation design: refine §5.2's log API, cache bounds and mutation ordering before CHAT-02 planning. |
| D-014 reply identity, metadata and hierarchy paths | The shared room/reply model, UUID-backed key, metadata fields and portable group/chat path semantics are selected; code reuse is optional. Name/normalization rules, group/parent-child storage and link behavior remain open. | Hosted conversation/addressing design: preserve path kind during canonicalization/serialization; settle group/room metadata encoding and atomic reply-association lifecycle. Preserve MessagePak/MML behavior if shared code is extracted. |
| D-021 conversation files and date seeking | UUID log/metadata files in private data, chronological append, sync-delimited length/MessagePak records and trailing sync are selected; C24 proposes a custom escaped-byte writer/reader. | Hosted storage: finalize whole-record codec, marker/escaping and stored-length bounds, search dates/boundaries, metadata consistency, interrupted appends and physical edit/delete operations. |
| Requirements A-006–008 and proposed priorities | Read semantics, current-host navigation, optional notifications. | Carry forward explicitly; resolve implications while designing the affected flows. No assumption is user approval. |

Planned protocol validation includes multiple outstanding client requests, out-of-order
replies, events/controls
interleaved with RPC, fragmented/coalesced TCP reads, concurrent senders, malformed
or oversized maps, rejected section entry, and connection loss with pending work.
Split the four-byte length across reads, and supply multiple complete frames plus
part of the next frame in one input buffer; verify exact payload boundaries and
reject negative/oversized lengths before payload allocation.
Check keep-alive liveness through idle periods, peer silence and disposal against existing
TLS/socket read timeouts. Verify that continuing keep-alives do not hide a missing command
result. Exercise client- and server-initiated disconnect notifications and abrupt closure
with pending work; remaining caller promises must not be left waiting indefinitely.
Verify that keep-alive/event sending creates no command-result promises and that the
client dispatches incoming events while commands remain outstanding. The normal client
must not execute an unregistered command or treat it as a reply. If complementary roles
are enabled in a framework fixture, test equal command numbers in opposite directions
without making those roles part of the normal deployment.
Check outbound submission waking an otherwise idle loop, partial writes resuming
without interleaved frames or write-ready spinning, fairness between connections,
and bounded overload behavior. Exercise STLS/TLS negotiation and section handoff
without competing readers, preserving identity, throttling, and legacy sections.
Validate top-level and named-operation dispatch, command adaptation, direct event handlers
without automatic replies, and reply routing without command re-execution. Exercise a
shared command instance handling overlapping invocations and requests on different sessions
with equal numeric IDs; every result must retain its own original request/session binding,
including completion out of order. Check continued reception while a handler is waiting. Text publication
checks must cover multiple subscribers, a non-subscriber, a subscribed sender,
failed message acceptance producing no event, a slow recipient, and subscription
cleanup on disconnect. Check applicable access restrictions when introduced.
These are future acceptance scenarios, not tests run for this documentation change.

Client-model validation must cover an immediate local ghost, ack before event, event
before ack with C18's permitted temporary duplicate, repeated events for one UUID, and
timestamp placement including ties. Ack alone completes RPC but retains the ghost; once
ack and event are reconciled, show one confirmed record. Exercise binding/rebinding a
pane before and after model changes, finite-timeout keep-alive at `T / 2`, and cancellation
of session timers on close without network/timer progress depending on a busy EDT.

Roster validation must cover the full CID/name command response, connect/disconnect
events and changes around snapshot capture/reply delivery. Exercise separate host
rosters, room switching, normal close, detected connection loss and reconnect. An
access grant, historical visit or file-transfer-only connection must not add a person.
Check duplicate identity/session handling and stale callback ordering once their
contracts are settled. Optional icon validation covers requested square sizes up to
128 pixels, 32-bit image representation, understood output formats, missing/unsupported
results and continued CID/name display while icon work is pending.

Storage validation must cover UUID log/metadata discovery and restart, header/entry
round trips containing literal sync/escape-shaped data, long dash runs and binary values.
Check stored lengths after escaping, restoration before MessagePak decoding, invalid
candidate markers and length bounds. Cover an empty log, a single entry plus trailing
sync, appending through the existing trailing marker, and interrupted writes/missing sync.
Exercise date seeking between records, repeated dates and records larger than the initial
tail window. Physical edit/delete validation must preserve chronological search and reply
structure while removing old content and invalidating cached copies. These remain future
implementation checks; no disk codec is implemented by this design change.

Client API validation must exercise `PromiseFuture` result/error delivery and selected
invoker dispatch, timeout/disconnect failure, cancellation of one request while others
continue, and late replies without completing another invocation.

Epic validation must additionally cover all Must outcomes in the requirements:
normal-host restart and history, per-CID read state, next-unread navigation,
one-level threads and deleted parents, own-message operations, rich text and UTF-8,
titled links/images and deletion, single-conversation search, discovery, and room
URLs. Image/content and desktop testing need real integration; a protocol-only
test or successful HTML demo cannot establish them.

## 8. Candidate delivery areas

Chat project boundaries are intentionally tentative until the remaining architecture
is designed. These areas are dependency hints, not a mapping of priorities to phases.
CHAT-00 is limited to the socket/TLS foundation. The async actor and higher-level stream API
need another design cycle with a production consumer. Chat project plans and summaries remain
proposed paths; the scope reduction does not establish whole-epic convergence.

| Candidate | Intended outcome and boundary | Dependencies / unresolved acceptance | Proposed artifact pair |
|---|---|---|---|
| CHAT-00 `server-channel-transport` | Incoming channel/TLS socket retaining blocking MysterSocket handlers and an internal nonblocking-mode switch with retained TLS state. | Transport-only implementation: 69 focused and 1,048 full tests (one GUI skip), Linux package built; unused async service and dispatcher handoff removed. Manual/platform and sustained-performance gaps remain in the summary. | [Plan](../plans/server-channel-transport.md) / [implementation summary](../impl_summary/server-channel-transport.md) |
| CHAT-01 `chat-protocol` | Future server actor I/O, framing, command roles and PromiseFuture API; connection factory, ClientChatManager protocol foundations, server roster command/events and half-timeout keep-alive lifecycle. | CHAT-00; settle actor admission/lifetime, buffer ownership, backpressure, role/context binding, connection handoff, roster consistency and timeout/error contracts. | Proposed `docs/plans/chat-protocol.md` / `docs/impl_summary/chat-protocol.md` |
| CHAT-02 `chat-hosted-conversations` | Room registry/log/cache; UUID-named log/metadata files, sync-framed chronological history; durable hierarchy/messages/replies and mutations; subscriptions, UUID acknowledgements, timestamped events and client pending/confirmed reconciliation. | CHAT-01; disk codec/date seeking, metadata and storage/cache ordering, physical edit/delete, ack/event schemas, timestamp format, image boundaries, publication failure and recovery need design. | `docs/plans/chat-hosted-conversations.md` / `docs/impl_summary/chat-hosted-conversations.md` |
| CHAT-03 `chat-desktop-content` | ChatPane binding to ClientChatManager, server-connected people, pending/confirmed display, native navigation/composition, hosted images and titled links; optional person-icon command/display retains Should priority. | CHAT-02; model-binding, editor/content/transfer contracts, icon representation and room URLs need design. | `docs/plans/chat-desktop-content.md` / `docs/impl_summary/chat-desktop-content.md` |
| CHAT-04 `chat-history-unread-search` | Hosted read state, resume context, next unread and conversation search. | CHAT-02/03; read semantics, paging/live handoff and search contracts need design. | `docs/plans/chat-history-unread-search.md` / `docs/impl_summary/chat-history-unread-search.md` |

CHAT-01 and the later chat projects remain at the design stage. The final project
breakdown still needs decisions on the optional features.

## 9. Scope review and convergence status

This initial draft has not reached the entry test for formal convergence: much
of the end-to-end architecture remains undesigned. A formal combined scope and
convergence review will follow when those elements have credible mechanisms.
Initial scope/dependency observations:

- Preserve existing section/TLS wire conventions and MessagePak serialization.
  C1/C2 select async dispatch and handler registries; C3 adds shared I/O ownership
  using the UDP pattern. CHAT-00 preserves the blocking stream boundary and a low-level TLS mode switch;
  C6 defers the unused async service until its next design cycle. Handler context and subscriptions belong to the
  chat session and domain work.
- Working text must not depend on Should roles/private chat, Could cross-host
  chat, or companion live-media delivery. No such new dependency is introduced.
- Identifier choice affects later UUID/direct-link work (REQ-036/077), and content
  ownership affects hard deletion versus optional soft deletion (REQ-018/047/066/070).
  Settle these shared boundaries before persistent formats freeze. This does not
  require delivering optional features first.
- C23's chronological append layout does not waive author hard deletion (REQ-018/066)
  or own-message editing (REQ-071). Settle physical mutation and cache/image cleanup
  before freezing D-021; appending removal notices alone does not remove original content.
- Later access restrictions must cover history, live delivery, search, images,
  and links consistently (REQ-004–007/020/027/036). Design a common host operation
  boundary when domain services are specified; do not build a speculative general
  privilege framework into the protocol foundation.

Current report:

- **Resolved architectural decisions:** D-001 TCP section `6000`; D-002 Myster
  MessagePak maps; D-003 asynchronous command capability in either direction, with reply Boolean
  and correlation number, reaffirmed by C14; D-004 typed one-way events; D-005's existing four-byte
  length-prefix framing; D-007 async object dispatch, a uniform named-handler registry,
  registration-time command adapters and request-aware `sendResult` through server context;
  D-008 conversation subscriptions for
  send-text notifications; D-009 shared server I/O ownership; D-010 actor commands and
  direct partial writes; D-011 transport-only implementation scope. D-012 records a
  proposed buffered-output follow-up outside this changeset. D-013 selects the room
  registry, per-room persistent-log/cache ownership and cache-first/persistence-before-publication
  flow. D-014 selects the shared room/reply model and UUID-backed identity with persisted
  room metadata and an in-repository portable slash-path value, with trailing `/` for
  groups and no trailing `/` for chats. Code sharing with MessagePak/MML is optional;
  group/room metadata and parent-child storage contracts remain open. C14 confirms
  keep-alive and disconnect purposes; D-015 selects the standard `PromiseFuture<T>`
  client command API. Exact control deadlines and client lifecycle contracts remain open.
  D-016 selects normal client initiation/server execution and incoming event/control
  handler registration, with unused complementary command roles left unconfigured.
  C17 sets half-timeout keep-alive timers. D-017 selects the connected ClientChatManager
  and separate pane binding; C19 confirms its ownership of pending ghosts.
  D-018 selects immediate ghosts, ack UUID matching, normal
  ack-before-event order and event-timestamp placement; temporary duplicates are allowed.
  D-019 selects the P1 / Must host roster of active chat connections, its complete-list
  command and CID/name connection events. D-020 selects a separate Should person-icon
  command with size/format negotiation, up to 128×128 pixels and 32-bit image data.
  D-021 selects UUID-named conversation logs and metadata sidecars in private data,
  length-prefixed MessagePak records and sync markers for chronological date seeking.
  C24 selects a trailing sync and proposes whole-record byte escaping in a custom codec.
  Exact escaping and complete-append/mutation/recovery contracts remain open.
- **Unresolved decisions that block implementation:** D-005/006 and §7 chat
  contracts and the next actor/API design cycle prevent a bounded chat-protocol
  implementation plan. The §5 domain,
  content, history, and link gaps prevent whole-epic convergence. These are design tasks, not newly discovered
  product-intent blockers. C20–C22's new product scope has been incorporated in
  requirements revision 0.11 as REQ-078/079; its settled eligibility and priorities
  do not need to be reopened.
- **Assumptions needing validation:** requirements A-006–008 remain explicit;
  CHAT-00 must retain blocking compatibility and the low-level TLS mode switch on
  loopback. The actor, direct partial-write contract, session lifetime and caller-buffer
  borrowing require another design cycle; long-lived chat, framing and deadlines remain unverified. §5.4 must resolve read semantics before CHAT-04.
- **Must Haves not fully satisfied:** all Must rows currently marked `Gap` in §6
  need complete design coverage; the protocol foundation alone does not cover
  the hosted-chat requirements. No Must is waived or demoted.
- **Deferred work and future implications:** C6 removes unused async service code from
  CHAT-00 and defers the actor/direct-write and higher-level object/session APIs to a
  separate design cycle with a real consumer (D-010/011). The internal TLS mode switch
  preserves that path without shipping a speculative service. Buffered output is a
  separate follow-up (D-012). Product priorities are unchanged; optional designs remain
  open under §5.6 and live media remains in its own epic with the same-room boundary.

**Outcome: Exploring, not converged.** Next, refine D-021's disk codec and dated history
API, including whole-record escaping, interrupted appends and physical mutations, alongside manager/session
lifecycle, ack/event and roster snapshot/update contracts, execution and subscriptions.
CHAT-00 supplies only
the socket/TLS foundation. The actor and higher-level
API remain deferred to a separate design cycle before CHAT-01 implementation. Buffered output
with explicit flush boundaries is a separate shared-server follow-up, not an implicit chat dependency.
