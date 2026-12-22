# P2 · IPv6 peer exchange

[Plan](../plans/ipv6-peer-exchange.md) · [IPv6 design](../design/ipv6.md#peer-exchange) ·
[Decisions](../design/ipv6-decisions.md#d-007--top-ten-parity--resolved) · [Remaining work](../../TODO.txt)

A dual-stack tracker can learn both public addresses for one server from one initial
contact. It checks each alternate against the same key before sharing it. Top Ten and
3DNS return one live, verified address per server, preferring the requester's family
and falling back to the other when necessary. A peer can advertise an empty list.
The four bootstrap cases passed with controlled peers. Live acceptance remains open.

## Implementation

| Area | Changed production classes | Contract |
|---|---|---|
| Address handling | `MysterAddressStringParser`, `UnresolvedMysterAddress`, `PeerAddressPolicy` | Stats and 3DNS use numeric fields with no DNS. Local family availability, same-prefix LAN referrals and public observations have separate checks. |
| Tracker | `IdentityTracker`, `MysterServerPool`, `MysterServerPoolImpl`, `Tracker`, `MysterTypeServerList` | A ping measures liveness. An authenticated exchange verifies the key at the address. Restore supported addresses for retry and verify them again before publication. The ranked list honors its limit. |
| Discovery | `TopTenReply`, `MysterServerLister`, `TopTenDatagramServer`, `FindClosestDatagramServer`, `FindClosestDatagramClient`, `ThreeDnsLookup` | TCP and UDP use the same private-type check and UTF bytes. Skip ineligible addresses before counting neighbors or spending lookup attempts. |
| Stats | `ServerStatsCard`, `ServerStats`, `ServerStatsDatagramServer`, `BidirectionalServerStatsDatagramServer`, `ServerStatsDatagramClient`, `BidirectionalServerStatsDatagramClient` | TCP and UDP 101 replies and both UDP 102 cards share the required fields, including startup replies. Apply private file-count visibility to outgoing 102 cards too. |
| Integration | `Myster`, `ServerFacade`, `PublicAddressObservations`, `StandardSuiteStream`, `MysterStreamImpl`, `MysterDatagramImpl`, `StandardDatagramClientImpl`, `EncryptingStandardDatagramClientImpl` | Clients and responders share one local observation record. The encrypted client passes the authenticated peer key to the stats decoder. |
| Search | `IPQueue`, `AsyncNetworkCrawler`, `MysterSearch`, `ServerSearch` | Skip unsupported addresses on admission. Top Ten hostnames still resolve on workers. |

## Protocol and review notes

- Deploy the [stats format](../design/Myster%20Bidirectional%20Server%20Stats%20Protocol.md)
  to peers and onramps together. `/Destination` is the actual target as a string.
  `/publicAddresses` contains up to eight numeric strings, each at most 64 characters.
  The sender uses its configured service port for all candidates. An omitted `/Port`
  means 6669 in either direction. Reject mistyped or out-of-range request ports and
  use 6669 for those values in replies.
- Kept the existing `MysterServerImplementation` port extraction and cleanup. The pool
  contacts the supplied port once. A different advertised service port needs a later
  verification before publication. A current reply can switch a server back to 6669
  by omitting `/Port` or sending 6669 explicitly. A malformed port or a stale reply
  cannot retire a working port. The existing profile and wildcard bindings are unchanged.
- The stats timer contacts each server at its best address once per cycle.
  `IdentityTracker` pings each address independently. After a restart, a restored
  alternate can be verified when advertised again or contacted directly.
- Shared Top Ten payloads stop at 100 servers or 4096 bytes including the terminator.
  [3DNS](../design/Myster%203DNS.md) retains schema 1. Both directions of the stats
  exchange call `suggestAddress` for each eligible hint. A verified reply can supply
  further hints. The pool consults the dead-address cache and applies a 60-second
  cooldown to repeated address/key suggestions. There is no separate alternate queue.
- Network snapshots refresh every 30 seconds. Confirmed IPv4 UPnP mappings are
  rechecked every five minutes. Reports expire after 30 minutes and the record holds
  64 observations. Losing an IPv4 mapping preserves IPv6 reports. A temporary UDP port
  never supplies a service port. A public candidate is a hint until verified by a peer.
- Review the new numeric parser and referral contracts in the
  [coding conventions](../conventions/myster-coding-conventions.md), especially when
  P5 adds scoped link-local addresses. The public filter conservatively excludes
  special-purpose blocks, including exceptions inside those blocks. Revisit prefix
  data against the [IPv4 registry](https://www.iana.org/assignments/iana-ipv4-special-registry/iana-ipv4-special-registry.xhtml)
  and [IPv6 registry](https://www.iana.org/assignments/iana-ipv6-special-registry/iana-ipv6-special-registry.xhtml)
  when allocations change.

## Verification on Linux with OpenJDK 26

Offline Maven runs used a temporary user profile and headless mode on 2026-12-19.

| Run | Result |
|---|---|
| Full suite | 1,135 passed, zero failures or errors. Only `TestSearchThumbnailGui` skipped because it requires a desktop. |
| 16 focused suites with `-Djava.net.preferIPv4Stack=true` | 156 passed |
| Same suites with `-Djava.net.preferIPv6Addresses=true` | 156 passed |

`TestMysterServerPoolImpl` starts with a single contact using controlled TLS and
datagram responses. It tests IPv4 only, IPv6 only and dual stack starting with each
family. It checks exact and neighboring addresses, re-verification after restart,
wrong keys, concurrent claims and stale port changes. `TestIdentityTracker` checks
the selection rules. `TestTopTenProtocol` compares actual reply bytes including access
control, truncation and framing. `TestFindClosestDatagramProtocol` and
`TestThreeDnsLookup` cover malformed fields and skipping unsupported candidates.

On 2026-12-20, the full and minimal builders, field paths and file-count checks moved
into `ServerStatsCard`. Both builders return complete cards. `ServerStats` handles TCP
section 101 only. The headless suite passed again with 1,136 passing and one desktop
test skipped.

`TestServerStatsCard` checks the serialized fields on all four paths and round-trips
both builders without a separate encoding call. `TestLanServerStats`
uses real loopback TCP connections and local UDP handler dispatch across port changes.
`TestPeerAddressPolicy`, `TestPublicAddressObservations` and `TestMysterUpnp` cover
public exclusions, expiry, corroboration and mapping loss with a simulated gateway.
Search fixtures include mixed families and completion when all results are skipped.

## Remaining acceptance checks

- **P2 and P4** — The local resolver returned no AAAA answer for `myster.ddnsgeek.com`.
  The test machine lacked routable IPv6. Provision and verify a reachable seed. Repeat
  the four cases with fresh profiles, actual peer processes and a third peer querying
  both discovery protocols. Disable each path in turn and repeat after a port change.
  IPv6 preference in the JVM does not establish IPv6-only operation.
- **P2 and P3** — Exercise a real router with same-port TCP and UDP forwarding and
  temporary outbound mappings. Verify startup and port changes on single-stack hosts.
- **P5** — JmDNS 3.6.5 started on one multicast-capable IPv6 link-local interface.
  Verify bidirectional discovery, withdrawal and rejoin between two machines, including
  the ASUS Wi-Fi network. No IPv6 subnet sweep was added.
