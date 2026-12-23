# P3 · IPv6 transports

> **Related plan:** [IPv6 address parsing and formatting](./ipv6-endpoints.md) — depends on: P3 passes typed addresses to local connections.

> **Related plan:** [P2 · IPv6 peer exchange](./ipv6-peer-exchange.md) — depends on: P3 exercises shared stats cards and public observations over real sockets.

> **Related plan:** [Dynamic Port Change Support](./dynamic-port-change.md) — extends: P3 keeps the working port until both replacement transports are ready.

> **Related plan:** [Channel-based server transport and TLS mode switch](./server-channel-transport.md) — depends on: P3 preserves accepted TLS sessions across listener replacement.

> **Related plan:** [Bidirectional Server Stats Exchange](./bidirectional-server-stats.md) — verifies: P3 checks mutual exchange on the main and discovery ports.

> **Related plan:** [Myster 3DNS - Part 2a: FIND_CLOSEST Protocol and Expected-Key Hook](./myster-3dns-part-2a.md) — depends on: P3 exercises expected-key UDP dispatch after a port change.

> **Related plan:** [Peer-to-Peer Connection Server Picker](./peer-to-peer-server-picker.md) — depends on: typed loopback addresses use direct resolution without tracker admission.

> **Related plan:** [Myster resource links](./myster-resource-links.md) — extends: P3 selects a reachable loopback for own-server navigation.

> **Related plan:** [Private Type Join Links and Invitation Redemption](./private-type-join-links.md) — shares startup with: Relaunch must still forward invitations to the existing instance.

> **Related plan:** [Private Types Access Lists — Milestone 5: Access Enforcement (TCP & UDP)](./private-types-access-lists-milestone5.md) — depends on: P3 checks that transport changes preserve authenticated access controls.

> **Related plan:** [Standard background task submission](./promise-execute-conventions.md) — follows: Port requests run off the EDT and report completion on it.

