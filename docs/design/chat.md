# Epic Technical Design Document: Myster Chat

**Revision:** Working draft — 30 November 2026\
**Architectural maturity:** Exploring; protocol, async dispatch, and shared server I/O direction captured, epic design incomplete.\
**Delivery state:** Channel/TLS socket foundation implemented; async service and chat layers deferred to a separate design cycle.\
**Requirements:** [Text-chat specification, revision 0.10](../requirements/chat.md). Its readiness is “Ready with assumptions for epic design”; this is not an approved release baseline.\
**Decision log:** [Chat architectural decisions](chat-decisions.md).\
**Related scope:** [Live voice/video requirements](../requirements/voice-video-chat.md), designed separately using the same host/room foundations.

## 1. Purpose and sources

Start the design of persistent hosted text chat, recording the maintainer's
protocol description before designing the rest of this substantial feature.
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
  number; and typed one-way events.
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
- **E1 — Repository evidence:** the stream section dispatcher, MessagePak
  codec/framing, TLS identity context, UDP selector/queue pattern, and server-link
  facilities linked below. The current TCP/TLS transport uses blocking streams.
- **Author proposals:** draft field names, frame limits, correlation-number
  allocation rules, and session mechanics are explicitly identified in §4–5
  and the decision log. They are not additional maintainer confirmations.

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
The event framework can carry future presence or call notifications without
making those features part of the core text-chat delivery.

An eventual end-to-end flow is:

1. Discover or open the host through existing Myster discovery, bookmarks, or a URL.
2. Connect and enter chat section `6000`; establish the chat session.
3. Request room metadata, history, and read state while receiving live updates.
4. Submit commands for operations with results; consume events for notifications.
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
| Ping request / ping response | Protocol-level liveness exchange. | Control object type. |
| Disconnect | Protocol-level session termination. | Control object type. |
| Command | An RPC-like request or its reply, initiated by either endpoint. | Command subtype, plus shared correlation fields. |
| Event | A notification with no command reply. | Event subtype. |

The control list is an initial list, not a frozen registry. Exact wire names or
numeric codes are undecided. A command's subtype and an event's subtype are
separate from the top-level object type.

