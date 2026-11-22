# Epic Technical Design Document: Myster Chat

**Revision:** Initial draft — 22 November 2026\
**Architectural maturity:** Exploring; protocol foundation captured, epic design incomplete.\
**Delivery state:** No chat implementation or project plans created by this design.\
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
- **E1 — Repository evidence:** the stream section dispatcher, MessagePak
  codec/framing, TLS identity context, and server-link facilities linked below.
- **Author proposals:** draft field names, framing reuse, correlation-number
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
| [ConnectionRunnable](../../src/main/java/com/myster/net/server/ConnectionRunnable.java) / [ConnectionSection](../../src/main/java/com/myster/net/server/ConnectionSection.java) | Reads an integer section number and dispatches to a section handler. | The chat handler owns its session until it terminates. |
| [ServerStreamHandler](../../src/main/java/com/myster/net/stream/server/ServerStreamHandler.java) | Sends and flushes the standard acceptance byte `1` before invoking the section body. | Reuse the existing section-entry convention; no MessagePak frames before acceptance. |
| [ServerFacade](../../src/main/java/com/myster/net/server/ServerFacade.java) | Registers connection sections. | Register the future chat handler through the existing server. |
| [MessagePak](../../src/main/java/com/myster/mml/MessagePak.java) | Existing MessagePack map/tree API and bounded decoder. | Reuse Myster's serializer rather than a second object serialization system. |
| [MysterDataInputStream](../../src/main/java/com/myster/net/stream/client/MysterDataInputStream.java) / [MysterDataOutputStream](../../src/main/java/com/myster/net/stream/client/MysterDataOutputStream.java) | Read/write MessagePak with a four-byte integer length prefix; the reader supports an explicit byte bound. | Existing framing is a candidate for the object stream. |
| [MysterSocketFactory](../../src/main/java/com/myster/net/stream/client/MysterSocketFactory.java) / [ConnectionContext](../../src/main/java/com/myster/net/server/ConnectionContext.java) | The client factory uses STLS/TLS; the server context carries a caller CID when a TLS peer certificate was obtained. | Ground participant identity in the connection, with explicit handling for missing identity. |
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
resumes reading section integers. This socket-ownership detail is a proposal
to make the section switch safe, not implemented behavior.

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

