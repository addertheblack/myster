# P2 · IPv6 peer exchange

> **Related plan:** [P3 · IPv6 transports](./ipv6-transports.md) — required by: P3 exercises shared stats cards and public observations over real sockets.

[Implementation results and open checks](../impl_summary/ipv6-peer-exchange.md) · [Design and acceptance criteria](#design-section) · [Implementation steps](#9-step-by-step-implementation) · [Tests](#10-tests-to-write)

> **Related plan:** [IPv6 address parsing and formatting](./ipv6-endpoints.md) — predecessor: supplies canonical address strings and value equality.

> **Related plan:** [Bidirectional Server Stats Exchange](./bidirectional-server-stats.md) — extends: shares the card across 101 and 102 and verifies alternate addresses.

> **Related plan:** [3DNS core data structures](./myster-3dns-part-1a.md) — depends on: reuses the ordered CID walk.

> **Related plan:** [3DNS FIND_CLOSEST](./myster-3dns-part-2a.md) — extends: preserves the one-address wire format.

> **Related plan:** [3DNS candidate verification](./myster-3dns-part-2b.md) — depends on: preserves the expected-key query for each usable candidate.

> **Related plan:** [3DNS iterative CID resolution](./myster-3dns-part-3.md) — extends: filters addresses before spending lookup attempts.

> **Related plan:** [Search for Servers by Name and Description](./server-name-description-search.md) — extends: filters mixed Top Ten lists in the shared crawler.

> **Related plan:** [AsyncTaskTracker completion context](./async-task-tracker-context.md) — depends on: keeps crawler completion and cancellation intact.

P2 of [IPv6 compatibility](../design/ipv6.md) · [Must Haves](../design/ipv6.md#what-success-looks-like) ·
[Decisions D-003 and D-007–D-010](../design/ipv6-decisions.md) · [P1 results](../impl_summary/ipv6-endpoints.md) ·
[Convergence review](../design/ipv6.md#convergence-review)

## Design section

### 1. Summary

A client finds a server over IPv4. The server's stats also list its public IPv6 address. The pool checks that address against the same server key and adds it to the same tracker entry. An IPv6 caller can now learn the IPv6 address through Top Ten or 3DNS. This works in either direction, in one crawl.

### 2. Non-goals

- P3 covers listeners and transfers, P4 covers bootstrap and connection retries, and P5 covers mDNS, scoped IPv6 and LAN discovery. Keep wildcard bindings and IPv4 subnet ping unchanged.
- Keep one identity per exact IP and port. No profile migration, second CID index, old wire decoder or family negotiation.
- Separate external port configuration and support for port translation are out of scope.

### 3. Assumptions & open questions

All three network modes are required. Peers upgrade together. Learning both addresses requires the peer to know and advertise both, and the receiver to reach both. A peer behind double NAT may know neither. An empty list is valid.

Myster uses one configured service port for LAN and internet access. Any router forwarding TCP and UDP to Myster must preserve that port. The observation, probe and payload limits below are proposals.

### 4. Proposed design

**Which address do I return?** Give `IdentityTracker` one selection method for discovery replies. Consider only up, verified service addresses safe to share with the requester. Prefer the observed request family, then use the existing best-address ordering within that family. Fall back to the other family if necessary. Local callers can still use `getBestAddress()` to retry a down server.

| Eligible addresses for one server | IPv4 requester | IPv6 requester |
|---|---|---|
| Both | IPv4 | IPv6 |
| Only IPv4 | IPv4 | IPv4 |
| Only IPv6 | IPv6 | IPv6 |
| Neither | Omit | Omit |

**How do I learn the others?** Each stats sender reports its own public addresses. The receiving pool checks supported alternatives asynchronously. A successful check adds one address. A failed check affects only that address. The sender also tells us where it sent the card, which helps us learn our own public addresses.

### 5. Architecture connections

The tracker already groups addresses by identity. The pool owns network checks. The handlers know the actual remote socket and the caller's access rights. A separate, process-local record holds observations about *us* so they can be used before the tracker has any peers.

| New / changed thing | Owned / created by | Called / used by | Connects to (existing) |
|---|---|---|---|
| Discovery address selection | `IdentityTracker` | Type ranking and CID walk through the pool | Address health and identity maps |
| Alternate checks | Server pool | Address suggestions | TLS and UDP stats using the expected key |
| Our public addresses | `Myster` | Stats readers, writers and IPv4 UPnP | Local service port and network changes |
| Shared stats card | Stateless codec | TCP and UDP 101 replies, UDP 102 in both directions | MessagePak, identity and type visibility |

TCP 101 selects the section alone. UDP 101 sends an empty request. UDP 102 sends a card when local lists are ready. Use 101 during startup. A failed 102 stays failed. Full and minimal replies use the [same fields](../design/ipv6.md#shared-stats-format-for-101-and-102).

| MessagePak field | Type | Meaning for the sender |
|---|---|---|
| `/Port` | `int` | The port peers use to reach my server, the same on the LAN and externally |
| `/Destination` | `String` | The actual IP and port I'm sending this card to, including LAN or temporary ports |
| `/publicAddresses` | `String[]` | My likely public service addresses in both families, or `[]` |

Each string encodes one numeric `MysterAddress`. Top Ten retains UTF strings and an empty terminator. 3DNS retains one literal IP and integer port per key. Saved addresses keep P1's format.

### 6. Key decisions & edge cases

- Both Top Ten transports share access checks, order, count and byte limits. Skip ineligible servers before counting. Apply the same selection during each 3DNS neighbor walk.
- An omitted `/Port` means 6669 in either direction. A current reply can move a server back to 6669 whether the sender omits the field or sends 6669 explicitly. Reject a mistyped or out-of-range port in a 102 request. In replies, use 6669 for an invalid port only if doing so preserves any known service port.
- Keep existing port correction. A LAN query to 6669 can return `/Port = 8000`. Use the peer's IP at 8000. An incoming 102 card from UDP source port 53124 with the same `/Port` also points to service port 8000.
- `/Destination` reports the actual socket address. An observation can suggest a public IP. Always pair it with our configured service port in `/publicAddresses`. Exclude LAN, multicast and other special addresses from public learning.

### 7. Acceptance criteria

Checked items have automated coverage. The remaining items also need the live tests in §10.

- [x] TCP and UDP Top Ten return identical lists for the same caller, type and tracker state. Private nonmembers receive an empty list. 3DNS exact and neighbor results follow the same family matrix.
- [ ] One crawl from either family learns both working addresses under one CID on dual-stack. Single-stack peers retain only their supported family and continue past unsupported results.
- [ ] All four card paths report the real destination and both known public families. Startup, empty lists and LAN-only operation work. Excluded observations never become public hints or probes.
- [ ] LAN discovery on 6669 and an internet card exchange through same-port forwarding both yield the configured service port. A temporary source port never becomes a service port through observation.
- [x] Wrong keys, malformed cards, stale observations, timeouts and restarts cannot replace a verified sibling. A confirmed service port change retires stale addresses.

---
## ✦ IMPLEMENTATION DETAILS (for the implementation agent)
---

### 8. Affected files / classes

Paths are relative to `src/main/java/com/myster/`. Brace groups name files in the same directory.

- `net/{MysterAddressStringParser,UnresolvedMysterAddress}.java` — numeric-only parsing for wire fields.
- `net/PeerAddressPolicy.java` **(new)** — supported families, local network snapshot and distinct public and LAN checks.
- `net/{ServerStatsCard,PublicAddressObservations}.java` **(new)** — shared codec and separate local state.
- `Myster.java`, `net/server/ServerFacade.java` — inject shared state into main and discovery handlers, UPnP and clients.
- `net/stream/server/ServerStats.java`, `net/server/datagram/{ServerStatsDatagramServer,BidirectionalServerStatsDatagramServer}.java` — real targets and minimal replies.
- `net/datagram/client/{MysterDatagramImpl,ServerStatsDatagramClient,BidirectionalServerStatsDatagramClient}.java` — destination, validation and authenticated observations.
- `net/stream/client/{StandardSuiteStream,MysterStreamImpl}.java` — TCP 101 and peer validation.
- `tracker/{IdentityTracker,MysterServerPool,MysterServerPoolImpl,MysterServerImplementation}.java` — verified addresses, refresh, restoration and CID walk.
- `tracker/{Tracker,MysterTypeServerList}.java` — type ordering and limits.
- `net/server/TopTenReply.java` **(new)** — shared access check, address list and encoding.
- `net/stream/server/MysterServerLister.java`, `net/server/datagram/TopTenDatagramServer.java` — pass caller details and send the shared reply.
- `net/{server/datagram/FindClosestDatagramServer,datagram/client/FindClosestDatagramClient}.java`, `threedns/ThreeDnsLookup.java` — selection and candidate admission.
- `search/{IPQueue,MysterSearch,AsyncNetworkCrawler,ServerSearch}.java` — filter resolved results and seeds before scheduling work.

### 9. Step-by-step implementation

1. **Cover existing port correction.** With the main port set to 8000, check that the handlers installed by
   `ServerFacade.initLanResourceDiscovery` on 6669 and the main handlers in `Myster` all advertise 8000.
   Keep `MysterServerImplementation.extractCorrectedAddress` for replies and the observed source IP plus
   `/Port` in `BidirectionalServerStatsDatagramServer` for requests. Both paths work with the existing stats fields.

2. **Define address eligibility.** Use normalized P1 values throughout. Share the literal grammar with
   `MysterAddressStringParser.parse` without resolving names. Keep bare-IP parsing for 3DNS separate from IP-with-port parsing.
   Recognize a syntactically valid but excluded literal in a stats card so it can be ignored individually, including
   link-local values. Never import another host's interface scope. Keep P1 user input unchanged.
   - Cache an injectable snapshot of enabled interface addresses, prefixes and usable JVM socket families. Refresh off the EDT on network changes.
     Check the destination's family and scope. Loopback alone cannot establish external connectivity. A single timeout never disables a family.
   - Implement the [public address exclusions](../design/ipv6.md#shared-stats-format-for-101-and-102) as tested prefix data, with no runtime registry lookup.
     Reject wildcard, broadcast, multicast and unusable scoped referrals. Share private IPv4 or ULA routes only with a requester on the same locally attached prefix.
     Leave `NetUtils.isLanAddress`, transaction reply matching and multicast discovery unchanged.

3. **Centralize selection.** Add `IdentityTracker.selectDiscoveryAddress(identity, requester)` returning
   `Optional<MysterAddress>`. Record verified service status on the exact address/identity association separately from
   `AddressState.up`. Clear proof on removal or reassignment. Filter first, partition by the normalized requester family,
   then reuse the stable preference order from `getBestAddress` without its down fallback. No network I/O under tracker locks.
   - Expose selection through the pool. Add `findClosestForDiscovery(target, limit, requester)` returning a
     `ThreeDnsAddressCandidateSet`. Select exact separately, then reuse `IdentityTracker.findClosest` in each direction.
     Count only candidates with an eligible address and a live cached server. Preserve wraparound and per-side order.
     Keep `findClosestByCid` for local seeds and retained slots. Update pool test doubles.

4. **Share card encoding and validation.** Factor the full and minimal `ServerStats` builders through `ServerStatsCard`.
   Preserve existing metadata, caller-specific visibility, length framing and MessagePak-facing APIs.
   - Compute `/Destination` per send from `MysterDatagramImpl.extractAddress(params)` for 102 requests,
     `transaction.getAddress()` for both UDP replies before port correction, and the remote IP and port of
     `context.socket()` for TCP 101. Write canonical `toString()` values using `putString` and `putStringArray`.
     Omit the port only when it is 6669. Keep an actual empty array.
   - Use one decoder in `StandardSuiteStream.getServerStats`, both UDP clients' `getObjectFromTransaction` and
     `BidirectionalServerStatsDatagramServer.readClientStats`. Validate type, count and numeric syntax before mutation.
     Propose at most eight addresses and 64 characters per numeric string. Accept either or both address
     fields being omitted. Skip missing observations and hints. Reject malformed address fields,
     including null array entries. Test through serialized bytes so the tests exercise `MessagePak.fromBytes`.
     Use `isPortValid` with the request/reply distinction in §6. Fail through `IOException` or `BadPacketException` and complete the future.
   - Keep the startup choice in `getBidirectionalServerStats`. All responders send minimal cards when counts are unavailable.
     Preserve caller CID checks and verify the TCP stats key against the TLS peer in `downloadKeyFromServer`.

5. **Learn our own addresses.** Wire one `PublicAddressObservations` through both sets of handlers and clients.
   Record an authenticated peer's destination only after validation. Keep the actual source IP, reporter CID, direction,
   destination and network generation. Repeated reports from one peer refresh one observation.
   - Proposed defaults are 64 recent entries, 30 minutes to expiry and two distinct CIDs on distinct source IPs for corroboration.
     Prefer a current IPv4 mapping confirmed for TCP and UDP by `Myster.updateUpnpPortMappings`, then corroborated inbound destinations,
     then other observed public IPs. Construct every advertised address with our configured service port.
   - Deduplicate and reserve room for both families before truncation. Apply the public filter on ingestion and send.
     Clear affected observations on interface, mapping or port changes. Ignore late callbacks from an old generation.
     Never copy another server's `/publicAddresses` into our own list.

6. **Verify peer addresses in the pool.** Keep the existing observed source IP plus advertised port suggestion for 102 requests.
   Accept alternate hints only for a confirmed peer. For unauthenticated cards use the ordinary verification path first
   and learn alternatives from the verified exchange. Keep anonymous peers on their current path without merging claims.
   - In `refreshMysterServer` use `ParamBuilder.withExpectedServerPublicKey` on TLS and UDP when the key is known.
     On first contact use the authenticated TLS key for UDP. Require matching stats identity for a keyed check.
     Check the supplied IP and port once. Record a different advertised service port for later
     verification. The discovery exchange alone cannot verify the service at a different port.
   - Skip individual public hints whose port disagrees with the sender's `/Port`. Filter unsupported families
     and nonpublic IPs before scheduling. Coalesce by address and expected key. An unkeyed or differently keyed
     in-flight refresh cannot certify a claim. Bypass the known-address shortcut for unverified routes.
     Loop over `suggestAddress` for each authenticated card, including cards from newly learned addresses.
     Use the same dead-address cache and 60-second suggestion cooldown for all sources.
     Preserve independent caller cancellation.
   - Commit the verified address on `TrackerUtils.INVOKER`. Keep port correction in the pool and
     stale-port cleanup in `refreshStats` for confirmed changes. Never prune working siblings based on a malformed port or a stale reply.
     Group stale cleanup by family and LAN/public class. Preserve healthy siblings on all failures.
   - In `restoreMysterServer`, distinguish an unsupported family from corrupt data before deleting a node.
     Restore supported addresses as local retry candidates. Keep the profile format. Schedule one stats refresh
     per server using `getBestAddress()`. Keep pings per address in `IdentityTracker`. A restored alternate
     can be verified when advertised again or contacted directly.

7. **Connect the handlers.** Pass the observed source and authenticated caller CID into `TopTenReply`. Wire the access reader
   to UDP in `Myster`. Apply `AccessEnforcementUtils.isAllowed` before returning any private results.
   - Fix `MysterTypeServerList.getTop(x)` for ordinary callers. For replies walk the full ranked snapshot from `Tracker.getAll(type)`,
     treating a missing list as empty and retaining the up/tried checks. Select once per identity.
     Stop at 100 servers (the current request in both handlers)
     or the common byte budget. Replace TCP's all-address loop and UDP's unchecked first-address fallback.
   - Encode complete UTF tokens with `MysterAddress.toString()`, reserving the empty terminator. Use the same bytes on TCP and UDP.
     Start with a 4 KiB payload cap, verify the largest framed encrypted reply fits the datagram transport and test truncation with a smaller injected cap.
   - In `FindClosestDatagramServer` serialize the selected candidates directly. Preserve transaction 303, schema 1, zero or one exact,
     default two and maximum four per side, and 16 KiB maximum. Emit `getIP()` and `getPort()` separately.

8. **Filter on receipt.** Replace the regex and `InetAddress.getByName` in `FindClosestDatagramClient.readCandidate`
   with strict numeric IP and port checks. Validate the entire response before filtering unsupported results.
   The seed provider supplies live, locally supported addresses. In `ThreeDnsLookup` filter remote hints
   before queuing them, preserving neighbors, proof and attempt limits.
   In `MysterSearch.resolveTopTenAddresses` and `AsyncNetworkCrawler.addIps` keep hostname resolution on workers.
   Filter before both queue insertion and tracker callbacks, including resolved onramps. Guard `IPQueue.addIP`
   and pool entry points as well. Skipped results must still let the crawl finish.

### 10. Tests to write

Under `src/test/java/com/myster/`, use deterministic network modes, clocks and fake peers. Keep address classification fixtures offline.

| Suite | Evidence |
|---|---|
| `tracker/TestIdentityTracker`, `TestMysterServerPoolImpl`, `TestMysterServerImplementation` | Matrix in §4, two same-family addresses, mapped IPv4, down/unknown, restart, alternate failure, wrong-key races, cyclic hints and cooldown, cancellation, cleanup and retry. |
| `transaction/TestTopTenProtocol`, new `tracker/TestMysterTypeServerList` | Compare actual TCP/UDP bytes and decoded lists for both families, public/member/nonmember, empty, missing type, skipped first server, 100 cap, byte limit and encrypted framing. Test local limits 0, 1 and larger than available. |
| `transaction/TestFindClosestDatagramProtocol`, `threedns/TestThreeDnsLookup`, `tracker/TestTrackerThreeDnsCandidates` | Exact and both sides, skip before limiting, wraparound, unsupported exact with usable neighbors, malformed literal and port as bad packets, zero DNS and no wasted attempts. |
| `net/TestServerStatsCard` (new), `transaction/TestBidirectionalServerStatsDatagramProtocol`, `net/server/TestLanServerStats` | Inspect raw MessagePak types and remote ports on all four paths in both families. Cover empty, single and mixed lists, minimal replies, ACLs, missing/wrong types, oversized lists, bad identity and ports 0, −1 and 65536. |
| New `net/TestPeerAddressPolicy` and `net/TestPublicAddressObservations` | Each excluded range, mapped forms, 224.0.0.251, ff02::fb, positive public cases, mixed hints, same-LAN privacy, repeated and conflicting reports, expiry, UPnP, port changes and stale callbacks. |
| `search/TestMysterSearch` and new `search/TestAsyncNetworkCrawler` | Usable entries around unsupported and malformed ones, `UnknownHostException` per bad token, worker DNS, EDT delivery, cancellation and completion with all results skipped. |

**Integration.** Run a controlled seed, a dual-stack server and a fresh tracker through [all four bootstrap rows](../design/ipv6.md#what-success-looks-like).
Inspect the CID after the first refresh and query both discovery protocols from another peer. Repeat with one path failing.
Exercise main and LAN discovery listeners, same-port TCP/UDP forwarding and a temporary outbound source port.
Verify that a mismatched public hint is skipped without losing a valid sibling. Repeat after changing the configured port.
Use isolated fixtures for public hints. Record actual single-stack runs separately from simulated family selection.

Run focused Maven tests after each step, then the headless suite with a temporary profile. Start the [seed and JmDNS feasibility checks](../design/ipv6.md#discovery)
in parallel with P2. Record unverified external prerequisites separately for P4 and P5.

### 11. Docs / Javadoc to update

Document local retry versus discovery selection on `IdentityTracker`, verified refresh semantics on `MysterServerPool`,
limits on `getTop`, and direction, types and error handling on `ServerStatsCard`. Update the
[stats protocol](../design/Myster%20Bidirectional%20Server%20Stats%20Protocol.md), [3DNS](../design/Myster%203DNS.md),
[IPv6 status](../design/ipv6.md#delivery-order-and-release-checks) and [TODO](../../TODO.txt) against actual results.
Record tested modes, limits, port correction and remaining live checks in `docs/impl_summary/ipv6-peer-exchange.md`.
