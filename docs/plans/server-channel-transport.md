# Channel-based server transport and TLS mode switch

> **Related plan:** [P3 · IPv6 transports](./ipv6-transports.md) — required by: P3 preserves accepted TLS sessions across listener replacement.

**Status:** Transport-only implementation; revised at the maintainer's request on 30 November 2026. Focused/full tests pass; manual and sustained-performance gaps remain in the summary.

**Scope:** CHAT-00 in the [chat design](../design/chat.md#8-candidate-delivery-areas).

**Sources:** [Chat decisions D-009–012](../design/chat-decisions.md#d-009--shared-server-io-loop),
[text-chat requirements revision 0.10](../requirements/chat.md), and the maintainer's explicit
request to remove unused async service scaffolding while retaining the encrypted channel socket.
The chat epic remains Exploring. See the [implementation summary](../impl_summary/server-channel-transport.md).

> **Related plan:** [Dynamic port change support](./dynamic-port-change.md) — predecessor: defines operator replacement while accepted connections continue on the old port.

> **Related plan:** [Private types access enforcement](./private-types-access-lists-milestone5.md) — predecessor: derives caller identity at TLS negotiation and preserves private-file enforcement.

> **Related plan:** [Private type join links](./private-type-join-links.md) — predecessor: invitation redemption requires the authenticated connecting identity over the existing TLS stream.

> **Related plan:** [Thumbnail transfer protocol](./os-thumbnails-part-2.md) — predecessor: section 79 mixes MessagePak headers with raw image bytes and supports subsequent sections.

> **Related plan:** [Search-result thumbnails and hover previews](./os-thumbnails-part-5.md) — predecessor: retains expected-host verification, same-socket identity discovery, and transport-owned read timeouts.

> **Related plan:** [Private type metadata resolution](./private-types-access-lists-milestone3.md) — predecessor: access-list distribution remains a blocking operation on a reusable MysterSocket.

## Design Section

### 1. Summary

Keep the incoming server's channel-backed blocking socket and engine-based TLS, including a
small internal seam that retires blocking streams and switches the same connection to
nonblocking mode without discarding TLS state. Remove the unused async service, session and
handler APIs and section/facade wiring. Record the future actor and higher-level chat design
in the epic design rather than implementing it before it has a production consumer.

### 2. Non-goals

- An actor mailbox, shared selector service, async session/callback API or application send queue.
- Chat section 6000, chat framing, RPC correlation, subscriptions, storage or UI.
- Dispatcher ownership transfer, async admission or terminating-section APIs in this changeset.
- Migrating outgoing clients from their existing TLSSocket path.
- Adding BufferedOutputStream globally or changing flush behavior. Buffered output with
  TCP_NODELAY is a separate design and implementation follow-up.
- Changing TCP/TLS wire formats, identity policy, private-type enforcement or UDP networking.

### 3. Assumptions & open questions

No production section currently consumes the async service. The blocking transport and TLS
record machinery do not depend on that service, so the unused API can be removed without
rewriting legacy section bodies. The mode-switch seam remains package-private until a real
nonblocking consumer determines the public API. There is no requirement to design the actor
service in this project. Its interruption, shutdown, bounded admission and session contracts
belong to a separate design cycle before chat implementation.

### 4. Proposed design

Operator accepts blocking SocketChannels. ConnectionRunnable exposes ChannelMysterSocket to
existing sections, acknowledges STLS and negotiates TLS with SSLEngine. The channel's Socket
streams preserve blocking read timeouts; the TLS engine and bounded record buffers belong to
one transport. Existing handlers keep their blocking streams and void section contract.

A same-package transport driver can switch a quiescent transport to nonblocking mode. The
channel, engine, peer identity and unread plaintext/ciphertext remain intact. Stream I/O then
fails explicitly. No selector or worker starts as a result of the switch. Closure remains
effective in either mode; nonblocking close aborts the channel without racing the sole driver's
TLS buffers. Future orderly TLS close is the responsibility of that driver.

ServerFacade continues tracking accepted sockets and shutting down its own blocking workers.
Listener replacement leaves accepted connections open. The facade owns no async service.

### 5. Architecture connections

| New / changed thing | Owned / created by | Called / used by | Connects to (existing) |
|---|---|---|---|
| Channel-backed listener | Operator, managed by ServerFacade | Accept loop and blocking workers | Existing bind/backlog, main/LAN listeners and port rotation |
| Blocking channel/TLS facade | ConnectionRunnable and current transport owner | Existing section bodies | MysterSocket, ConnectionContext, throttled streams and read timeouts |
| TLS identity and record state | Per-connection transport | Blocking driver; direct low-level nonblocking fixture | Shared TLS context, IdentityKeyManager, outgoing TLSSocket interoperability |
| Internal mode-switch seam | Current transport owner | Same-package driver after all blocking I/O finishes | Existing channel and retained TLS buffers; no application callback/service API |
| Accepted-connection cleanup | ServerFacade and ConnectionRunnable | Shutdown and worker completion | Blocking executor, connection events and queued file uploads |

There is no new wire or disk format. STLS acceptance precedes the TLS handshake, and the
existing section acknowledgements, MessagePak framing and raw image/file bodies are preserved.
The future actor, partial-write API, terminating chat section and object-stream layer are
specified as deferred design in chat.md §4.8 and decisions D-010–012.

### 6. Key decisions & edge cases

- Keep actual channel I/O blocking until the explicit internal mode switch; do not emulate
  blocking TCP by polling a nonblocking channel.
- A stalled blocking reader must not hold a lock that prevents a concurrent writer. Network
  waits, delegated tasks and bandwidth sleeps stay outside the TLS engine monitor.
- Reject a mode switch with active I/O, TLS negotiation or a closed channel. Change mode state
  only after configureBlocking(false) succeeds. No new TLS handshake occurs after switching.
- Retire stream reads/writes after switching. Closing the socket or either stream still closes
  the connection. Only a quiescent blocking close attempts a best-effort TLS close alert;
  nonblocking close performs a safe channel abort.
- Preserve optional client authentication, CID derivation, expected-host verification, TLS
  refusal without plaintext fallback, SO_TIMEOUT semantics and unknown/scanner handling.
- Keep TCP_NODELAY enabled after incoming TLS negotiation. Do not add a platform-dependent
  Nagle-toggle flush. Explicit application buffering requires a later flush-boundary audit.
- Keep blocking shutdown, bandwidth slice/accounting fixes and queued-upload interruption;
  these have current consumers independent of the removed service.

### 7. Acceptance criteria

- [x] Existing TLS clients and blocking section bodies retain their wire/identity/timeout behavior.
- [x] Real loopback tests cover mutual/anonymous identity, private listing/search and queued,
  multi-block public downloads, with existing thumbnail/invitation/access policy compatibility.
- [x] A low-level fixture switches the same plaintext/TLS channel to nonblocking mode and
  exchanges pipelined bytes without reconnecting, losing retained plaintext or changing identity.
- [x] Active blocking I/O refuses switching and remains usable; retired streams reject I/O;
  close releases the physical channel in either mode.
- [x] No AsyncStream service/session/handler or section-result admission/transfer wiring remains.
- [x] Port rotation preserves accepted blocking connections; server shutdown closes them.
- [x] Focused and full test results, build limitations and remaining manual/performance gaps are
  recorded for the final transport-only code, independently of earlier removed service tests.
- [x] Actor, partial-write, framing and buffered-output follow-ups are documented as deferred.

---
## ✦ IMPLEMENTATION DETAILS (for the implementation agent)
---

### 8. Affected files / classes

- Keep ChannelMysterSocket, TlsEngineState, TlsContextUtils, IdentityKeyManager and TLSSocket.
- Keep Operator, blocking ConnectionRunnable dispatch, ServerFacade tracking and shutdown hook.
- Remove AsyncStreamService, AsyncStreamSession, AsyncStreamHandler and SectionResult.
- Restore void ConnectionSection.doSection and ServerStreamHandler.doSection.
- Keep bandwidth slice/cancellation fixes, queued-upload interruption and obsolete TCPSocket removal.
- Update transport/dispatcher/listener tests; remove service-only fixtures.
- Reconcile chat design/log, structure/conventions, plan index and matching implementation summary.

### 9. Step-by-step implementation

1. Update chat.md and chat-decisions.md with the maintainer's selected actor ownership,
   synchronous direct partial-write direction and higher-level buffering boundary. Keep that
   work deferred, and record BufferedOutputStream/TCP_NODELAY as a separate follow-up.
2. Remove AsyncStream* and SectionResult. Remove async service ownership/admission from
   ServerFacade and async section branches/constructor arguments from ConnectionRunnable.
3. Restore the existing void section contracts and ordinary section lifecycle finalization.
   Keep accepted socket tracking, bounded blocking-worker concurrency and shutdown cleanup.
4. Replace Transport.detach/attach with synchronized switchToNonBlocking(). Require BLOCKING,
   zero active operations and an open channel; configure first, then change mode state.
5. Unify transport closure across modes. Only idle blocking closure drives close alerts;
   nonblocking closure closes the channel without mutating TLS state from another thread.
6. Replace async-service fixtures with direct same-package channel/TLS progress fixtures.
   Keep legacy interoperability, identity, timeout, concurrent I/O and dispatcher coverage.
7. Run focused tests with isolated preferences, then a full Maven test pass. Use a clean build
   to remove stale classes from the removed service before evaluating the result.
8. Update the summary and parent project entry to the final verification results. Do not
   transfer historic service-test counts into claims about the narrowed implementation.

### 10. Tests to write

- TestChannelMysterSocket: plaintext/TLS same-channel switch, retained pipelined plaintext,
  unchanged identity, retired streams, duplicate switch refusal, active read refusal and
  physical close after switch. Drive low-level nonblocking progress directly in the fixture.
- Keep TestTlsEngineState fragmentation, short/zero writes, tasks, bounds, EOF and close tests.
- Keep TestConnectionRunnable private listing/search, anonymous/plaintext access, queued and
  multi-block downloads, unknown-code behavior, bad STLS and expected-key rejection.
- Adapt TestServerFacadePortChange to production blocking listeners without a test async section.
- Remove TestAsyncStreamService and the async bandwidth worker fixture. Keep real bandwidth
  slice and interrupted-accounting regressions.
- Run existing thumbnail, join, access-policy, LAN listener and outgoing TLS timeout tests.

Manual real-peer and Windows/macOS smoke and sustained throughput/concurrent latency comparisons
remain acceptance gaps unless actually performed. The internal selector fixture establishes
transport capability, not a production actor or chat service.

### 11. Docs / Javadoc to update

- ChannelMysterSocket/Transport: quiescent one-way mode switch, sole nonblocking driver,
  retired stream I/O, state retention and closure in either mode.
- ConnectionSection, ServerStreamHandler, ConnectionRunnable and ServerFacade: current blocking
  contracts and cleanup, with no unused async lifetime/admission machinery.
- chat.md/chat-decisions.md: current foundation versus deferred target architecture and next cycle.
- codebase-structure.md and myster-important-patterns.md: only implemented transport behavior.
- Matching implementation summary and plan index: final scope, verification and remaining gaps.