**Author framing proposal, [D-005](chat-decisions.md#d-005--draft-envelope-framing-and-correlation-rules):**
reuse `writeMessagePack` / `readMessagePack(maxBytes)`:

```text
[4-byte big-endian encoded byte length][one MessagePak map]
[4-byte big-endian encoded byte length][one MessagePak map]
...
```

TCP is a byte stream; a socket read is not an object boundary. Each direction
needs one frame decoder and serialized whole-frame writes so independent
senders cannot interleave bytes. Choose an explicit chat frame bound before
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

For persistent text, a useful proposed distinction is a send-message **command**
returning acceptance/failure and a new-message **event** announcing an accepted
message. The concrete subtype names, recipients/subscriptions, event ordering,
and duplicate/reconnect reconciliation are undecided. Events do not by themselves
guarantee durable delivery or replace hosted history.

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

Each endpoint needs a session owner for socket lifetime, a receive loop, serialized
frame output, command dispatch/pending replies, and event dispatch. Network I/O
and command work run away from Swing's EDT; UI updates marshal to it. Queue bounds,
backpressure, worker ownership, cancellation, shutdown cleanup, and stale-session
UI results still need design. A disconnect must release pending callers and
session resources. Reconnect needs reconciliation rather than blindly replaying
pending mutations whose result may have been lost.

### 5.2 Hosted domain and persistence

Design the host's independent group/room hierarchy, conversation/message records,
one-level reply ownership, persistent history, and mutation ordering. Author hard
deletion must remove actual content/images while preserving reply structure;
optional moderator removal retains hidden content. Define storage, transactions,
image ownership/cleanup, restart behavior, and migrations together. No database
or storage format is selected in this draft.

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
| [REQ-010 — Hosted room conversations](../requirements/chat.md#32-rooms-persistence-private-conversations-and-threads) | Must — Proposed; U9 removes access-control prerequisite | [Hosted domain — open](#52-hosted-domain-and-persistence) | Gap |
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
| D-005 framing/envelope proposal | Shared wire contract; bounds affect image transfer and memory use. | Protocol foundation: settle key/type registry, limits, ID range, error and late-reply policy. |
| D-006 identity/session proposal | Authorship, mutations, read-state ownership, resource lifetime. | Protocol foundation: specify peer/host verification, missing-identity behavior, queue/worker ownership, shutdown. |
| Session establishment/versioning | Compatibility and when normal operations may begin. | Protocol foundation: define handshake and unsupported-version/type behavior. |
| Ping/disconnect contracts | Idle connection behavior and clean termination. | Protocol foundation: define matching, deadlines, and close behavior against existing socket timeouts. |
| Command/event catalog and recovery | Correct history/live handoff and uncertain writes after connection loss. | Hosted conversation design: specify schemas, persistence acknowledgments, subscriptions, reconnect and deduplication. |
| Requirements A-006–008 and proposed priorities | Read semantics, current-host navigation, optional notifications. | Carry forward explicitly; resolve implications while designing the affected flows. No assumption is user approval. |

Planned protocol validation includes multiple outstanding requests, out-of-order
replies, simultaneous requests with equal IDs from both endpoints, events/controls
interleaved with RPC, fragmented/coalesced TCP reads, concurrent senders, malformed
or oversized maps, rejected section entry, and connection loss with pending work.
Check idle liveness and disposal against existing TLS/socket read timeouts.
These are future acceptance scenarios, not tests run for this documentation change.

Epic validation must additionally cover all Must outcomes in the requirements:
normal-host restart and history, per-CID read state, next-unread navigation,
one-level threads and deleted parents, own-message operations, rich text and UTF-8,
titled links/images and deletion, single-conversation search, discovery, and room
URLs. Image/content and desktop testing need real integration; a protocol-only
test or successful HTML demo cannot establish them.

## 8. Candidate delivery areas

Project boundaries are intentionally tentative until the remaining architecture
is designed. These areas are dependency hints, not a mapping of priorities to phases.
No plan or implementation-summary paths below exist yet.

| Candidate | Intended outcome and boundary | Dependencies / unresolved acceptance | Proposed artifact pair |
|---|---|---|---|
| CHAT-01 `chat-protocol` | Section `6000`, framed session, controls, bidirectional command/reply and event dispatch. | Settle §7 shared contracts and identity/lifetime behavior; validate protocol scenarios. | `docs/plans/chat-protocol.md` / `docs/impl_summary/chat-protocol.md` |
| CHAT-02 `chat-hosted-conversations` | Durable rooms, hierarchy, messages, one-level replies, authorship and mutations. | CHAT-01; storage, command catalog, image/deletion boundaries and recovery need design. | `docs/plans/chat-hosted-conversations.md` / `docs/impl_summary/chat-hosted-conversations.md` |
| CHAT-03 `chat-desktop-content` | Native conversation navigation, composition, hosted images and titled links. | CHAT-02; editor/content/transfer contracts and room URLs need design. | `docs/plans/chat-desktop-content.md` / `docs/impl_summary/chat-desktop-content.md` |
| CHAT-04 `chat-history-unread-search` | Hosted read state, resume context, next unread and conversation search. | CHAT-02/03; read semantics, paging/live handoff and search contracts need design. | `docs/plans/chat-history-unread-search.md` / `docs/impl_summary/chat-history-unread-search.md` |

All candidates remain unimplemented and not ready for bounded planning. Optional
features need explicit design/disposition before the final project breakdown;
they are not assigned to an automatic “later phase.”

## 9. Scope review and convergence status

This initial draft has not reached the entry test for formal convergence: much
of the end-to-end architecture remains undesigned. A formal combined scope and
convergence review will follow when those elements have credible mechanisms.
Initial scope/dependency observations:

- Reusing stream dispatch, TLS, and MessagePak avoids a parallel connection and
  serialization stack. Shared asynchronous dispatch is justified by C1; a generic
  integrations/plugin framework is not needed.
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
  and correlation number; D-004 typed one-way events.
- **Unresolved decisions that block implementation:** D-005/006 and §7 contracts
  prevent a bounded protocol implementation plan; §5 domain/content/history/link
  gaps prevent whole-epic convergence. These are design tasks, not newly discovered
  product-intent blockers requiring the requirements to be reopened.
- **Assumptions needing validation:** requirements A-006–008 remain explicit;
  CHAT-01 must validate long-lived section ownership/TLS timeout behavior and the
  proposed framing/dispatch mechanism before relying on them. Failure requires
  revising session mechanics. §5.4 must resolve read semantics before CHAT-04.
- **Must Haves not fully satisfied:** all Must rows currently marked `Gap` in §6
  need complete design coverage; the protocol foundation alone does not cover
  the hosted-chat requirements. No Must is waived or demoted.
- **Deferred work and future implications:** no new priority or delivery-scope
  deferral is decided. Optional designs remain open under §5.6; imported live-media
  work stays in its own epic and must retain the same-room boundary.

**Outcome: Exploring, not converged.** Next, refine the protocol contracts and
develop the hosted conversation model. CHAT-01 is a candidate first project,
not yet ready for an implementation plan. This draft deliberately leaves room
for further design input rather than presenting unresolved details as settled.
