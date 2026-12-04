# Channel-based server transport and TLS mode switch

CHAT-00 now contains the incoming channel-backed blocking socket and engine-based TLS,
plus a small internal mode-switch seam. It has no AsyncStream service/session/handler,
application send queue or dispatcher handoff machinery. The maintainer explicitly narrowed
this changeset on 30 November 2026; the future actor and higher-level APIs require another
design cycle and a real consumer.

See the [revised implementation plan](../plans/server-channel-transport.md),
[chat design §4.8](../design/chat.md#48-shared-tcp-io-actor-and-layered-stream-api) and
[decisions D-009–012](../design/chat-decisions.md#d-009--shared-server-io-loop).
This summary describes the final narrowed code; earlier service test counts are not retained
as evidence for it.

## Implementation and decisions

- Operator accepts physically blocking SocketChannels for main, LAN and replacement listeners.
  ConnectionRunnable wraps them with ChannelMysterSocket and negotiates STLS with SSLEngine.
  Existing section bodies still use MysterSocket streams and unchanged wire formats.
- TlsContextUtils and IdentityKeyManager share certificate/key/trust configuration with the
  existing outgoing TLSSocket, including expected-host verification. Caller CID remains derived
  from the authenticated connection; anonymous and plaintext private access remain denied.
- The blocking driver uses Socket-view reads for SO_TIMEOUT. Network waits, bandwidth sleeps
  and delegated work run outside the TLS engine monitor, allowing concurrent read/write.
- Transport.switchToNonBlocking() is package-private. It requires an idle, open BLOCKING
  connection; physical channel configuration succeeds before its state changes. The channel,
  engine, identity, unread plaintext/ciphertext and pending ciphertext stay with the transport.
  No selector, executor or callback service is installed. Retired stream I/O fails explicitly.
- Socket/stream closure releases the channel in either mode. An idle blocking close attempts
  a bounded TLS close alert. Nonblocking close only aborts the channel, avoiding races with
  a sole driver's TLS buffers. Future orderly nonblocking TLS close belongs to that driver.
- Removed AsyncStreamService, AsyncStreamSession, AsyncStreamHandler and SectionResult, their
  dispatcher/facade admission and lifetime wiring, and service-only tests. Restored void
  ConnectionSection.doSection and ServerStreamHandler.doSection; section events balance at
  blocking section completion. No public section 6000 or async dispatcher path is installed.
- Kept accepted-socket tracking, the shutdown-capable virtual-thread pool with 120 running
  blocking workers, the application shutdown hook and queued-upload interruption. These
  serve existing blocking operations independently of the removed service. Port replacement
  leaves accepted connections open; shutdown closes queued/running accepted sockets.
- Incoming TLS retains TCP_NODELAY after negotiation. The earlier comparison exposed small
  TLS-write latency stalls; no Nagle-toggle flush or global BufferedOutputStream was added.
- Kept the throttled output offset/length fix and interrupted bandwidth-accounting cleanup.
  Removed the obsolete production TCPSocket; fixtures use channel/plain socket streams.

## Files and documentation

- New production files: TlsContextUtils, ChannelMysterSocket and TlsEngineState.
- Updated production integration: Myster, MysterSocket, TLSSocket, IdentityKeyManager,
  ConnectionRunnable, ConnectionSection, Operator, ServerFacade, ServerStreamHandler,
  ServerQueue, BandwidthManager and ThrottledOutputStream. Deleted TCPSocket.
- Retained/new tests: TestChannelMysterSocket, TestTlsEngineState, TestConnectionRunnable,
  TestIdentityKeyManager and TestThrottledStreams; updated TestOperator,
  TestServerFacadePortChange and TestLanServerStats. Removed service-only fixtures.
- Updated chat design/decision log, transport plan/index, codebase structure and important
  patterns. The private-type specification describes generic authenticated peer-key lookup.
  Javadoc now states the blocking section, internal mode-switch and cross-mode close contracts.

## Verification

Validation on 30 November 2026, Linux x86-64, JDK 26.0.2.1, Maven 3.9.11, with isolated
java.util.prefs.userRoot directories so local bandwidth preferences cannot change fixtures:

- Clean focused run: 69 tests, zero failures/errors/skips. Command:
  `mvn -B clean -Djava.util.prefs.userRoot=<temporary-directory> -Dtest=TestChannelMysterSocket,TestTlsEngineState,TestConnectionRunnable,TestOperator,TestServerFacadePortChange,TestLanServerStats,TestTLSSocketTimeouts,TestIdentityKeyManager,TestThrottledStreams,TestThumbnailStreamProtocol,TestThumbnailStreamServer,TestTypeJoinProtocol,TestAccessEnforcementUtils test`.
- Full `mvn -B -Djava.util.prefs.userRoot=<temporary-directory> package`: test phase passed
  1,048 tests, zero failures/errors and one skipped desktop thumbnail GUI test. Build and
  Linux packaging succeeded, producing target/jpackage/myster_10.0.0_amd64.deb.
- After review corrected pending-ciphertext handling in the direct selector fixture,
  `mvn -B -Djava.util.prefs.userRoot=<temporary-directory> -Dtest=TestChannelMysterSocket,TestTlsEngineState test`
  passed all 15 low-level tests. Production code was unchanged by that test-only correction.
- Independent implementation review completed with the fixture correction verified and no
  outstanding actionable findings.
- Inspected bin/MysterBuild.jar: it contains the socket/TLS transport classes and no
  AsyncStream classes, SectionResult or obsolete TCPSocket.
- `git diff --check` passed.

Real loopback tests cover the outgoing SSLSocket client against the engine server, identity/key
pinning, anonymous/plaintext access, reused legacy sections, private listing/search, queued and
multi-block public downloads, blocking timeout recovery and concurrent read/write. Listener tests
exercise main/LAN dispatch, actual channel acceptance, rotation and shutdown. Existing thumbnail,
invitation and access-policy tests pass in the compatibility run.

The mode-switch fixtures use no async service: they switch plaintext/TLS connections directly,
retain pipelined decrypted bytes after a blocking section integer, exchange bytes through a
small same-package selector fixture, preserve the channel/engine/peer key, reject retired stream
I/O and duplicate switches, reject switching during a latched active read without breaking that
read, and verify physical closure after switching. Engine tests cover fragmented/coalesced
records, tasks, short/zero writes, buffer bounds, close alerts and truncation. Bandwidth tests
cover nonzero offset/length and interrupted accounting cleanup.

The 256 KiB focused loopback exchange measured 3.36 ms with the old socket driver and 2.67 ms
with the engine. These are individual exchanges, not a sustained throughput or concurrent
latency benchmark. Async service/callback/admission and terminating-section integration are
not part of this implementation or its acceptance evidence.

## Remaining acceptance and follow-up

- Real-peer and Windows/macOS smoke, complete protocol interoperability over real TLS dispatch,
  and sustained throttled throughput/concurrent request latency remain unverified. Additional
  real-dispatch coverage should include access-list retrieval, invitation redemption, thumbnails,
  file metadata and allowed/denied private downloads.
- The earlier full verify run found 14 pre-existing Javadoc errors in seven unchanged classes:
  TrackerThreeDnsPanel, MultiSourceDownload, CachingFileMetadataExtractor, MysterPreferences,
  DatagramProtocolManager, MCListTableModel and MML. The current normal package build does not
  execute that verify-phase Javadoc goal. No claim of a passing full verify is made here.
- D-010/011 defer the I/O actor, bounded command mailbox, direct partial-write API, source-buffer
  borrowing/lifetime, callback ordering and terminating section handoff to another design cycle.
  Higher layers will own framing, pending RPCs, routing, subscriptions and application buffering.
- D-012 records BufferedOutputStream above TLS with TCP_NODELAY as a separate next investigation.
  Audit flush boundaries before introducing it globally; the Linux Nagle-toggle trick is not a
  verified portable substitute. No code for that follow-up is included.
