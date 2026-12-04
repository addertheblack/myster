# Myster Chat — architectural decision log

**Parent:** [Epic technical design](chat.md)\
**Requirements:** [Text-chat revision 0.10](../requirements/chat.md)\
**Started:** 22 November 2026

`Resolved` records a selected design direction, not implemented behavior or
approval of the whole epic. C1–C6 are the maintainer's protocol, server-core,
shared-I/O, framing, and transport-refactor inputs recorded in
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
interpretation of the dictated direction wording.\
**Affected requirements:** REQ-010; request/result foundation also serves history,
own-message operations, read state, and search under REQ-012, REQ-018, REQ-027,
REQ-053, REQ-071. Operation schemas remain undesigned.

Either endpoint can initiate a command. Requests carry a subtype and correlation
number; replies indicate that they are replies and echo the number. Many requests
can be outstanding, and completions need not follow request order. The Boolean
does not designate the TCP client's direction.

Alternatives include lockstep requests or restricting initiation to the TCP
client. Both would lose the asynchronous, bidirectional behavior C1 requests.
Consequences: reception must continue while commands are outstanding; each
endpoint needs pending-reply state. Correlation does not imply durable delivery,
idempotency, or an exactly-once operation guarantee.

## D-004 — Typed one-way events

**Status:** Resolved.\
**Basis:** C1 explicitly distinguishes typed events from RPC commands.\
**Affected requirements:** REQ-010 live updates; possible later consumers include
REQ-026/073. Companion live-presence REQ-030 stays in its own epic.

Either endpoint can send an event with an event subtype defining its fields.
Events notify without requiring an RPC response/correlation pair. Keep protocol
liveness ping/response and disconnect controls distinct from application events.

An alternative is to model every notification as a command requiring a reply;
that would erase C1's explicit notification distinction. New-message, person-ping,
call-invitation, and presence examples are possible subtypes, not scope additions.
The subsequent C2 clarification selects conversation subscriptions as the live
recipient model for text events (D-008). Subscription operations, replay, and
reconciliation remain to be designed.

## D-005 — Draft envelope, framing, and correlation rules

**Status:** Proposed overall; length-prefix framing resolved from C4.\
**Basis:** C4 selects the existing framed MessagePak wire format. Envelope fields,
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
`reply`, `id`, and `payload` as applicable. Each endpoint independently allocates
its outgoing request numbers and resolves replies only through its own pending
table. Numbers are not reused within a session, even after a timeout. Equal
numbers on opposite endpoints are safe because request and reply routing differ.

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
`ConnectionContext.callerCid`; identity is a core requirement even without roles.\
**Affected requirements:** REQ-001/002, REQ-018/071 authorship, REQ-053 per-CID state,
and REQ-031 independence from live media.

Propose a dedicated long-lived chat section over the existing authenticated TLS
path, with participant identity derived from the peer certificate, host identity
checked against the expected target when known, and one session owner for receive,
serialized writes, pending requests, event dispatch, and disposal. Keep blocking
network/command work off the Swing EDT. End the dedicated connection on session
termination so the outer section dispatcher cannot race a lingering chat reader.
The server's async dispatch and handler-context direction is now selected by
C2 under D-007, and C3 selects shared server I/O ownership under D-009. That does
not resolve the remaining identity/lifecycle proposals here or the TCP/TLS
transport integration.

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

**Status:** Resolved as the target architecture; execution/API details remain open.\
**Basis:** C2 selects an async core dispatching complete MessagePak objects to
object-type handlers, command-subtype handlers, and a context for server interaction.\
**Affected requirements:** REQ-010; shared execution foundation for conversation,
history, mutation, and read-state operations under REQ-012/018/027/053/071.

The server core decodes complete objects and dispatches by top-level type. Each
supported type has a handler. The command handler routes requests through a
command-subtype registry and resolves replies through the session's pending table.
Handlers receive context providing access to the originating session and server
services. Reception continues while handlers wait for asynchronous work.

Alternatives include one large handler switching over all operations, or doing
each operation synchronously in the receive loop. C2 selects separate handlers
and an async core. C3 subsequently selects shared server I/O ownership in D-009;
the handler executor and future API remain open.

Consequences: CHAT-01 owns dispatch, request metadata, and context/session contracts;
CHAT-02 supplies hosted conversation services and command implementations. Proposed
context capabilities are in [design §4.6](chat.md#46-async-server-core-and-handler-context).
Worker/queue bounds, handler failure isolation, ordering of concurrent mutations,
and exact interfaces remain open. The existing section-entry `ConnectionContext`
is an input to constructing chat context, not evidence those APIs already exist.

## D-008 — Conversation subscriptions and text events

**Status:** Resolved for the publication model; detailed subscription/consistency
contracts remain open.\
**Basis:** C2's `sendTextMessage` example publishes a new-text event to people
subscribed to messages from that conversation.\
**Affected requirements:** REQ-010/012; REQ-031 keeps text independent from live
media, and REQ-053 keeps subscription distinct from read state. Applicable optional
access restrictions remain REQ-004–007.

Route new-text notifications through the target conversation's subscriptions.
The command handler uses server services through its context to accept the message
and publish an event; the command's correlated result is a separate exchange.
This selects subscribed recipients rather than broadcasting every message to
every connected participant or requiring clients to poll for every new message.

Author proposals in [design §4.7](chat.md#47-conversation-subscriptions-and-text-publication)
make subscriptions session-scoped, include a subscribed sender, and persist accepted
messages before success/publication. None of those refinements is an additional
user confirmation. No subscriber acknowledgment is required by the event model.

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
