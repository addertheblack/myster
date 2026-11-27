# Channel-based server transport and TLS handoff

**Status:** Plan for review; no implementation performed.\
**Date:** 26 November 2026.\
**Scope:** One shared-server transport refactor, identified as CHAT-00 in the
[chat design](../design/chat.md#8-candidate-delivery-areas), before CHAT-01's chat protocol.\
**Sources:** The maintainer's blocking/channel/TLS discussion and explicit refactoring-plan
request; [chat transport decision D-009](../design/chat-decisions.md#d-009--shared-server-io-loop).
[Text-chat requirements revision 0.10](../requirements/chat.md) supplies downstream identity
and hosted-text outcomes, not a requirement to implement chat in this project. The chat epic
remains Exploring; this independently bounded transport prerequisite does not assert convergence.

> **Related plan:** [Dynamic port change support](./dynamic-port-change.md) — predecessor: defines operator replacement while accepted connections continue on the old port.

> **Related plan:** [Private types access enforcement](./private-types-access-lists-milestone5.md) — predecessor: derives caller identity at TLS negotiation and preserves private-file enforcement.

> **Related plan:** [Private type join links](./private-type-join-links.md) — predecessor: invitation redemption requires the authenticated connecting identity over the existing TLS stream.

> **Related plan:** [Thumbnail transfer protocol](./os-thumbnails-part-2.md) — predecessor: section 79 mixes MessagePak headers with raw image bytes and supports subsequent sections.

> **Related plan:** [Search-result thumbnails and hover previews](./os-thumbnails-part-5.md) — predecessor: retains expected-host verification, same-socket identity discovery, and transport-owned read timeouts.

> **Related plan:** [Private type metadata resolution](./private-types-access-lists-milestone3.md) — predecessor: access-list distribution remains a blocking operation on a reusable MysterSocket.

## Design Section

### 1. Summary

Replace the incoming server's ordinary-socket/TLS implementation with a channel-backed
transport that continues to expose blocking `MysterSocket` streams to existing handlers,
then permits an explicitly selected section to transfer the same connection and TLS state
to a shared asynchronous I/O service. Preserve existing peers, section formats, identity,
timeouts, throttling, downloads, and listener rotation. This changes the shared encrypted
server path, so compatibility verification precedes async integration and production cutover.

### 2. Non-goals

- Chat section 6000, chat envelopes, frame limits, RPC/event dispatch, storage, subscriptions,
  or UI. Validate handoff using a test-only section rather than registering a new public protocol.
- Converting existing section handlers or file transfer code to asynchronous operations.
- Migrating outgoing client connections away from their existing `TLSSocket` implementation.
- Changing section numbers, STLS negotiation, certificate trust policy, CID derivation,
  private-type authorization, MessagePak encoding, or thumbnail/download byte formats.
- Replacing UDP networking, introducing a networking framework, or changing global bandwidth
  preferences/algorithms. Existing wrappers remain the blocking compatibility path.
- Reworking discovery, mDNS/UPnP policy, download queues, or adding stronger read/idle deadlines.

### 3. Assumptions & open questions

The discussion establishes channel-backed acceptance, existing blocking handlers, engine-based
TLS, and a shared I/O owner for explicitly asynchronous connections. The following are author
implementation decisions within that direction, rather than additional maintainer confirmations:

- Keep physical channel I/O blocking for ordinary sections. Switch only a handed-off connection
  to non-blocking mode. Use the same TLS engine and retained buffers across that switch.
- Add a server-specific `MysterSocket` implementation. Preserve the public stream facade and
  outgoing TLS path, sharing identity/TLS configuration where appropriate.
- Make transfer a typed section result. Existing handler bodies remain synchronous and return
  through the common server handler wrapper; an async result permanently leaves outer section
  dispatch for that dedicated connection.
- Supply generic decrypted-byte receive/send APIs. MessagePak frame assembly belongs to the
  downstream protocol, not to this transport and not to every legacy connection.
- Initially allow 120 handed-off sessions independently of the existing 120 blocking workers;
  this is a conservative internal default, not a promised performance target or a new preference.

No product question blocks writing this plan. Engine progress under concurrent read/write,
retained-buffer handoff, and throughput are implementation validation gates. Prove them before
switching the shared production TLS path. If this mechanism fails those gates, revise this plan
with evidence; do not silently replace it with an all-connections reactor or a new wire protocol.

### 4. Proposed design

`Operator` accepts channel-backed sockets while retaining its blocking accept loop. A connection
worker creates a channel-backed `MysterSocket` and performs the existing integer-section
dispatch. On STLS it sends the existing acceptance byte and establishes TLS using an engine.
The existing section handler still receives blocking, decrypted data streams through its
`ConnectionContext`; it does not know about channel readiness or TLS records.

The transport owns the channel, TLS engine when present, buffered ciphertext/plaintext, and
pending ciphertext output. It has a blocking driver for legacy sections and an asynchronous
driver for transferred sessions, sharing the TLS record/progress machinery. The blocking driver
must support a reader and writer concurrently without holding one global lock across network
waits. The selector driver never calls a blocking stream, application handler, bandwidth sleep,
or TLS delegated task on the I/O thread.

When a section explicitly selects async ownership, the dispatcher reserves a session slot,
finishes the standard acceptance response, retires blocking stream access, and transfers the
transport and section lifecycle together. The I/O service registers the channel, first processes
already-buffered data/output, and then waits for readiness. An enqueue followed by selector
wakeup handles new work while idle. The original worker exits and releases its executor slot;
the connection stays open until the new owner closes it.

This supports both plaintext and encrypted handoff. An established `SSLSocket` is never converted
or unwrapped: incoming TLS uses the engine from the beginning of its handshake. Legacy server
traffic is verified against the unchanged outgoing TLS client before the shared server switches.

### 5. Architecture connections

`MysterSocket` is the useful existing boundary: it owns the data-stream facade and exposes
endpoints, read timeout, closure, and authenticated peer identity. `ConnectionContext` carries
that facade and the caller CID to file, search, access-list, invitation, and thumbnail handlers.
`ServerStreamHandler` supplies the common acceptance byte. These connections let the transport
change without rewriting the business operations above it.

| New / changed thing | Owned / created by | Called / used by | Connects to (existing) |
|---|---|---|---|
| Channel-backed listener | `Operator`; replaced/closed during facade listener rotation | Blocking accept loop and connection-worker submission | `ServerFacade`, bind address/backlog, existing Socket consumer |
| Server channel socket facade | Per-connection transport; closed by its current owner | Blocking `ConnectionRunnable` and existing section handlers | `MysterSocket`, Myster data streams, throttled streams, `ConnectionContext` |
| TLS engine state and progress | Per-connection transport from STLS until closure | Blocking driver, then selector driver after transfer | Existing identity key manager, certificate policy and peer-key observation |
| Explicit section result and ownership transfer | Section dispatcher, then async service after accepted transfer | Common blocking wrapper and future async section implementations | `ConnectionSection`, `ServerStreamHandler`, operation/section events |
| Shared async stream service/session | One service per `ServerFacade`; sessions retain accepted connections across port changes | Async section callbacks and outbound producers | Channel socket transport, selector, bounded worker dispatch and bandwidth manager |
| Final connection cleanup | One per-connection lifecycle owner, transferred together with transport | Worker failure, peer close, session close, service shutdown | Existing disconnect events and server connection limits |

There is no new wire or disk format. Keep the integer STLS code, plaintext acceptance byte,
TLS handshake, encrypted section integers, and each section's existing response bytes.
In particular, raw file/image bodies do not acquire MessagePak length prefixes. A future chat
decoder receives decrypted bytes and implements its selected four-byte length-prefix framing.

### 6. Key decisions & edge cases

- **Blocking compatibility is a real adapter.** Existing stream calls must retain their
  read/write/flush/EOF/close contracts. Wrapping non-blocking channel I/O with the ordinary
  socket streams after handoff does not provide that adapter; those old streams are retired.
- **TLS state has one owner.** Preserve partial TLS records, decoded bytes read ahead beyond a
  section number, record order, pending output, and peer identity during transfer. Do not redo
  TLS negotiation or open another TCP connection. A transfer requires all blocking I/O and
  delegated tasks to be quiescent; it cannot race a section handler still using the streams.
- **Identity remains connection-derived.** Preserve optional client certificates for ordinary
  server TLS, existing self-signed identity behavior, and `ServerCid` derivation. Missing peer
  certificates retain existing anonymous/private-type behavior. Outgoing expected-key checks
  and refusal without plaintext fallback remain intact.
- **Timeouts keep their existing meaning.** Incoming blocking reads and negotiation retain
  the configured 120-second `SO_TIMEOUT` behavior, including zero disabling the read timeout.
  A raw channel read does not acquire a timeout merely because its Socket view has one.
  Use timeout-capable Socket-view reads while physically blocking; do not introduce whole-call
  watchdogs, write deadlines, or idle-connection expiry. Async liveness belongs to its protocol.
- **Bandwidth sleeps stay on workers.** Reuse blocking stream wrappers for legacy sections.
  Async application-byte accounting runs in bounded per-session worker drains before delivery
  or send eligibility. It shares the existing global manager, preserves order, and never sleeps
  the selector. TLS control traffic is not counted twice as application traffic.
- **TCP bytes are reliable within the connection.** Retain partial writes and enable write
  readiness only when needed. Bound receive/output/callback queues; reject a full send queue
  explicitly, and close a receive-overloaded session rather than silently discarding bytes.
- **Closure follows ownership.** Worker completion after transfer must neither close the channel
  nor report a disconnect. The eventual owner fires section/connection disconnect once, closes
  resources, and releases its admission slot. Failed transfer closes under the original owner.
- **Listener rotation differs from server shutdown.** Changing port replaces acceptors without
  closing accepted blocking or async connections. Application shutdown stops acceptors, aborts
  outstanding connections, wakes the selector and workers, and closes the async service.
- **No async callback on the selector.** Callback delivery is ordered per session on workers;
  a callback must return after submitting application work, not wait for a reply that requires
  another callback. Transport/TLS bytes stay exclusively with the current I/O owner.

### 7. Acceptance criteria

- [ ] Existing unmodified Myster clients connect to the refactored server over STLS/TLS and
  complete public and authorized private listings, search, metadata, access-list retrieval,
  invitation redemption, thumbnails, and queued/multi-block downloads.
- [ ] Identity/CID, anonymous behavior, expected-host verification, encryption refusal, and
  configured blocking read timeouts match the current contracts.
- [ ] Existing section bodies continue using `MysterSocket` streams; no rewrite to readiness
  callbacks and no change to their wire formats is required.
- [ ] A test-only section transfers a live plaintext connection and a live encrypted connection
  to one shared selector without reconnecting or losing buffered input/output.
- [ ] A stalled blocking reader does not prevent a concurrent writer, and a slow async peer,
  callback, TLS task, or bandwidth wait does not stall other async connections.
- [ ] Partial/coalesced transport reads, short/zero writes, TLS control progress, EOF/truncation,
  queue refusal/overload, and cancellation have deterministic outcomes without byte corruption.
- [ ] Successful transfer releases the blocking-worker slot; failed transfer and every terminal
  path close/release exactly once and deliver disconnect events at actual termination.
- [ ] Port changes preserve accepted connections and shutdown leaves no selectors, channels,
  delegated tasks, callback drains, or blocked stream users owned by this service.
- [ ] Before/after representative encrypted-download throughput and small-request latency are
  recorded on the same available host, and unexpected regressions are explained/resolved.
- [ ] The implementation summary distinguishes automated interoperability evidence, manual
  smoke results, unavailable platforms, and remaining chat work.

---
## ✦ IMPLEMENTATION DETAILS (for the implementation agent)
---

### 8. Affected files / classes

Paths below are relative to `src/main/java/` unless stated otherwise. New names are proposed
implementation names; keep the responsibilities and contracts if a smaller layout is clearer.

- `com/myster/net/MysterSocket.java` — document blocking facade/identity/close contracts; keep
  existing consumers and test subclasses source-compatible; no async methods on this base class.
- **New:** `com/myster/net/server/transport/ChannelMysterSocket.java` — incoming server facade,
  channel-backed blocking streams, STLS upgrade, timeout/options and handoff capability.
- **New:** `com/myster/net/server/transport/TlsEngineState.java` — shared engine buffers/progress,
  ordered ciphertext and close handling; no section/application decoding.
- **New:** `com/myster/net/TlsContextUtils.java` — shared context/key/trust construction used by
  the old client TLS and new server engine; preserve existing validation policy.
- `com/myster/net/IdentityKeyManager.java` — extend `X509ExtendedKeyManager` and implement engine
  client/server alias hooks using the same identity/certificate selection as the socket hooks.
- `com/myster/net/TLSSocket.java` — reuse shared TLS configuration; retain outgoing behavior and
  public socket APIs. Remove production server dispatch's reliance on this implementation.
- `com/myster/net/server/Operator.java` — channel-based listener creation/accept/stop/recreation;
  retain `Consumer<Socket>` by passing `acceptedChannel.socket()`.
- `com/myster/net/server/ConnectionRunnable.java` — channel facade, engine-based STLS, generic
  peer-key observation, typed section disposition and ownership-aware finalization.
- `com/myster/net/server/ConnectionSection.java` — return explicit section disposition.
- **New:** `com/myster/net/server/SectionResult.java` — distinguish completed blocking section
  from an async section descriptor; no Boolean hidden in `ConnectionContext.sectionObject`.
- `com/myster/net/stream/server/ServerStreamHandler.java` — return the completed disposition
  after the existing final acceptance/`section()` wrapper; leave `section()` bodies unchanged.
- **New:** `com/myster/net/server/transport/AsyncStreamService.java` — selector, registration,
  bounded admission, task/completion wakeups, scheduling and shutdown.
- **New:** `com/myster/net/server/transport/AsyncStreamSession.java` and `AsyncStreamHandler.java`
  — generic ordered byte submission, callbacks, peer/session metadata and terminal notification.
- `com/myster/net/server/ServerFacade.java` — own one async service across operators/port changes;
  centralize connection runnable creation at initial/main/LAN/replacement operator sites.
- `com/myster/Myster.java` — register full server-networking cleanup at the existing shutdown hook.
- `com/myster/bandwidth/ThrottledInputStream.java`, `ThrottledOutputStream.java` — reuse on the
  blocking facade, inspect close/offset contracts; only change defects required for byte-correct
  transport integration, with focused regression coverage, rather than rewrite the limiter.
- Existing protocol handlers, `ConnectionContext`, `MysterSocketFactory`, download queue and
  client pool — compatibility audit/tests; change only imports/plumbing actually required.

### 9. Step-by-step implementation

1. **Characterize the current boundary before changing it.**
   - Read the source links above, [unknown-code logging behavior](../impl_summary/unknown-protocol-log.md),
     [port-change results](../impl_summary/dynamic-port-change.md), and
     [private-type enforcement results](../impl_summary/private-types-access-lists-milestone5.md).
   - Inventory `ConnectionSection` implementations/callers and every facade `new Operator` /
     `new ConnectionRunnable` site. Currently only `ServerStreamHandler` implements the server
     section interface directly; most handler bodies need no signature change.
   - Add actual loopback section/TLS compatibility fixtures with the existing outgoing
     `TLSSocket` client, local identities and temporary shared files. Capture baseline bytes,
     caller CID, reused sections, queued download behavior and representative throughput.
   - Preserve the first-unknown-code-only log, close after three consecutive unknown codes,
     reset on recognized codes, scan rejection, and ping/disconnect acknowledgments.
   - Existing `TestOperator` mainly checks stop idempotence; `TestServerFacadePortChange`
     simulates parts of port migration. Neither is proof of real socket rotation.

2. **Build and prove the engine-backed blocking facade in isolation.**
   - Extract common SSLContext creation into `TlsContextUtils`; add both engine alias hooks to
     `IdentityKeyManager`, retaining socket hooks and peer-key policy. Keep current TLS client
     construction, key pinning, connect timeout and refusal behavior.
   - Build `TlsEngineState` from a server-mode engine configured with optional client auth,
     existing host identity and existing trust policy. Complete delegated tasks before resuming
     engine progress. Preserve all returned consumed/produced bytes and ordered TLS output.
   - Handle `NEED_WRAP`, `NEED_UNWRAP`, `NEED_UNWRAP_AGAIN` where returned, `NEED_TASK`, handshake
     completion, buffer underflow/overflow, TLS alerts and `close_notify`. Size TLS buffers from
     session requirements, retain partial records, and bound growth rather than reallocating
     from untrusted application length prefixes.
   - Separate short engine-state synchronization from direction-specific network I/O. Never
     hold the engine-state lock while reading/writing the network, sleeping for bandwidth,
     running delegated tasks, or waiting for the other direction. Preserve ciphertext order
     across handshake and application producers; no nested read/write I/O lock cycle.
   - The blocking driver uses the channel's Socket-view raw streams while the channel is
     blocking, so existing read timeouts work. It wraps/unwraps through the shared engine
     state, supports simultaneous reader/writer progress and abort by channel closure.
   - Expose plaintext through existing Myster data streams and throttled wrappers. Keep the
     same peer identity observable after negotiation and use it to populate caller CID.
   - **Gate:** real `SSLSocket` client ↔ engine server interoperability, anonymous and mutual
     identity, timeout, full-duplex read/write, close-unblocks-read, and large binary transfer
     must pass before redirecting production server TLS.

3. **Convert all incoming listeners and blocking dispatch.**
   - Create/bind a `ServerSocketChannel` with existing bind address/backlog and keep accept
     blocking. Pass each channel's Socket view to the existing consumer and configure the
     read timeout before dispatch. Close the channel if consumer submission fails.
   - Preserve `flagToEnd()` and timer/listener recreation behavior; stopping an operator closes
     its acceptor, not its accepted connections. Cover stopping before startup and rebinding.
   - Build `ChannelMysterSocket` from `socket.getChannel()` in `ConnectionRunnable`; fail an
     unsupported non-channel construction explicitly rather than silently choosing old TLS.
   - Replace the STLS case's `TLSSocket.upgradeServerSocket` with the new facade's engine
     upgrade. Send plaintext acceptance before TLS starts; do not write plaintext rejection
     bytes after an accepted upgrade/failed TLS handshake. Close that failed transport.
   - Populate `ConnectionContext.callerCid` from `getAuthenticatedPeerKey()`; only missing peer
     authentication yields empty identity. Preserve unexpected programming failures and the
     cause/type of checked I/O failures instead of reducing every error to anonymous.
   - Route initial, LAN and changed-port workers through one facade factory to avoid an
     operator variant retaining the old path. Run existing-section compatibility fixtures.

4. **Make ownership transfer explicit in section dispatch.**
   - Change `ConnectionSection.doSection` to return `SectionResult`, with a completed blocking
     result and an async descriptor carrying an `AsyncStreamHandler`. Update the common
     `ServerStreamHandler.doSection` to preserve its existing byte `1`/flush, invoke the
     unchanged `section(ConnectionContext)`, and return the completed result.
   - An async section descriptor does not write its own acceptance byte. The dispatcher
     reserves async admission first, sends/flushed byte `1`, then transfers. Rejected admission
     sends byte `0` and closes; no public async section is installed by this project.
   - Give the per-connection transport one lifecycle state: blocking, transferring, async,
     closed. Refuse transfer with active blocking I/O; retired stream reads/writes fail with
     `IOException` rather than reaching a non-blocking channel or consuming another owner's bytes.
   - Refactor try-with-resources/finally in `ConnectionRunnable.run()` and section-finalization
     so transfer moves cleanup responsibility with the connection. The old worker neither
     closes the connection nor fires section/operation disconnect when it returns. Transfer
     failure leaves closure under the worker; final async termination fires the existing
     section and operation disconnect events exactly once using captured section metadata.
   - Keep the same channel, engine, ciphertext/plaintext buffers and pending TLS output.
     A TLS record may already contain the async section number and the first application
     frame: do not discard the bytes beyond the integer read or wait for another network edge.

5. **Implement the selector service and generic session API.**
   - The I/O service has one selector thread. Queue transfer/close/task-completion work before
     `selector.wakeup()`; drain queued work before sleeping. Register and mutate interest ops
     on that owner, switch transferred channels to non-blocking, and process retained buffers
     immediately. No socket stream reads/writes occur after transfer.
   - Keep partial ciphertext writes at the queue head. Enable `OP_WRITE` only while bytes need
     sending, including TLS control output; when a write returns zero, wait for readiness.
     Cap work per connection per pass so one download-like stream cannot monopolize the loop.
   - Run TLS delegated tasks off-thread with at most one outstanding batch per connection;
     resume engine state on the selector through a queued completion. A late result for a
     closed connection cannot restart I/O. No application callbacks under transport locks.
   - Proposed API: `AsyncStreamSession.trySend(ByteBuffer)` returns `ACCEPTED`, `FULL` or
     `CLOSED`, atomically reserves bounded capacity, and copies the remaining bytes on
     acceptance without changing the caller's position. Accepted order is queue-admission
     order; the caller may reuse its buffer after return. Acceptance is not remote delivery.
   - `AsyncStreamHandler` receives `onOpen`, ordered owned/read-only decrypted byte chunks,
     writable-capacity notification when useful, and one terminal notification with the
     original I/O failure where applicable. The service starts at most one callback drain
     per session; callbacks may enqueue sends but cannot block the I/O thread.
   - Internal starting bounds: 120 async sessions, 1 MiB accepted outbound bytes per session,
     256 KiB received-but-undelivered plaintext, 64 KiB callback/send chunks, and a 64 KiB
     network-byte work budget per connection per pass. Bound callback bookkeeping as well
     as bytes. These are implementation defaults to verify/tune, not chat frame limits.
   - Return `FULL` without taking ownership or dropping earlier data. If receive/callback
     backlog exceeds its bound, fail/close that connection explicitly. Never drop reliable
     TCP bytes and continue parsing a corrupted stream.

6. **Integrate existing bandwidth policy without blocking the selector.**
   - Blocking sockets keep existing throttled stream wrappers above plaintext decoding. TLS
     handshakes/records are not passed through those application-byte wrappers a second time.
   - Async receive delivery and send eligibility use one ordered worker drain per direction
     and session. These call `BandwidthManager.requestBytesIncoming/Outgoing` off the I/O
     thread. Reserve/count all waiting bytes before scheduling; do not allocate one waiting
     task per send. Retain blocked/partially eligible output in original order.
   - Keep the selector free to progress TLS controls and other connections during a bandwidth
     wait. Closure interrupts/cancels drains, and late grants cannot submit after closure.
     Use the existing disabled/enabled preferences and shared accounting without a second
     independent rate limiter. Test offset/length correctness in reused stream wrappers.

7. **Wire lifetime, admission, port rotation and shutdown.**
   - Create one lazily started `AsyncStreamService` in `ServerFacade`; inject it into all
     connection runners. Existing `BoundedExecutor(120, ...)` continues to limit blocking
     workers. Async admission is reserved before acceptance and released on final close.
   - Add an idempotent server-networking shutdown method: stop operators, close owned accepted
     blocking/async connections (including queued-but-not-started workers), wake/unblock users,
     stop owned task drains, and close the selector/executors. Do not close a globally shared
     executor. Track accepted transports until final close so shutdown can find both modes.
   - Register that method in the existing `MysterGlobals.addShutdownListener` cleanup alongside
     mDNS. `shutdownMdns()` stays scoped to mDNS because port rotation also calls it.
   - `ServerFacade.changePort(oldPort, newPort)` retains the same async service and existing
     accepted transports. Preserve main/LAN operator selection and UDP migration behavior.
   - A failed handoff releases its reserved slot and closes under its original owner. Async
     close aborts pending submissions, attempts TLS closure without waiting indefinitely for
     peer cooperation, and reports undelivered queued work as failed rather than delivered.

8. **Verify the shared encrypted server before calling the refactor complete.**
   - Run focused tests from §10 first, then one complete Maven test/build pass because the
     common incoming transport changed. Keep Maven and IntelliJ builds sequential.
   - Run loopback integration with the unchanged TLS client and actual connection dispatcher,
     not only mocked streams or isolated engine pairs. Confirm repeated sections, large
     download blocks, queued transfers, optional client authentication and private access.
   - Compare same-host baseline throughput/small-request latency under concurrent encrypted
     transfer and throttling. Report actual results, not invented scalability guarantees.
   - Complete manual real-peer smoke where peers/platforms are available. Record limitations;
     do not claim Java 26 loopback tests establish all-platform/real-network behavior.

9. **Update contracts and handoff documentation.**
   - Complete §11 and create `docs/impl_summary/server-channel-transport.md` only during actual
     implementation, with commands, results, API signatures, defaults and deviations.
   - Update CHAT-00 delivery status and CHAT-01 inherited transport contracts. Stop after
     the transport refactor; chat's protocol plan remains a separate requested project.

### 10. Tests to write

- Extend `src/test/java/com/myster/net/server/TestOperator.java`: actual channel-backed accept,
  Socket-view blocking reads, stop-before-start/while-accepting, explicit bind address, listener
  recreation, and accepted sockets surviving listener closure.
- **New:** `src/test/java/com/myster/net/server/transport/TestChannelMysterSocket.java`: plaintext
  and TLS blocking stream contracts, partial input, unsigned binary payloads, nonzero offsets,
  flush, EOF, read timeout/zero timeout, metadata, concurrent reader/writer and close wakeup.
- **New:** `.../transport/TestTlsEngineState.java`: fragmented/coalesced TLS records, short/zero
  writes, task completion, engine statuses, buffer growth bounds, ordered control/application
  output, close alerts and truncation. Use real engine pairs plus a narrow deterministic
  production I/O/progress seam where actual short writes cannot be forced reliably.
- **New:** `src/test/java/com/myster/net/TestIdentityKeyManager.java`: socket and engine alias
  selection choose the same existing certificate/key; authenticated loopback proves possession.
  Keep `TestTLSSocketTimeouts` passing for the unchanged outgoing transport and shared context.
- **New:** `src/test/java/com/myster/net/server/TestConnectionRunnable.java`: real dispatch,
  STLS success/failure, peer CID/missing identity, sequential legacy sections, rejection bytes,
  unknown/scanner behavior, and failures preserving cleanup. Use a test-only async section to
  verify acceptance/admission, no subsequent integer reads, live connection after worker return,
  exactly-once lifecycle events, and retired-stream failure.
- **New:** `.../transport/TestAsyncStreamService.java`: same-channel plaintext/TLS handoff with
  unread decrypted data, partial encrypted input and pending output; idle wakeup; independent
  peers; stream-order callbacks and outbound bytes; slow consumer/backpressure; bounded queues,
  zero-write readiness, callback/task/bandwidth isolation, close races and shutdown.
- Add a framing consumer only to integration fixtures: split a four-byte length across reads,
  coalesce several payloads, pipeline a frame with the section number, and send data before
  handoff registration. Assert exact reconstructed bytes without adding production chat code.
- Extend actual `TestServerFacadePortChange` coverage with the production facade/listener
  wiring, not a copied simulation of its method. Preserve connections over rotation in both
  modes, exercise main/LAN creation paths and final server shutdown/admission release.
- Reuse/extend `TestThumbnailStreamProtocol`, `TestThumbnailStreamServer`,
  `TestTypeJoinProtocol`, and `TestAccessEnforcementUtils`; additionally use real TLS/dispatcher
  integration for representative file listing/stats/search/access-list and allowed/denied
  private download operations. Memory-only MysterSocket test doubles alone are insufficient.
- For reused throttled wrappers, add focused offset/length and interrupted-wait tests where
  changes are necessary; document pre-existing faults separately from transport regressions.

Use JUnit 5 and existing Mockito conventions, temporary files/identities and loopback ephemeral
ports. Prefer barriers/latches and explicit test timeouts to sleeps. Do not widen APIs or add
test-only constructors solely for fixtures. Expose only a seam needed by the actual two-driver
design. Run the targeted tests in small groups, followed by `mvn test` and the repository's
normal build/check commands once the integrated change passes. No broad tests are run to write
this plan.

Manual smoke: connect an existing peer, browse public/private types with authorized and
unauthorized identities, retrieve a thumbnail, retrieve access metadata/redeem an invitation,
download several blocks including a queued transfer, toggle bandwidth limits, rotate the server
port during transfers, reconnect on the new port, and shut down with active/idle sessions.

### 11. Docs / Javadoc to update

- `MysterSocket`: blocking stream and identity contracts; transport-owned timeout and closure.
- `ChannelMysterSocket` / `TlsEngineState`: buffer ownership, progress/locking rules, engine
  configuration, `SO_TIMEOUT`, TLS closure, EOF and handoff invariants.
- `ConnectionSection`, `SectionResult`, `ServerStreamHandler`, `ConnectionRunnable`: acceptance
  responsibility, completed versus transferred lifetime, and final event/cleanup ownership.
- Async service/session/handler: callback thread/order/lifetime, byte ownership, admission
  results, queue defaults, bandwidth waits, partial output, close and shutdown guarantees.
- `Operator`, `ServerFacade`: channel-backed acceptance, all listener creation sites, accepted
  connection tracking, port rotation versus final shutdown, executor ownership.
- `IdentityKeyManager` and shared TLS configuration: socket/engine identity consistency and
  unchanged trust/client-auth policy.
- `docs/codebase-structure.md`, `docs/conventions/myster-important-patterns.md`, and the parent
  chat design/decision log: update to verified implemented behavior only after implementation.
- Write the matching implementation summary; retain limitations and downstream chat gaps.

Technical references: Java 26's [SocketChannel](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/nio/channels/SocketChannel.html),
[Socket streams and timeout](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/net/Socket.html),
[SSLEngine API](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/javax/net/ssl/SSLEngine.html),
[JSSE engine guidance](https://docs.oracle.com/en/java/javase/26/security/java-secure-socket-extension-jsse-reference-guide.html),
and [engine identity alias hooks](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/javax/net/ssl/X509ExtendedKeyManager.html).
