# Myster Chat — architectural decision log

**Parent:** [Epic technical design](chat.md)\
**Requirements:** [Text-chat revision 0.10](../requirements/chat.md)\
**Started:** 22 November 2026

`Resolved` records a selected design direction, not implemented behavior or
approval of the whole epic. C1 is the maintainer's protocol description recorded
in [design §1](chat.md#1-purpose-and-sources). Proposed refinements remain
separate from C1. Requirement links identify affected outcomes; they do not
claim that selecting a transport fully covers those outcomes.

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
Actual subscriptions, recipients, replay, and reconciliation remain to be designed.

## D-005 — Draft envelope, framing, and correlation rules

**Status:** Proposed.\
**Basis:** Author proposal grounded in the existing framed MessagePak stream
methods and the semantics selected by D-002/003; not maintainer-approved fields.\
**Affected requirements:** REQ-010/021; shared engineering contract for all chat RPC/events.

Propose existing four-byte big-endian length-prefixed MessagePak frames with an
explicit chat bound. Proposed keys are `type`, `commandType` or `eventType`,
`reply`, `id`, and `payload` as applicable. Each endpoint independently allocates
its outgoing request numbers and resolves replies only through its own pending
table. Numbers are not reused within a session, even after a timeout. Equal
numbers on opposite endpoints are safe because request and reply routing differ.

Alternatives: unframed incremental MessagePack; numeric rather than string type
identifiers; flat subtype fields rather than a nested payload; globally partitioned
ID spaces or an explicit initiator field. Existing framing and local pending
tables offer a simple fit with C1, but the exact schema is not frozen.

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

Alternatives include self-asserted identity in chat payloads, anonymous chat, or
opening a new connection per operation. Those do not supply the requested
identity/long-lived object-stream foundations without additional mechanisms.

Resolve missing-identity policy, handshake/versioning, heartbeat/read timeouts,
bounded queues and worker lifecycle, disconnect cleanup, and reconnect uncertainty
before CHAT-01 planning. The existing identity path is evidence for feasibility,
not a complete implementation or compatibility test. Later access controls must
apply across domain operations; a protocol identity must not imply file grants
or optional chat-admin privileges.