**Framing selected from C4, [D-005](chat-decisions.md#d-005--draft-envelope-framing-and-correlation-rules):**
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

**Resolved from C1; [D-003](chat-decisions.md#d-003--bidirectional-asynchronous-commands):**
a command has a command subtype, a Boolean indicating request versus reply,
and a correlation number linking the pair. Either endpoint can initiate a
command. An endpoint can send multiple requests without waiting; replies may
complete in a different order from their requests.

The dictated description first refers to direction and then says “whether it's
a reply.” This draft interprets the Boolean as **is reply**, not **was sent by
the TCP client**. Both the client and the host send requests and replies.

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

- Each endpoint allocates IDs for its own outgoing requests and maintains its
  own pending-request table. The wire integer width/range is still to be selected.
- A reply echoes the request ID and subtype. A received request goes to a command
  handler; a received reply goes to the local pending-request table.
- The two endpoints may independently use the same number. `reply` and the
  receiving endpoint's local table disambiguate the two exchanges.
- Do not reuse an ID within a session, including after a timeout, so a late reply
  cannot complete a different request. Exhaustion ends the session rather than
  wrapping. A new session has a new pending table; IDs are not durable message IDs.
- Subtype mismatches, unknown/duplicate replies, request deadlines, and operation
  cancellation need explicit handling before freezing this contract.

Illustrative ordering, where A is the connecting client and B the host:

```text
A -> B  request id=41
A -> B  request id=42       (no wait for 41)
B -> A  request id=41       (B's independent outgoing request)
B -> A  reply   id=42
A -> B  reply   id=41       (answers B's request)
B -> A  reply   id=41       (answers A's request)
```

TCP preserves the byte order sent in each direction. Asynchronous completion
does not promise order across request/reply pairs, nor does it imply an
exactly-once application operation. The reader must continue receiving commands,
replies, controls, and events while handlers perform work; blocking the reader
waiting for a reply would defeat bidirectional RPC.

### 4.4 Events

**Resolved from C1; [D-004](chat-decisions.md#d-004--typed-one-way-events):**
an event has a top-level event category and a separate event subtype determining
its remaining fields. Either endpoint can send it. It is a notification, not a
command/reply pair, and does not require a correlation number or RPC response.

Illustrative author-proposed envelope:

```json
{"type":"event", "eventType":"exampleNotification", "payload":{}}
```

C1 examples include new-message notifications, a person pinging another person,
conversation/call invitations, and online/offline notifications. These are possible
event subtypes, not commitments to implement every feature. A user-facing ping
is distinct from a transport liveness ping. Actual presence scope and any media
signaling belong to their feature designs.

C2 makes this concrete: a `sendTextMessage` **command** can cause a new-text
**event** to be sent to the target conversation's subscribers. See §4.7 for the
flow. The command's correlated reply is separate from that notification. Exact
wire schemas, subscription operations, event ordering, and duplicate/reconnect
reconciliation remain undecided. Events do not by themselves guarantee durable
delivery or replace hosted history.

### 4.5 Protocol controls

Ping requests and responses operate at session level rather than as user-facing
commands/events. Disconnect communicates session termination. Their exact
fields are open: ping-response matching, heartbeat cadence, idle timeout,
disconnect reason, and whether shutdown has a reply/drain phase need definition.
Do not confuse these objects with outer Myster section numbers `1` and `2`:
after entering section `6000`, controls are MessagePak objects on that session.

Session version/capability negotiation, unknown object/subtype policy, required
field validation, error responses, and limits also remain open. The illustrative
JSON above represents maps for review; the wire representation is MessagePack.

### 4.6 Async server core and handler context

**Selected direction from C2; [D-007](chat-decisions.md#d-007--async-dispatch-and-handler-context):**
the server core reads complete MessagePak objects from the chat connection and
dispatches them through a registry with one handler for each supported top-level
object type. The command handler has a second registry with one handler for each
supported command subtype. Handlers receive a context through which they interact
with the rest of the server.

```mermaid
flowchart TD
    TCP[Chat TCP connection] --> Decode[Read and decode one complete MessagePak]
    Decode --> Dispatch[Dispatch by object type]
    Dispatch --> Controls[Ping, response, disconnect handlers]
    Dispatch --> Command[Command handler]
    Dispatch --> Event[Event handler]
    Command --> Kind{Reply?}
    Kind -->|Yes| Pending[Complete matching pending request]
    Kind -->|No| Subtype[Dispatch by command subtype]
    Subtype --> Send[sendTextMessage handler]
    Subtype --> Other[Other command handlers]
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
operation. Requests route to the command-subtype handler. An event handler can
similarly delegate by event subtype. Every supported control type has its own
handler; unsupported types follow the still-open unknown-type policy.

Proposed context capabilities, to turn C2's server-integration context into a
bounded contract:

| Capability | Purpose |
|---|---|
| Session and participant identity | Identify the caller and originating session using the connection's trusted identity. |
| Request/reply and outbound object submission | Send a correlated result, initiate a server command, or enqueue an event through session-owned output. |
| Conversation/message services | Resolve conversations and perform host-side reads/mutations through the domain service boundary. |
| Subscription/event publication service | Publish a conversation event to its subscribed sessions without a command handler walking raw sockets. |
| Session lifecycle/cancellation | Detect closure and release work/subscriptions associated with that session. |

This chat-handler context is conceptually distinct from the existing
`ConnectionContext` used to enter a section. It can be constructed from that
context plus chat services; no new Java API name or method signatures are fixed.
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
   identity and authorship. Persistence before success/publication is an author
   proposal so clients are not told an uncommitted message is accepted.
4. The handler publishes the accepted message through the context's subscription
   service, which enqueues a new-text event for each eligible subscribed session.
   The sender also receives the event if its session is subscribed.
5. The handler completes the initiating command with a correlated result. Failure
   to accept/store the message produces an error reply and no new-text event.

Command success means host acceptance, not acknowledgment from every subscriber.
Publishing must not wait for all recipients to read their sockets. The result
and the sender's notification may arrive in either order; the exact event schema
and the client's matching/deduplication contract still need design. Disconnect
after acceptance can still leave the sender uncertain about its command result.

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

### 5.2 Hosted domain and persistence

Design the host's independent group/room hierarchy, conversation/message records,
one-level reply ownership, persistent history, and mutation ordering. Author hard
deletion must remove actual content/images while preserving reply structure;
optional moderator removal retains hidden content. Define storage, transactions,
image ownership/cleanup, restart behavior, and migrations together. No database
or storage format is selected in this draft. The proposed persistence-before-event
rule in §4.7 needs a concrete storage/publication failure contract; async command
execution does not itself supply atomic mutation ordering or durable event replay.

### 5.3 Content and desktop UI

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

### 5.5 Discovery and addressing

Use existing discovery/bookmarks and server destinations as required. Define room
link routing, stable room identity, and deleted/unavailable-target behavior.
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
| [REQ-010 — Hosted room conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Proposed; U9 removes access-control prerequisite | [Async dispatch](#46-async-server-core-and-handler-context), [text publication](#47-conversation-subscriptions-and-text-publication), [hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-011 — Independent chat hierarchy](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-012 — Persistent history, no automatic purge initially](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-031 — Asynchronous text independent of live presence](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit | [Independent text scope; domain/session design incomplete](#2-scope-and-intended-experience) | Gap |
| [REQ-013 — Configurable retention](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Explicit | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-014 — Persistent one-to-one private conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Explicit; U3 revises proposed Must | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-015 — Returning private-message recipients](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Revised with REQ-014; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-016 — One reply level](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U4 confirms | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-017 — Deeper replies](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Could — Explicit; U4 retains original scope | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-018 — Hard-delete own messages](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-049 — Ad hoc private group conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Explicit; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-067 — Discover reply conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3 | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
| [REQ-068 — Mark important conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Should — Proposed priority; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Needs decision |
| [REQ-070 — Deleted parents preserve replies](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Explicit; U3/U4 | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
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
| [REQ-055 — Resume history with context](../requirements/chat.md#34-read-state-history-and-notifications) | Must — Proposed priority; U3 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-075 — Next unread button](../requirements/chat.md#34-read-state-history-and-notifications) | Must — Explicit; U12 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-076 — Ignore conversations for unread navigation](../requirements/chat.md#34-read-state-history-and-notifications) | Could — Explicit; U12 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Gap |
| [REQ-069 — Conceptual-person CID grouping](../requirements/chat.md#34-read-state-history-and-notifications) | Should — Proposed priority, future; U3 | [History/read/search — open](#54-history-read-state-search-and-navigation) | Needs decision |
| [REQ-073 — Mention desktop notifications and opt-out](../requirements/chat.md#34-read-state-history-and-notifications) | Should — Proposed priority; U3 | [Optional scope / exclusions](#56-optional-features-and-exclusions) | Gap |
| [REQ-034 — Existing discovery/bookmarks](../requirements/chat.md#35-discovery-and-links) | Must — Proposed | [Discovery/links — open](#55-discovery-and-addressing) | Gap |
| [REQ-035 — Server URL](../requirements/chat.md#35-discovery-and-links) | Must — Proposed | [Discovery/links — open](#55-discovery-and-addressing) | Gap |
| [REQ-036 — Room URL](../requirements/chat.md#35-discovery-and-links) | Must — Proposed; U9 removes access-control prerequisite | [Discovery/links — open](#55-discovery-and-addressing) | Gap |
| [REQ-077 — UUIDs and direct links for messages and conversations](../requirements/chat.md#35-discovery-and-links) | Should — Explicit; U13 | [Discovery/links — open](#55-discovery-and-addressing) | Gap |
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
| D-005 envelope, correlation, and limits | C4 selects existing length-prefix framing; remaining schemas/bounds affect interoperability, image transfer, and memory use. | Protocol foundation: settle key/type registry, limits, ID range, error and late-reply policy. |
| D-006 identity/session proposal | Authorship, mutations, read-state ownership, resource lifetime. | Protocol foundation: specify peer/host verification, missing-identity behavior, queue/worker ownership, shutdown. |
| D-007/008 execution and subscription details | Handler concurrency, server-service boundaries, and live recipient selection. | Protocol/domain foundations: specify context API, overload/failure isolation, subscription operations/lifecycle, and mutation/publication consistency. Selected handler and subscription architecture remains fixed. |
| D-009–011 selectable TCP/TLS integration | CHAT-00 provides the channel/TLS blocking socket and internal mode-switch seam only. | A separate design cycle defines the actor mailbox, direct partial-write API, terminating section handoff, higher-level buffering/framing and chat liveness. See §4.8 and the [transport summary](../impl_summary/server-channel-transport.md). |
| Session establishment/versioning | Compatibility and when normal operations may begin. | Protocol foundation: define handshake and unsupported-version/type behavior. |
| Ping/disconnect contracts | Idle connection behavior and clean termination. | Protocol foundation: define matching, deadlines, and close behavior against existing socket timeouts. |
| Command/event catalog and recovery | Correct history/live handoff and uncertain writes after connection loss. | Hosted conversation design: specify schemas, persistence acknowledgments, subscription establishment, reconnect and deduplication around §4.7's selected publication model. |
| Requirements A-006–008 and proposed priorities | Read semantics, current-host navigation, optional notifications. | Carry forward explicitly; resolve implications while designing the affected flows. No assumption is user approval. |

Planned protocol validation includes multiple outstanding requests, out-of-order
replies, simultaneous requests with equal IDs from both endpoints, events/controls
interleaved with RPC, fragmented/coalesced TCP reads, concurrent senders, malformed
or oversized maps, rejected section entry, and connection loss with pending work.
Split the four-byte length across reads, and supply multiple complete frames plus
part of the next frame in one input buffer; verify exact payload boundaries and
reject negative/oversized lengths before payload allocation.
Check idle liveness and disposal against existing TLS/socket read timeouts.
Check outbound submission waking an otherwise idle loop, partial writes resuming
without interleaved frames or write-ready spinning, fairness between connections,
and bounded overload behavior. Exercise STLS/TLS negotiation and section handoff
without competing readers, preserving identity, throttling, and legacy sections.
Validate routing through both handler registries, reply routing without command
re-execution, and continued reception while a handler is waiting. Text publication
checks must cover multiple subscribers, a non-subscriber, a subscribed sender,
failed message acceptance producing no event, a slow recipient, and subscription
cleanup on disconnect. Check applicable access restrictions when introduced.
These are future acceptance scenarios, not tests run for this documentation change.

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
| CHAT-01 `chat-protocol` | Future actor I/O ownership, direct partial writes, terminating section 6000, object framing and command/event dispatch; final decomposition follows design. | CHAT-00 transport foundation; next design cycle must settle actor admission/lifetime, caller buffer borrowing and higher-level frame/backpressure contracts in §4.8. | Proposed `docs/plans/chat-protocol.md` / `docs/impl_summary/chat-protocol.md` |
| CHAT-02 `chat-hosted-conversations` | Durable rooms, hierarchy, messages, one-level replies, authorship and mutations; conversation subscriptions and send-text event publication. | CHAT-01; storage, command/subscription schemas, image/deletion boundaries, mutation/publication consistency and recovery need design. | `docs/plans/chat-hosted-conversations.md` / `docs/impl_summary/chat-hosted-conversations.md` |
| CHAT-03 `chat-desktop-content` | Native conversation navigation, composition, hosted images and titled links. | CHAT-02; editor/content/transfer contracts and room URLs need design. | `docs/plans/chat-desktop-content.md` / `docs/impl_summary/chat-desktop-content.md` |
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
- Later access restrictions must cover history, live delivery, search, images,
  and links consistently (REQ-004–007/020/027/036). Design a common host operation
  boundary when domain services are specified; do not build a speculative general
  privilege framework into the protocol foundation.

Current report:

- **Resolved architectural decisions:** D-001 TCP section `6000`; D-002 Myster
  MessagePak maps; D-003 asynchronous bidirectional commands with reply Boolean
  and correlation number; D-004 typed one-way events; D-005's existing four-byte
  length-prefix framing; D-007 async object/command
  handler dispatch with server context; D-008 conversation subscriptions for
  send-text notifications; D-009 shared server I/O ownership; D-010 actor commands and
  direct partial writes; D-011 transport-only implementation scope. D-012 records a
  proposed buffered-output follow-up outside this changeset.
- **Unresolved decisions that block implementation:** D-005/006 and §7 chat
  contracts and the next actor/API design cycle prevent a bounded chat-protocol
  implementation plan. The §5 domain,
  content, history, and link gaps prevent whole-epic convergence. These are design tasks, not newly discovered
  product-intent blockers requiring the requirements to be reopened.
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

**Outcome: Exploring, not converged.** Next, refine the handler context, execution
and subscription contracts alongside the hosted conversation model and remaining
protocol details. CHAT-00 supplies only the socket/TLS foundation. The actor and higher-level
API remain deferred to a separate design cycle before CHAT-01 implementation. Buffered output
with explicit flush boundaries is a separate shared-server follow-up, not an implicit chat dependency.