P3 of [IPv6 compatibility](../design/ipv6.md#delivery-order-and-release-checks) ·
[MoSCoW scope and scenarios](../design/ipv6.md#what-success-looks-like) ·
[Connections](../design/ipv6.md#connections) · [Decision log](../design/ipv6-decisions.md) ·
[Convergence review](../design/ipv6.md#convergence-review) ·
[P1 results](../impl_summary/ipv6-endpoints.md) · [P2 results](../impl_summary/ipv6-peer-exchange.md)

## Design section

### 1. Summary

Keep Myster reachable over IPv4, IPv6 or both from startup through a live port change and restart. Confirm TCP and UDP can actually serve the requested port before saving or announcing it. Make local launches and own-server links work without IPv4 or hostname resolution. Prove the result with authenticated browsing and a direct file transfer.

### 2. Non-goals

- No separate listeners per family, new wire formats, legacy protocol support, relay, host firewall changes or external port translation.
- [P7](../design/ipv6.md#gateway-control) owns library selection, dual-stack gateway automation, rule lifetimes and external router validation. P3 keeps the existing IPv4 UPnP integration.
- P4 owns DNS alternatives, public bootstrap, search and fallback. P5 owns LAN discovery interface selection, scoped routes, mDNS discovery and Wi-Fi fallback. P6 owns multi-source recovery and release qualification.
- Keep existing TLS, access controls, transaction reply matching, worker pool and queue policy. No changes to LAN classification or subnet scanning.

### 3. Assumptions & open questions

The epic contains the requirements baseline. All requirements are Must Haves. P1 and P2 are implemented. Their live network checks remain open. [Linux results](../design/ipv6.md#d-005-integration-results) establish shared loopback bindings and concurrent TCP rotation only. No design question blocks P3.

Two proposed failure rules need owner visibility. On cold start, keep any working transport available, report partial service and retry the failed binding without changing the saved port. During a change, require both main transports. Failure of optional LAN discovery alone warrants a warning and retry while the main service continues.

### 4. Proposed design

Separate choosing a port from committing it. Hold the actual replacement sockets while the old service continues. If either main bind fails, release only the resources acquired for this attempt. Show the protocol, port and reason, restore the displayed value and let the user retry. Keep unrelated preference edits.

On success, route new work to the new port and update the saved setting, stats, self links and announcements together. Existing TCP sessions keep their original permissions and finish normally. Remove the old UDP server handlers while outstanding client requests finish. Shutdown closes listeners and accepted sessions and prevents retries from reopening sockets.

Use numeric loopback for both local workflows. The launcher and the running instance must agree on one local endpoint. An own-server link uses the current service port and local key after confirmation. Neither operation requires a tracker entry, public seed or connected LAN.

The existing IPv4 UPnP integration runs after both main listeners are ready. A failed port change leaves current mappings intact. P7 will use the same readiness, port commit and shutdown events.

### 5. Architecture connections

The preferences panel submits a request to the server. The server owns the transition because only it can confirm that both listeners are ready. The application updates existing IPv4 mappings after success. A client asking for stats on an existing session or the discovery port learns the committed service port for its next connection.

| New / changed thing | Owned / created by | Called / used by | Connects to (existing) |
|---|---|---|---|
| Main listener lifecycle | ServerFacade owns TCP operators and UDP server registrations | Startup, preferences and shutdown | Channel-backed workers, shared datagram manager and transaction dispatcher |
| Shared UDP port | DatagramProtocolManager owns one socket per local port | Ping, stats, encrypted requests and client replies | TransactionManager and the existing client timers |
| Committed service port | ServerFacade coordinates the change with ServerPreferences | Stats in both directions, self links, mDNS and IPv4 UPnP | Local stats supplier and PublicAddressObservations |
| Local launch endpoint | ApplicationContext owns the loopback listener on 10457 | Second process forwarding arguments | Existing startup preferences and launch handler |
| Own-server target | MysterLinkService resolves each confirmed link | Client window | Current listener, local identity and shared file index |

**Port roles under D-005**

| Port | TCP | UDP |
|---|---|---|
| Configured main port, including 6669 when selected | One wildcard listener, normal controls, TLS and all registered sections | One wildcard socket, ping, all server transactions and encrypted dispatch |
| 6669 when main is elsewhere | Existing LAN-address listeners only, built-in controls and stats 101 | Shared wildcard socket with server ping and stats 101/102 only |
| Retired custom port | Existing sessions only | Client work only while needed |

Keep the [P2 card contract](../design/ipv6.md#shared-stats-format-for-101-and-102). TCP 101 selects a section, UDP 101 sends an empty payload and UDP 102 sends a card. All reply with a card. Even minimal cards carry the actual destination IP and port as a string and filtered public addresses as a string array, possibly empty. The integer service port defaults to 6669 when absent. A reply goes to the observed source port, even when ephemeral. Neither that port nor the discovery port replaces the configured service port. Preserve the startup preference keys, launch framing and resource URI format.

### 6. Key decisions & edge cases

- **6669 changes roles.** A wildcard TCP listener can conflict with an address-specific listener on the same port. When returning to 6669, release only conflicting discovery listeners and restore them on failure. When leaving it, bind LAN listeners after retiring the wildcard. Keep the same UDP socket through both transitions.
- **Confirmed self links.** Only when opening a confirmed resource link for our own CID, choose a reachable loopback at the current service port. Prefer IPv4 loopback when usable and IPv6 loopback otherwise.
- **Direct Connect.** Contact the address and port the user supplied. Matching our own CID does not trigger a switch to loopback or a different address family. Preserve existing TLS verification and service-port correction.
- **Tracker.** Keep loopback out of peer ranking, storage and advertisements for both paths.
- **Single-instance ownership.** A busy singleton port means ownership may exist. Never start a second owner on the other family or replay arguments after sending them.
- **IPv4 UPnP.** Gateway unavailability, DNS and multicast failures must not hold up IPv6 startup. Ignore stale mapping results after network or port changes.
- Revisit D-005 only with a reproducible shared-binding failure on a supported platform. Record the environment and evidence for design review before changing architecture.

### 7. Acceptance criteria

- [ ] In IPv4-only, IPv6-only and dual-stack modes, a fresh launch, second launch with a URI, confirmed self link and restart work offline. One instance receives the URI exactly once.
- [ ] Own-server browsing works with an empty tracker. Neither opening a self link nor connecting to a typed loopback address adds a tracker entry or changes the routes for an existing identity.
- [ ] Direct Connect to our own LAN address still uses that address. Entering `[::1]:7000` contacts IPv6 port 7000 even when IPv4 loopback is available.
- [ ] On 6669 and a custom port, peers can ping over TCP and UDP, exchange 101 and 102 as applicable, complete an encrypted transaction, browse over authenticated TLS and download identical bytes. Wrong keys fail.
- [ ] Dual-stack peers use both families concurrently through the same running main listeners. No duplicate dispatch or missing family after rotation.
- [ ] All three port transitions preserve open sessions, restrict discovery to its intended services and survive restart. Shutdown releases owned sockets.
- [ ] Occupied TCP or UDP destinations leave the old service, saved port, announcements and mappings intact. Partial startup is visible and recovers. A subsequent valid change succeeds.
- [ ] IPv6-only startup and direct connections work without an IPv4 gateway. A slow or unavailable gateway does not block the UI.
- [ ] Linux, macOS and Windows evidence is recorded as described in section 10. Missing environments remain explicit open checks.

---
## ✦ IMPLEMENTATION DETAILS (for the implementation agent)
---

### 8. Affected files / classes

Paths below are relative to `src/main/java/com/`. Test paths in section 10 are relative to `src/test/java/com/`. Use the existing single Maven module and JDK 26.

- `general/net/LocalLoopback.java` **new** — select usable numeric loopbacks without DNS.
- `general/application/ApplicationContext.java` — use the same loopback selection for ownership and forwarding.
- `myster/link/MysterLinkService.java` — resolve a typed local endpoint on demand.
- `myster/net/server/Operator.java` — expose initial bind outcome and retain the bound channel.
- `general/net/AsyncDatagramSocket.java` — signal socket readiness, failure and termination.
- `myster/net/datagram/DatagramProtocolManager.java` — reserve and release a shared port safely.
- `myster/transaction/TransactionManager.java` — replace server registrations without losing client work.
- `myster/net/server/ServerFacade.java` — coordinate startup, port roles, commit, recovery and shutdown.
- `myster/server/ui/ServerPreferencesPane.java` — submit port edits and reflect completion.
- `myster/Myster.java` — coordinate diagnostics, listener readiness, preference requests and existing IPv4 UPnP work.

### 9. Step-by-step implementation

1. **Establish regression fixtures first.** Keep the existing two-family payload and concurrent TCP tests. Replace the simulated moves in `TestServerFacadePortChange` with calls to the real facade. Adapt `TestLanServerStats` to start the facade and leave the old preference intact until commit. Its constructed operators and in-memory UDP dispatch do not prove binding.

2. **Remove hostname dependencies.** In `general/net/LocalLoopback.java`, build the two numeric loopbacks from address bytes. Check TCP family usability with a temporary loopback bind on port zero, in stable IPv4-first order independent of JVM address preference. Only skip unavailable families. Surface unexpected errors. In `ApplicationContext.start`, select the first usable address once and pass the result to `connectToSelf` and `newSelf`. Preserve bind-before-publish, sync/flush, owner-only cleanup and the existing password/args acknowledgement. Keep 10457 loopback-only. For a previously published owner, try the other usable loopback only on connect failure before sending any bytes. If a connection succeeds but acknowledgement fails, surface the failure without attempting ownership. In `MysterLinkService.prepareLocal`, read the current port once on its existing worker, use `new MysterAddress(ip, port)` and check the active TCP listener with a bounded local connection before returning a target. Close probes, try the other available loopback on connection failure and fail clearly if neither works. Retain local file checks and pinned identity. Pass the target directly through `MysterLinkDispatcher` to `ClientWindowProvider.getOrCreateWindow`. Do not ask the tracker for a best address or seed it to satisfy a cache lookup. A header metadata cache miss is normal. Leave Direct Connect unchanged. `ServerLookup` already passes the resolved endpoint to `resolveDirectServer`. For loopback, `MysterServerPoolImpl.resolveDirectServer` verifies the peer over TLS. Its authenticated `DirectServer` result belongs to the caller and stays outside `IdentityTracker`. In `Myster.main`, keep interface enumeration best effort and remove the redundant blocking hostname lookup in `printoutAllIpAddresses`.

3. **Make binding observable.** In `Operator`, extract a package-local preparation method from `getServerSocketChannel`. Pass the same bound channel into the existing accept loop. Preserve idle renewal, stop semantics and socket ownership. Report initial and later bind failures, rate-limit repeats and cancel retries on stop. In `AsyncDatagramSocket.SocketRunner.loop`, signal readiness only after bind and selector registration. Provide a bounded wait for the server path with the original failure cause. Preserve asynchronous client construction and port zero. Clear readiness on channel loss. Make close interrupt backoff, wake selection and prevent another bind. Signal termination in finally. Never close a successful port probe and assume a later main bind will work.

4. **Manage UDP ownership.** Add a scoped reservation in `DatagramProtocolManager` that pins an existing or new manager while awaiting readiness outside its monitor. Release it on every exit. Recheck ownership and readiness before installing handlers. Do not let `mutateTransportManager` swallow registration failures on this path. Publish consistent handler snapshots to `GenericTransportManager.packetReceived` and `TransactionTransportImplementation.handleServerSidePacket`. Synchronize outstanding request changes and emptiness checks without invoking application callbacks under registry locks. Preserve pong transports, pending transactions, timers and reply checks. Recreate STLS against the destination transport's `resendTransaction`. Removing the last server code must remove an empty transaction transport without creating a new one. Close only unreserved, empty managers. Guard late cleanup by object identity.

5. **Centralize port roles.** Move eager discovery and mDNS work out of the `ServerFacade` constructor. Collect main registrations through `addDatagramTransactions`, `addServerStats` and `addEncryptionSupport`. Move direct ping registration from `Myster.addServerConnectionSettings` into the facade. Rework `initLanResourceDiscovery` and `moveDatagramProtocolsToNewPort` around the role table. Use `ServerUtils.findMyLanAddress()` unchanged. At `startServer`, activate each successful main transport independently, warn on failures and retry missing binds with bounded backoff. Delay mDNS and mapping until both are ready. Allow a new port request during recovery.

6. **Serialize changes and shutdown.** In `ServerFacade.changePort`, validate the active old port and requested range, ignore unchanged requests and reject stale or stopped work. Reserve UDP first, then prepare TCP, handling the 6669 conflict as in section 6. Leave unrelated discovery listeners alone for custom-to-custom changes. Stage registrations before exposing them. On failure unwind in reverse order, restore displaced discovery listeners and report any restoration failure. Never stop the old main listener during preparation. On success commit `ServerPreferences.setPort` once, reset observations for the new generation, activate new dispatch and retire old server roles. Coordinate stats reads with commit, including the outgoing `MysterDatagramImpl` port supplier. Restart mDNS once for the committed port. In `shutdownNetworking`, invalidate pending work, stop retries and release staged and active server resources. Keep the existing accepted-socket shutdown path. Never wait for a worker while holding a lock it needs.

7. **Connect preferences and optional services.** Change `ServerPreferencesPane.setOnServerPortChanged` from a post-save notification to a request returning a `PromiseFuture` with success or failure. In `save`, keep unrelated writes and name callbacks, disable repeat port edits while pending and handle success/error via `useEdt()`, including when the preferences window has closed. Restore only the port control on failure and show one actionable alert. In `Myster`, use `PromiseFutures.execute` for blocking changes. Run existing IPv4 `updateUpnpPortMappings` and `checkUpnpMapping` off the EDT independently of interface refresh. Skip them without usable non-loopback IPv4. Schedule mapping changes only after both listeners are ready on the committed port. Preserve generation checks, handle gateway failure separately from bind success and cancel pending work at shutdown.

### 10. Tests to write

Use real sockets, temporary profiles, bounded waits and deterministic cleanup. Mock the gateway, mDNS and file index at their boundaries. Run fixed-port cases exclusively on an isolated host. Verify family availability independently before conditional skips. A failed wildcard exchange on an available family is a failure.

| Test path (.java) | Coverage |
|---|---|
| `general/net/TestLocalLoopback` **new**, `general/application/TestApplicationContext`, `myster/link/TestMysterLinkService` | Both families, neither available, occupied singleton, stale preferences, two JVMs with opposite preferences, exactly one URI delivery, current port after rotation, unavailable listener and unchanged remote path. Remove the test reservation's hostname dependency. |
| `myster/net/server/TestOperator`, `general/net/TestAsyncDatagramSocket` | Actual bind conflict, ready channel reuse, dual-family payloads without reopening, close during retry and immediate reuse after termination. |
| `myster/net/datagram/TestDatagramProtocolManager` **new**, `myster/transaction/TestTransactionManager` **new** | Reserve during outgoing ping/transaction, timeout, cancellation, last-handler removal, stale callback and encrypted dispatch exactly once. |
| `myster/net/server/TestServerFacadePortChange`, `myster/net/server/TestLanServerStats` | 6669→custom→custom→6669, TCP-only and UDP-only blockers, conflict on a different local address when returning to 6669, retry after release, partial startup, shutdown race, no leaked ports. Verify old and new sessions, discovery restrictions, preference reload and announcement counts. |
| `myster/server/ui/TestServerPreferencesPane`, `myster/TestMysterUpnp` | Pending, unchanged, failed and successful saves, EDT callbacks, other edits retained, no mapping changes on failure, absent IPv4, slow gateway, rapid changes and stale observations. |
| `myster/net/server/TestServerFacadeTransports` **new integration suite** | Run the application protocol checks below before and after rotation and restart using a fresh facade with the saved profile. |

**Loopback regression checks**

Exercise `myster/link/ui/TestMysterLinkDispatcher` and `myster/client/ui/TestClientWindowProvider` with an empty tracker, then with a different cached route for the same key. Assert the confirmed self link uses loopback at the committed port with the local key in both cases. Reuse `myster/tracker/ui/TestServerLookup`, `myster/tracker/TestMysterServerPoolImpl` and `myster/tracker/TestIdentityTracker` for typed loopback, mismatched TLS identity, admission and restore. Check both loopback families and verify the tracker remains unchanged. In `TestServerLookup`, also supply a LAN address whose server returns our own key and verify the original address reaches direct resolution. Do not apply the self-link selector to this path.

**Application protocol checks**

- Send ping and UDP 101/102 from ephemeral peer sockets to the real manager. Inspect source family and port, full/minimal cards, actual destinations and advertised port. Use the shared manager for a real `MysterDatagramImpl.getBidirectionalServerStats` with `ParamBuilder.withExpectedServerPublicKey` on the main port. Initialize the client file lists and assert that transaction 102 actually ran. Separately check initial selection of 101 while lists are unavailable. Check wrong-key failure without downgrade. Two independent local managers would compete for the same destination port.
- Use `MysterStreamImpl.makeStreamConnection` with a pinned key, ping, TCP 101, `getTypes` and `StandardSuiteStream.getAllFilesAndMetadata`. Exercise `MultiSourceSender` with one direct source using the segment protocol in `myster/net/stream/client/msdownload/InternalSegmentDownloader.java` and a temporary file spanning several blocks. Compare bytes and SHA-256. Keep a connection open across rotation and finish a transfer. Verify rejection with a wrong key and denial of unauthorized private listings.
- Run sequentially with a temporary home and preferences root. Use `mvn test` with the repository's Mockito agent, then repeat the focused suites via `-Dtest=TestLocalLoopback,TestApplicationContext,TestMysterLinkService,TestMysterLinkDispatcher,TestClientWindowProvider,TestServerLookup,TestMysterServerPoolImpl,TestIdentityTracker,TestOperator,TestAsyncDatagramSocket,TestDatagramProtocolManager,TestTransactionManager,TestServerFacadePortChange,TestLanServerStats,TestServerPreferencesPane,TestMysterUpnp,TestPublicAddressObservations,TestServerFacadeTransports` with `-Djava.net.preferIPv4Stack=true` and separately `-Djava.net.preferIPv6Addresses=true`. Pass flags explicitly to child JVMs where applicable.

**Live acceptance matrix**

On Linux, macOS and Windows run IPv4-only, IPv6-only and dual-stack hosts with a second upgraded peer. Record actual interface and loopback availability. Include a host without IPv4 loopback and with unresolvable hostname. Start offline with fresh profiles, relaunch with a local URI, then use numeric peer addresses in both directions. Run the application checks on 6669 and a custom port, occupy each replacement transport in turn, release, retry, restart and repeat. On dual stack keep both families active concurrently. Verify startup without UPnP and preserve the existing IPv4 mapping on a rejected port change. Log OS, JDK, builds, actual endpoints, card values, hashes, failures and skips. JVM preference flags and loopback runs alone cannot close these checks.

### 11. Docs / Javadoc to update

Document readiness and close ownership on `Operator`, `AsyncDatagramSocket` and `DatagramProtocolManager`. Update `ServerFacade.startServer/changePort/shutdownNetworking`, the preferences callback, `ApplicationContext` and `MysterLinkService.prepareLocal` with failure and threading contracts. Follow [network conventions](../conventions/myster-coding-conventions.md#network-addresses) and [threading patterns](../conventions/myster-important-patterns.md#threading--concurrency). Write results in `docs/impl_summary/ipv6-transports.md`, link them from this plan and the parent delivery table, and reconcile `TODO.txt` with outstanding live checks.
