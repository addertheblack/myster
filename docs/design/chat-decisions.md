# Myster Chat — architectural decision log

**Parent:** [Epic technical design](chat.md)\
**Requirements:** [Text-chat revision 0.11](../requirements/chat.md)\
**Started:** 22 November 2026

`Resolved` records a selected design direction, not implemented behavior or
approval of the whole epic. C1–C24 are the maintainer's protocol, server-core,
shared-I/O, framing, transport-refactor, hosted-room/reply/metadata/path, client-API,
server-roster, person-icon and conversation-file inputs recorded in
[design §1](chat.md#1-purpose-and-sources).
Proposed refinements remain separate from those inputs. Requirement links identify
affected outcomes; they do not claim that selecting a transport fully covers them.

## D-001 — TCP chat section

**Status:** Resolved.\
**Basis:** C1 explicitly selects TCP connection section `6000`; repository evidence
shows no current section using it.\
**Affected requirements:** REQ-010, REQ-031; transport foundation for hosted text.

Use the existing host's TCP listener and enter connection section `6000` before
switching to the chat object stream. This is a section identifier, not a new
network port. The session is bidirectional after entry.

Alternatives include a separate chat listener or a different section number.
The maintainer chose the existing connection-section mechanism and `6000`, so
neither alternative is selected. Registration is still implementation work.
TLS integration, section acceptance, and socket-ownership mechanics are described
as proposals in the parent; D-006 owns unresolved session details.

## D-002 — Myster MessagePak objects

**Status:** Resolved.\
**Basis:** C1 specifies the standard MessagePack data structure used by Myster;
the repository provides `MessagePak`.\
**Affected requirements:** REQ-010, REQ-021; the latter also needs a UTF-8 storage design.

Represent each protocol object as a typed Myster MessagePak map. Its top-level
type selects its schema; command and event objects additionally have their own
subtype. Use the repository codec rather than adding Java object serialization
or a parallel textual format. JSON in the design is illustrative only.

Alternatives include JSON or a new binary format, which would contradict C1's
chosen representation and duplicate codec infrastructure. Byte framing, limits,
type identifiers, and exact map keys are not resolved by choosing MessagePak;
they belong to D-005 and the remaining protocol work.

## D-003 — Bidirectional asynchronous commands

**Status:** Resolved at semantic level; detailed envelope is D-005.\
**Basis:** C1 explicitly describes RPC-like commands in both directions, a reply
Boolean, and numerical request/reply correlation. “Is reply” is the recorded
interpretation of the dictated direction wording. C14 reconfirms matching numbers
for each command/reply pair to support multiple outstanding invocations. C16 separates
protocol capability from normal endpoint wiring.\
**Affected requirements:** REQ-010; request/result foundation also serves history,
own-message operations, read state, and search under REQ-012, REQ-018, REQ-027,
REQ-053, REQ-071. Operation schemas remain undesigned.

The protocol can support command initiation at either endpoint. C16 selects the normal
role configuration: client initiation and server execution, with client executors
unregistered and server initiation unused. Requests carry a subtype and correlation
number; replies indicate that they are replies and echo the number. Many requests can
be outstanding, and completions need not follow request order. The Boolean describes
the object rather than the TCP client's role. See D-016 for the role/registration split.

Lockstep requests are rejected. A protocol-wide ban on reverse initiation would remove
C1's retained capability; C16 instead leaves complementary roles unconfigured normally.
Reception continues while commands are outstanding. Each enabled initiating role owns
its pending replies; the normal server need not activate that machinery. Correlation does not imply durable delivery,
idempotency, or an exactly-once operation guarantee.

## D-004 — Typed one-way events

**Status:** Resolved.\
**Basis:** C1 explicitly distinguishes typed events from RPC commands. C16 confirms
fire-and-forget framework semantics and registered incoming client event handlers.\
**Affected requirements:** REQ-010 live updates and REQ-078 server connection events;
possible later consumers include
REQ-026/073. Companion live-presence REQ-030 stays in its own epic.

Either endpoint can send an event with an event subtype defining its fields.
Events notify without requiring an RPC response/correlation pair. Keep protocol
liveness ping/response and disconnect controls distinct from application events.
Sending an event creates no pending command-result promise. The client dispatches
incoming server events through registered handlers, separately from per-invocation
command reply completion. D-016 owns the common plumbing and normal endpoint roles.

An alternative is to model every notification as a command requiring a reply;
that would erase C1's explicit notification distinction. New-message, person-ping,
call-invitation, and presence examples are possible subtypes. C20/C21 subsequently
select host-scoped chat connect/disconnect events under D-019; companion room-voice
presence remains separate.
The subsequent C2 clarification selects conversation subscriptions as the live
recipient model for text events (D-008). Subscription operations, replay, and
reconciliation remain to be designed.

## D-005 — Draft envelope, framing, and correlation rules

**Status:** Proposed overall; length-prefix framing resolved from C4/C14.\
**Basis:** C4 selects and C14 reconfirms the existing framed MessagePak wire format.
Numbered request/reply matching is selected under D-003; exact envelope fields,
limits, and detailed correlation rules remain author proposals grounded in the
stream methods and D-002/003; they are not maintainer-approved fields.\
**Affected requirements:** REQ-010/021; shared engineering contract for all chat RPC/events.

Reuse existing four-byte big-endian length-prefixed MessagePak frames. The integer
counts the encoded payload bytes only. Accumulate a complete prefix, validate the
length before payload allocation, then accumulate exactly the indicated payload;
retain partial input and process any following frames independently. TLS supplies
decrypted application bytes to this decoder, without imposing matching TLS-record
boundaries. The explicit chat frame bound remains to be selected.

Proposed keys are `type`, `commandType` or `eventType`,
`reply`, `id`, and `payload` as applicable. Each enabled initiating role independently
allocates its outgoing request numbers and resolves replies through its pending table.
Normally this is the client (C16). Numbers are not reused within a session, even after a
timeout. If initiation is enabled on both sides, equal numbers are safe because request
and reply routing differ.

Unframed incremental MessagePack was an alternative to length-prefix framing;
C4 selects reuse of the existing format. Remaining alternatives include numeric
rather than string type identifiers, flat subtype fields rather than a nested
payload, and globally partitioned ID spaces or an explicit initiator field.
Local pending tables offer a simple fit with C1, but the exact schema is not frozen.

Before resolution, select numeric range, type/key registry, frame/queue limits,
result/error schema, malformed/unknown message handling, and duplicate/late-reply
behavior. Image transfer may require chunking or a separate bounded mechanism;
do not assume every image fits one control/message frame. These decisions block
CHAT-01 planning and affect later shared protocol contracts.

## D-006 — Session identity and execution boundary

**Status:** Proposed.\
**Basis:** Author proposal using existing STLS/TLS client setup and
`ConnectionContext.callerCid`; identity is a core requirement even without roles.
C14 confirms the purposes of keep-alive and disconnect controls; C17 selects
keep-alive timers at half the finite socket/read timeout on both endpoints. Other
lifecycle details remain proposals.\
**Affected requirements:** REQ-001/002, REQ-018/071 authorship, REQ-053 per-CID state,
and REQ-031 independence from live media.

Propose a dedicated long-lived chat section over the existing authenticated TLS
path, with participant identity derived from the peer certificate, host identity
checked against the expected target when known, and one session owner for receive,
serialized writes, pending requests for any configured initiating role, event dispatch,
and disposal. Keep blocking
network/command work off the Swing EDT. End the dedicated connection on session
termination so the outer section dispatcher cannot race a lingering chat reader.
The server's async dispatch and handler-context direction is now selected by
C2 under D-007, and C3 selects shared server I/O ownership under D-009. That does
not resolve the remaining identity/lifecycle proposals here or the TCP/TLS
transport integration.

C14 selects keep-alive traffic so an idle long-lived chat can coexist with finite
socket/read timeouts, and a disconnect notification from either endpoint announcing
that it will close the TCP stream. These are framed session controls. C16 puts keep-alive
on the plain-handler path without pending command invocations or result promises. Exact heartbeat
exchange and drain/close rules remain open. C17 sets the finite-timeout cadence to `T / 2`
on client and server, with session-owned cancellation and protocol-side scheduling
independent of UI/command work. Absolute timeout values, differing peer budgets and
disabled/infinite settings remain open. A live connection can still have
an overdue command; keep-alive arrival must not substitute for that command's result.
Disconnect/failure must release pending client completions under D-015's API.

Alternatives include self-asserted identity in chat payloads, anonymous chat, or
opening a new connection per operation. Those do not supply the requested
identity/long-lived object-stream foundations without additional mechanisms.

Resolve missing-identity policy, handshake/versioning, heartbeat/read timeouts,
bounded queues and worker lifecycle, disconnect cleanup, and reconnect uncertainty
before CHAT-01 planning. The existing identity path is evidence for feasibility,
not a complete implementation or compatibility test. Later access controls must
apply across domain operations; a protocol identity must not imply file grants
or optional chat-admin privileges.

## D-007 — Async dispatch and handler context

**Status:** Resolved for dispatch, the uniform registry, command adaptation and correlated
result sending; execution and remaining API details stay open.\
**Basis:** C2 selects an async core dispatching complete MessagePak objects to
object-type handlers, command-subtype handlers, and a context for server interaction.
C13 selects one named-handler representation, registration-time command wrapping, and
`context.sendResult(originalRequest, result)` to construct/send the correlated reply.\
**Affected requirements:** REQ-010; shared execution foundation for conversation,
history, mutation, and read-state operations under REQ-012/018/027/053/071.

The server core decodes complete objects and dispatches by top-level type. Each
supported type has a handler. Command replies resolve through a configured initiating
role's pending table; new command requests and events route through `Map<HandleName, Handler>`.
Handlers receive context providing access to the originating session and server
services. Reception continues while handlers wait for asynchronous work.

`addHandler` registers a handler directly, including a callback or an operation that
manages its own reply ordering. `addCommand` registers a handler adapter
that invokes the command for its operation result and calls `sendResult(request, result)`.
The latter uses the original correlation ID and command subtype, sets reply semantics,
and submits the reply through the originating session's serialized output. Expected
command failures need the same binding when the error schema is designed. Event handlers
have no automatic correlated result. Incoming replies never re-enter command execution.
C16 uses this direct-handler mechanism for incoming client events/controls, while only
the normal server registers command executors. Request encoding and result decoding on
the client belong to its separate initiating role. D-016 records the role configuration.

C18 requires the posting acknowledgement to be queued before its corresponding event
on the sender's session. The author proposes a direct `sendChatMessage` Handler that
persists, calls the existing `sendResult(request, ack)` and then publishes. Ordinary
value-returning commands keep the generic adapter. This avoids introducing another
generic post-reply mechanism; exact registration implementation remains a local choice.

The request argument identifies the particular invocation, even when a registered command
instance is shared across concurrent work or sessions reuse the same numeric correlation
ID. Retain a stable request and its originating session through completion; do not infer
the reply target from shared mutable current-request state. A separate public `createReply`
operation or per-request context wrapper is not required by C13's chosen call shape.

Alternatives include one large handler switching over all operations, or doing
each operation synchronously in the receive loop. C2 selects separate handlers
and an async core. C3 subsequently selects shared server I/O ownership in D-009;
the handler executor and future API remain open.

Consequences: CHAT-01 owns dispatch, request metadata, and context/session contracts;
CHAT-02 supplies hosted conversation services and command implementations. Selected and proposed
context capabilities are in [design §4.6](chat.md#46-async-server-core-and-handler-context).
Worker/queue bounds, handler failure isolation, ordering of concurrent mutations,
result/error encoding, operation-name/category scoping, and exact interfaces remain open.
The existing section-entry `ConnectionContext`
is an input to constructing chat context, not evidence those APIs already exist.

## D-008 — Conversation subscriptions and text events

**Status:** Resolved for the publication model; detailed subscription/consistency
contracts remain open.\
**Basis:** C2's `sendTextMessage` example publishes a new-text event to people
subscribed to messages from that conversation. C17 adds the message-UUID acknowledgement
and timestamped event; C18 selects acknowledgement before event on the sender's stream.\
**Affected requirements:** REQ-010/012; REQ-031 keeps text independent from live
media, and REQ-053 keeps subscription distinct from read state. Applicable optional
access restrictions remain REQ-004–007.

Route new-text notifications through the target conversation's subscriptions.
The command handler uses server services through its context to accept the message
and publish an event; the command's correlated result is a separate exchange.
C18 queues the posting acknowledgement before publication of the corresponding message
event on the sender's session. This orders that stream, not receipt across different peers.
This selects subscribed recipients rather than broadcasting every message to
every connected participant or requiring clients to poll for every new message.

Author proposals in [design §4.7](chat.md#47-conversation-subscriptions-and-text-publication)
make subscriptions session-scoped and include a subscribed sender; those refinements
remain proposals. C8 subsequently selects persistence before cache updates and
success/publication. C13 supplies the ordinary result adapter; C18's posting flow can
use a direct handler to call `sendResult(originalRequest, ack)` before publishing.
The normal C17 post flow assumes an active conversation subscription for the sender.
No subscriber acknowledgment is
required by the event model.

Consequences: CHAT-02 needs a subscription service and command/event schemas
alongside the message service; CHAT-01 provides outbound submission per session.
Define subscribe/unsubscribe, eligibility/revocation, history/live handoff, slow
recipient handling, publication failure, and reconnect reconciliation before
claiming complete coverage. Subscriptions neither mark content read nor imply
live-media participation or a new configurable permission prerequisite.

## D-009 — Shared server I/O loop

**Status:** Resolved as the target I/O model; async integration is deferred.

**Basis:** C3 selects one thread waiting across connected TCP streams, with handler-context
outbound submission waking it, following Myster's UDP pattern. C6 limits the current
implementation to the socket/TLS foundation.

**Affected requirements:** REQ-010; shared execution foundation for D-003/004 and D-007/008.

One server I/O owner services chat connections and keeps application handlers off that thread.
Channel acceptance and engine-based TLS provide a credible mode-switch foundation. Existing
sections remain blocking and outgoing clients retain SSLSocket. A virtual-thread reader/writer
per connection remains a viable alternative, but does not implement the shared I/O direction.

CHAT-00 contains ChannelMysterSocket/TlsEngineState and an internal quiescent mode-switch seam.
It contains no production selector/session service or dispatcher handoff. Earlier experimental
AsyncStream scaffolding is removed under D-011. D-010 records the selected actor/partial-write
direction for a separate design cycle; neither this decision nor the transport refactor freezes
that future public API. See [design §4.8](chat.md#48-shared-tcp-io-actor-and-layered-stream-api).

## D-010 — Actor ownership and direct partial writes

**Status:** Resolved direction; detailed API/lifetime design deferred.

**Basis:** C6, the maintainer's explicit preference for an I/O actor and direct partial writes.

**Affected requirements:** REQ-010; execution foundation for asynchronous commands/events.

One actor owns mutable connection/TLS/selector state. Other threads post bounded short commands,
then wake its selector. Worker results return as commands, rather than mutating session flags.
Bound outstanding work and interleave mailbox/network processing fairly. Blocking callbacks,
bandwidth waits and TLS delegated tasks stay off the actor.

The preferred low-level write waits for one actor attempt and returns consumed plaintext bytes,
possibly zero. A large source is partially consumed without an all-or-nothing size restriction,
without copying whole submissions into a transport application queue, and without retaining the
caller's source after return. TLS ciphertext retention remains bounded and independent of that
source. Exact admission, errors, interruption and shutdown contracts need the next design cycle.
The actor must never enqueue work and wait for itself.

Higher layers own application buffering, complete-frame ordering, backpressure/retry and
MessagePak framing. A terminating/non-batchable chat section owns the rest of the connection
and closes it rather than resuming ordinary section dispatch. A partially sent frame cannot be
interleaved with another frame. Compared with the removed copied-submission API, the actor
rendezvous adds a scheduling round trip; its performance has not been established.

## D-011 — Transport-only implementation boundary

**Status:** Resolved.

**Basis:** C6, the maintainer's concern about shipping unused AsyncStream complexity and explicit
request to keep only the encrypted channel socket until a real consumer and another design cycle.

**Affected requirements:** REQ-010 foundation; project scope decision for CHAT-00, not a change
in product priorities or acceptance requirements.

Keep channel-backed blocking acceptance, shared identity/TLS configuration, the engine-backed
blocking facade, shutdown cleanup and an internal switch preserving channel/engine/buffers.
Remove AsyncStreamService/Session/Handler, SectionResult and async dispatcher/facade wiring;
restore the void blocking section contract. No new public async API replaces them in this slice.
Direct same-package fixtures prove mode-switch capability without a production async service.

This narrows implementation without abandoning D-009/010. The actor, low-level partial-write
API and higher-level object/session layer remain design work. Current results must not claim
that those removed services are delivered or that their earlier tests verify the final slice.

## D-012 — Explicit buffered-output follow-up

**Status:** Proposed follow-up; implementation deferred.

**Basis:** C6, the maintainer's request to investigate BufferedOutputStream with TCP_NODELAY
as a next shared-server improvement, outside the current changeset.

**Affected requirements:** Shared-server performance/compatibility constraint for CHAT-00;
no additional product requirement or chat dependency is introduced.

Investigate application buffering above TLS while keeping TCP_NODELAY enabled. Buffering can
combine small protocol writes before encryption, but existing handlers often rely on immediate
writes. Audit flushes before dependent peer reads, at section completion and during interactive
protocols, queued transfers, final partial buffers, failures and close. Verify representative
thumbnail/request latency and bulk throughput with unchanged wire formats.

Do not build flush semantics around briefly toggling TCP_NODELAY: the [Linux TCP manual](https://man7.org/linux/man-pages/man7/tcp.7.html)
documents a pending-output flush side effect. [Apple's option handler](https://github.com/apple-oss-distributions/xnu/blob/main/bsd/netinet/tcp_usrreq.c#L2181)
only changes the flag, and [Windows documentation](https://learn.microsoft.com/en-us/windows/win32/winsock/ipproto-tcp-socket-options)
provides no matching pending-output flush guarantee. Native macOS/Windows equivalence remains
unverified. This follow-up needs its own design/plan and compatibility validation before
adding global buffering.

## D-013 — Room registry and per-room log/cache ownership

**Status:** Resolved at ownership and operation-flow level; storage, cache, and concurrency
contracts remain open.

**Basis:** C7, the maintainer's `ChatRoomManager` / `ChatRoom` sketch and confirmation that
editing and hard deletion must also update cached messages; C8 accepts the room-coordinated
cache-first read and persistence-before-cache/success/publication flow.

**Affected requirements:** REQ-010/012 hosted rooms and persistent history; the storage/cache
API must also support own-message editing/deletion under REQ-018/071 and preserve reply
structure under REQ-016/067/070. Selecting these objects does not fully cover those outcomes.

`ChatRoomManager` owns a `Map<ChatRoomId, ChatRoom>`. Each room owns a `PersistentChatLog`
interface to persisted messages and a bounded `ChatMessageCache` for messages recently
requested or written. Cache eviction leaves persistent history intact. Edits and deletions
must update the cached representation so old content is not served after a completed mutation.

An alternative considered by the author is to hide caching inside a storage decorator.
This draft follows C7's separate room-owned log and cache collaborators. C8 selects
`ChatRoom` as the coordinator: read from cache or fill it from the log; persist mutations
before cache updates and success/publication. See [design §5.2](chat.md#52-hosted-domain-and-persistence).
Exact methods, storage commitment and failure/concurrency semantics are not yet selected.

C23 / D-021 now select UUID-named log/metadata files and chronological append with
sync-delimited MessagePak records. Exact disk codec, wire/storage identifier encoding,
cache key/eviction policy, room-loading policy and threading remain open. D-014 refines
the reply-conversation model. Read/edit/delete contracts remain domain design work before
CHAT-02 planning; the append direction does not waive physical hard deletion. No application
code or project plan is introduced by these ownership decisions.

## D-014 — Reply conversations and identifying structure

**Status:** Resolved for the room/reply data model, identifier/metadata split, and
in-repository portable group/chat path semantics; code reuse is optional. Path
canonicalization, storage, and lifecycle contracts remain open.

**Basis:** C8, the maintainer's same-room-model direction and tentative UUID/path/reply-target
identifying structure; C9 explicitly confirms the UUID-backed `ChatRoomId`, persisted
`ChatRoomMetadata(id, path, replyTo)`, and `ChatRoom` metadata/log/cache ownership.
The manager uses the stable ID as its key. C10 selects `/foo/bar/baz`-compatible paths;
C11 accepts a small in-repository logical-path value, with MessagePak/MML reuse investigated.
C12 explicitly makes code reuse optional and selects a trailing slash for groups and
no trailing slash for chats. Detailed storage and normalization behavior below remain
author proposals or open contracts.

**Affected requirements:** REQ-016 single-level reply conversations, REQ-067 discoverable replies,
REQ-070 preserved replies after parent deletion, REQ-036 room links, and Should REQ-077 stable
message/conversation UUIDs and direct links; REQ-011 independent nested chat groups/rooms.
These priorities are unchanged.

Represent a reply conversation as another `ChatRoom`, with its own identity, persistent-log
interface and message cache. C8 proposes a parent relationship and a child-conversation
reference on the message being replied to. The selected metadata has one optional `ReplyTo`
containing the parent room identity and parent message identity. A normal room has no reply
target; a reply room points to a top-level message, and creation rejects deeper nesting.

Propose one persisted parent/child association with reverse lookup, enforcing a single child
conversation per parent message. The parent message can expose the child identity without
independently maintaining another authoritative link. Hard deletion removes the parent body
while retaining the structural identity/association and the child's own history. The atomic
storage operations and index format are still open.

C9 selects `ChatRoomId` as a small UUID-backed value and persisted `ChatRoomMetadata`
containing that ID, logical path, and optional `ReplyTo`. Other room properties can be
added when needed. `ChatRoom` owns metadata alongside its log/cache, and the manager stays
keyed by the stable ID. The identifying information lives in metadata rather than a
second rich identifier duplicating those fields. Storage encoding and operational APIs
remain open.

Recommend the child metadata's reply target as the authoritative parent association,
with reverse lookup for the parent's child reference. Metadata must be reconstructible
across host restart without requiring message history to be loaded into memory. Its
storage format, consistency with log creation/deletion, and startup/resource-loading
contracts remain open; C23 / D-021 select its separate sidecar with the same UUID stem
as the log. Including changeable path fields in lookup equality could make
a room appear to change identity when its hierarchy changes. C10 selects slash-separated
logical chat paths such as `/foo/bar/baz`, independent of disk storage.

C12 selects the MML/MessagePak-style kind distinction: `/foo/bar/baz` is a chat path;
`/foo/bar/` is a group path, and `/` is the root group. Groups contain groups and chats.
The trailing slash is meaningful and must survive parsing, comparison, canonicalization,
and storage/wire round trips; segment splitting alone must not collapse the two kinds.
The value can preserve the slash or store an explicit kind with its segments. Group
metadata, child indexing, and other name/normalization rules remain open.

The standard-library `java.nio.file.Path` alternative has useful navigation operations,
but its [default factory, equality and string form](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/nio/file/Path.html)
follow filesystem-provider rules, including platform-dependent case comparison and
separators. C11 selects a small in-repository logical-path value instead, with a portable
slash representation for metadata and the protocol. This does not introduce a general
filesystem framework or provider.

Repository evidence identifies two reuse candidates:
[`MessagePackSerializer.parsePath()`](../../src/main/java/com/myster/mml/MessagePackSerializer.java)
is a package-private validator/splitter returning `String[]`;
[`MML.parsePath()` / private `PathVector`](../../src/main/java/com/myster/mml/MML.java)
retain a trailing empty token for branch/leaf classification. Both require a leading
slash and reject doubled slashes; MessagePak also explicitly represents root as zero
segments. Neither parser performs dot-segment normalization. These are lexical building
blocks rather than an already reusable immutable path object.

C12 supersedes the author's preference for a shared lexical extraction: reuse is optional
because chat and serialization may diverge. Adopt the semantics without requiring shared
implementation or a common path type. Sharing a small helper, adapting the existing code,
or implementing the chat value separately are all valid choices. The MessagePak splitter
discards the trailing slash, so direct reuse must retain kind elsewhere in the chat value.
If code is shared, preserve the serializers' public string APIs and behavior; their existing
path-operation tests provide regression cases. Exact naming and helper scope are local
implementation details. Chat name/canonicalization, group persistence, and path-change link
behavior still need explicit contracts before persistent formats freeze.

An alternative is to give replies a separate domain/storage type; reusing the selected room
model shares history/cache behavior. A path-based composite lookup key is rejected in
favor of C9's stable UUID-backed key and separate metadata. Define name/normalization
rules, how a path locates reply conversations, and what existing links do if it changes before
freezing the storage or URL schema. Rename/move features and path redirects are not
selected by this data-model decision.

## D-015 — Asynchronous client command API

**Status:** Resolved for the public async-result pattern; signatures, lifecycle and
timeout/error details remain open.

**Basis:** C15 explicitly selects Myster/Nuggu asynchronous conventions like the high-level
UDP transaction APIs. Repository evidence in
[`MysterDatagram`](../../src/main/java/com/myster/net/client/MysterDatagram.java) and
[`MysterDatagramImpl`](../../src/main/java/com/myster/net/datagram/client/MysterDatagramImpl.java)
identifies `PromiseFuture<T>`, with result/exception completion and invoker-dispatched listeners.
C14 supplies the command numbering and session-control purposes.
C16 locates the outgoing-command/reply path on the normal client and incoming execution
on the server; it requires a separate registered handler path for unsolicited events.
C17 places the ready command API and basic event/control handling in the returned
`ClientChatManager`, which is bound separately to the UI under D-017.

**Affected requirements:** REQ-010 hosted operations; REQ-012/018/027/053/071 history,
mutations, search and read-state requests. C15 is an engineering/API choice, not a change
in product priorities.

Return `PromiseFuture<T>` from client command operations without waiting for the peer's
reply. High-level methods can decode typed results as UDP operations do. The author proposes
registering the promise completion against the session's command number before output,
then resolving it when the matching reply arrives. Error, command-timeout and connection
failure outcomes use the same future. Exact operation signatures, wire-error decoding,
exception types, deadlines and admission/cleanup behavior still need design.
Result listeners are attached dynamically to each invocation. They do not require a
permanent command executor registration on the client. Event/control handlers instead
use the separate callback dispatch under D-016; fire-and-forget sending allocates no
pending command-result promise. The normal server leaves the initiating role unused.

Cancellation follows the existing `PromiseFuture` contract: make that operation's result
moot without promising remote work stopped. Keep the shared session and other requests
live. Pending-entry/late-reply handling must preserve invocation identity; no wire-level
remote-abort guarantee is added. Connection liveness controls and command completion
deadlines remain independent.

The UDP reference returns high-level futures with `.useEdt()`. The author recommends that
default for high-level chat results, while callers can use the existing `withInvoker(...)`
boundary adapter for another context. Transport/pending state remains owned by the session;
it does not run on the public listener invoker. Exact default-invoker API details remain open.

For command-result delivery, C15 selects the existing Myster/Nuggu API rather than a
parallel callback/future abstraction. Unsolicited events use C16's registered handlers.
UDP retransmission machinery and its packet format are not imported into
the TCP chat protocol. CHAT-01 owns pending-result integration; CHAT-02 and later projects
supply operation-specific result decoding and caller behavior. The client future does not
change C13's server-side command adapter or select a server handler executor/future API.

## D-016 — Endpoint roles and incoming event handlers

**Status:** Resolved for the handler/promise split and normal endpoint roles; exact
registration, context and lifecycle APIs remain open.

**Basis:** C16 explicitly separates outgoing command invocation/reply handling from
incoming command execution, using the UDP transaction structure as a reference. Events
and keep-alive are fire and forget at framework level. The client needs registered event
handlers, while command result listeners are attached per invocation through `PromiseFuture`.
C16 also clarifies that handler behavior and event interests differ by endpoint role;
sharing the dispatch mechanism does not require identical handlers or event catalogs.

**Affected requirements:** REQ-010 hosted interaction and live updates; shared command/event
foundation for REQ-012/018/027/053/071. This refines D-003/004/007/015 without changing priorities.

Use similar session/framing/sending/handler structures at both endpoints, with independently
configured roles. The normal client encodes/sends commands, decodes replies and completes
pending promises. It registers incoming event/control handlers and no command executors.
The normal server executes registered commands and sends correlated results and events;
its command-initiating role is unused. Server domain-service bindings are not required
on the client merely to receive events.

Client and server have their own concrete handler implementations, registrations and
context bindings. Each registers the event types it needs; control types may overlap,
while application event catalogs can differ. Exact event lists remain open. Sharing
the registry/handler abstraction does not share the endpoint's application behavior.

Incoming command replies go to the pending invocation selected by correlation number.
New command requests go to registered executors, using D-007's result adapter. Incoming
events and controls go to registered handlers. Event/keep-alive sends do not create
command-result promises; any explicit control response remains control-handler work.
Client event handlers are registrations for unsolicited traffic, independent of the
listeners attached to a particular command's future.

This follows the routing split visible in
[`TransactionManager`](../../src/main/java/com/myster/transaction/TransactionManager.java):
replies notify outstanding transactions; requests select registered server protocols.
Reuse the architectural pattern; no UDP packet/retransmission dependency is introduced.

C1's ability to support command initiation in either direction remains in the protocol.
The complementary roles can be enabled explicitly, but there is no requirement to activate
or populate unused machinery in normal clients/servers. An unregistered request must not
fall through to command-result completion or implicit execution. Its precise unsupported
response policy, client handler lifetime/removal and invoker/context APIs remain open.

The alternative of forcing full command initiation/execution on both endpoints is not
selected by C16. The role split also avoids adding a permanent client command-result
handler registry when invocation-specific future completion already provides that path.
CHAT-01 owns role/context integration and incoming client event/control dispatch.

## D-017 — Chat connection and client model

**Status:** Resolved for the dedicated-connection factory, model/view boundary and
manager ownership of pending local sends;
exact facade signatures, model invoker/binding and lifecycle APIs remain open.

**Basis:** C17 selects a stream-suite-style `connectToChat(...)` returning a preconfigured
`ClientChatManager`, followed by `new ChatPane(manager)`. The UI reflects the manager's
chat state. C15/16 supply its command promises and endpoint-specific incoming handlers.
C19 confirms that pending local ghosts belong in the manager's model.

**Affected requirements:** REQ-010 client interaction; shared client-state foundation for
REQ-053/054/055 read state and resume. This does not complete their still-open semantics.

Open a new dedicated authenticated chat connection, enter the chat section and return a
manager owning the session, command initiator/reply matching, basic event/control handlers
and keep-alive lifecycle. View construction binds to that model; it does not establish
another connection or start another reader. The manager remains independent of Swing widgets.

The author's integration recommendation is a blocking `MysterStream.connectToChat(params)`
delegating section work to the existing `StandardSuiteStream` implementation. This preserves
the stream-facade convention and leaves caller threading to `PromiseFutures.execute(...)`
or a worker. The connected manager's commands remain asynchronous. Ownership must transfer
to the manager rather than using a generic open/call/close section helper that closes the
socket on return. Setup failure releases the partially established connection.

Pending local sends belong in the manager's model under C19, so rebinds share the same state.
The author recommends one owner for mutable client model state, coherent initial snapshot/
change subscription, and EDT delivery to Swing views. Client receive/output work can use the current blocking
TLS stream path off the EDT; a client selector conversion is not selected by this boundary.
Exact execution, invoker, handler/view removal and manager disposal contracts remain open.

An alternative is to let each pane own networking and a separate pending-message list.
C17's model/view direction instead makes the manager the reusable model/protocol owner.
CHAT-01 supplies connection/session and manager foundations, CHAT-02 adds domain message
state/operations, and CHAT-03 binds the pane; these delivery boundaries remain tentative.

## D-018 — Local send feedback and authoritative message events

**Status:** Resolved for temporary local feedback, ack-UUID matching, normal ack-before-event
order and event-timestamp placement; exact encoding and failure/recovery remain open.

**Basis:** C17 selects immediate temporary display, `sendChatMessage` with conversation address
and text, an acknowledgement carrying the message UUID, and an event with that UUID and a
timestamp. C18 accepts temporary ghost/confirmed duplication, prefers ack before event in
normal sending, and retains the ghost until the authoritative event appears. No extra
client message UUID or send token is required for early-event matching.
C19 confirms manager ownership of those temporary entries.

**Affected requirements:** REQ-010 posting/live display and REQ-012 stored history. Message
identity also contributes to Should REQ-077; its UUID/direct-link priority is unchanged.
Immediate local feedback is the maintainer's C17 design input, without an invented latency target.

Keep temporary entries in the `ClientChatManager` conversation model under C19,
associated with their command invocation. Add them at the end immediately. The server persists
the accepted message, queues its correlated UUID acknowledgement, then publishes the timestamped
message event. A direct posting Handler can use existing `sendResult` followed by publication;
ordinary commands retain D-007's automatic result adapter.

An ack completes the command promise and associates its UUID with the ghost. It does not yet
replace the ghost with a fully confirmed display record. The event supplies that record and
placement; merge by conversation/message identity and remove the ghost. If an event is processed
before its ack, retain the event and reconcile when the later ack supplies the association.
C18 permits temporary display of both in that case. Do not guess associations from text or
arrival order, and do not insert multiple confirmed records for repeated receipt of one UUID.

Confirmed messages are ordered using the event timestamp. The author proposes a host-assigned
message timestamp and stable UUID tie-breaker; timestamp units/encoding, clock policy and exact
tie-breaking remain open. Normal wire order and callback order are separate, so the model
still supports both ack/event completion orders. Cross-connection delivery is not ordered.

Client-generated canonical UUIDs and a separate echoed client send token were considered to
match early events immediately. C18 chooses simpler ack-only matching and accepts its transient
ghost state. Known rejection, unknown outcome after lost ack, missing events, cancellation,
history/reconnect reconciliation and publication failures still need explicit contracts.
An acknowledged stored message stays accepted even if its event cannot be delivered immediately.
No automatic retry or exactly-once operation guarantee is selected.

CHAT-02 owns the posting/ack/event and model reconciliation contract, with CHAT-03 rendering
the pending/confirmed state. The pending RPC entry may be released after the ack while its
separate local display ghost remains until event/history reconciliation.

## D-019 — Server-scoped connected people

**Status:** Resolved for roster scope, active-chat eligibility, complete-list command
and CID/name connect/disconnect events. Session bookkeeping, snapshot consistency and
exact schemas remain open.

**Basis:** C20 selects a server-wide current-connection list, independent of text rooms,
and confirms P1 / Must priority. Only an open chat connection qualifies. C21 selects
a command returning the complete list and events for people coming/going. Person
objects contain CID and name. Requirements U14 / Q-025 record the confirmed scope.

**Affected requirements:** REQ-078 (Must, P1); REQ-031 remains independent of live media.
The future room voice roster remains companion REQ-030.

The host owns its active chat roster. `ClientChatManager` mirrors it using the full-list
command and incoming connection events; `ChatPane` reflects that state across text-room
changes. The command uses normal correlated replies; events are one-way notifications.
Both list entries and event person objects carry CID and name. Access grants, past visits
and other service connections alone do not put a person on this list. Connection status
is binary and specific to the host, with no global Myster availability state.

The author proposes per-CID session bookkeeping: first active chat session adds a person,
last removal removes them. Keep this at the server session boundary, outside persisted
room logs. Sequence snapshot capture/reply queueing with roster mutations/events, then
apply those replies/events in order on the client model owner. Exact session admission,
loss detection, name sourcing/changes, multiple-session semantics, initial-load/error
behavior and reconnect refresh still need design. A stale snapshot must not overwrite
newer connection events through independently scheduled callbacks.

CHAT-01 tentatively owns the session/roster protocol and model foundation; CHAT-03
displays the host list. Neither requires room-reader tracking, a permanent membership
database, configurable privileges or live-media implementation.

## D-020 — Person-icon retrieval

**Status:** Resolved for a separate Should command, square size up to 128 pixels,
32-bit image data and client-understood image formats; exact encoding and lifecycle
remain open.

**Basis:** C22 / requirements U15 select a command requesting someone's icon with
requested square size and formats understood. PNG is the usual encoding. The
maintainer confirms Should priority, separate from the P1 / Must roster.

**Affected requirements:** REQ-079 (Should); REQ-078 must remain usable with CID/name
when icons are unavailable or requests are pending.

The client requests a person's icon and the server responds using an understood
encoding. Define the target identity, requested size, format identifiers, selected
response encoding and image bytes in the later schema design. Do not embed image
bytes in every roster event or make roster loading wait for icon retrieval.

The author proposes sharing fetched representations through client model state.
Icon sourcing/storage, resizing, absent-icon/no-common-format behavior, cache lifetime
and invalidation, and bounded decoding remain open. No icon-upload/editing workflow
is selected. This is an optional client/content capability in the tentative CHAT-03
boundary, using CHAT-01's existing asynchronous command path.

## D-021 — Conversation files and date seeking

**Status:** Resolved for UUID-named conversation/metadata files in private data,
chronological append, length-prefixed MessagePak header/entries, sync-based seeking
and a trailing sync. Exact marker/escape codec, metadata encoding and physical
mutation/recovery contracts remain open.

**Basis:** C23 selects a conversations subdirectory beneath Myster's private data root,
a UUID-named log and same-stem metadata file with another extension, and a header followed
by alternating sync markers and entries. Dates increase through the file as new entries
append. Header/entries are length plus MessagePak. The illustrative marker is a run of
dashes escaped in data by inserting `Z`. A candidate sync is checked by skipping the
next four-byte length's payload and finding another sync.
C24 confirms the trailing sync. After considering escaping fields before building
MessagePak, the maintainer proposes a custom writer taking serialized MessagePak bytes,
applying `Z` escaping and writing the resulting byte array, reversed by the reader.

**Affected requirements:** REQ-012 persistent history and REQ-055 history positioning;
REQ-011 room metadata and REQ-016/067/070 reply metadata/structure. Physical mutation
must still satisfy REQ-018/071 own-message deletion/editing and REQ-066 image cleanup.
Selecting a log layout alone does not complete those outcomes or full-text REQ-027.

Use `MysterGlobals.getPrivateDataPath()` as the existing root, with a conversations
subdirectory. Ordinary and reply conversations share this layout. Logical chat paths
stay in metadata, independent of UUID filenames. Extensions, sidecar encoding, header
fields/versioning, creation consistency and resource-opening policy remain to be defined.

The log stores a length/MessagePak header, then sync/length/MessagePak entries, with
a trailing sync after the last entry. An empty log has its header and terminal sync.
Appending uses that existing sync as the next entry's opening boundary, then writes its
length/payload and a new terminal sync. The final sync is not an empty entry.

For C24's whole-byte alternative, the author recommends serializing MessagePak, escaping
the complete byte array and writing `[stored length][escaped bytes]`. Reading reverses
those steps: read the stored bytes, unescape, then decode MessagePak. The byte array is
the direct record payload in this proposal. This preserves internal MessagePak lengths
and covers binary fields/numeric arrays as well as text, without escaping model values.
Value-level escaping before MessagePak construction is possible but needs coverage of
all relevant serialized representations. Exact codec rules remain to be finalized.

The original message/header can contain the marker. C23's skip check requires the
stored length to count escaped on-disk payload bytes. It must not count only the
original serialization length or include the sync marker.

For a twelve-dash marker, the author proposes inserting `Z` after every eleven consecutive
payload dashes, including before an original `Z`: the marker becomes `-----------Z-`,
while literal `-----------Z-` becomes `-----------ZZ-`. Replacing only the complete marker
would lose that distinction. Exact marker bytes, framing-boundary interactions, length
bounds/encoding and malformed-escape handling remain codec design work.

Validate a candidate by bounding its length, computing the following boundary safely
and checking the next marker; decode the record before using its date. This structural
check is not a checksum. C24's trailing sync allows the same next-marker check for the
newest entry. EOF immediately after the terminal marker is a clean boundary; it does
not require reading another length. Interrupted appends still need a recovery contract.

Date search aligns a byte seek to a validated record and compares its date, preserving
search progress after alignment. A recent-history read scans backward far enough to
find a boundary even when an entry exceeds the first scan window. Stored search dates
must be nondecreasing; timestamp/clock rollback policy and equal-date paging remain open.
Readers also need a complete-record boundary during concurrent append.

New-message append does not select immutable storage for edits/deletes. Appending a
deletion marker alone retains the original content and fails hard deletion. Select a
physical rewrite/compaction or other removal mechanism, maintaining cache consistency
and reply structure. Interrupted-write recovery, metadata/log consistency and the
persistence point before ACK remain open before CHAT-02 planning. This selects a
file-backed direction; a database or separate date index is not required by this decision.
