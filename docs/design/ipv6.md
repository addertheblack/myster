# Epic Technical Design Document: IPv6 compatibility

**All requirements are Must Haves.** Myster must support its full client and server
workflows on the LAN and over the internet in IPv4-only, IPv6-only and dual-stack modes.
All deployed peers can upgrade together. Interoperability with earlier protocol versions
is outside scope. Existing local profiles and downloads still need to reopen.
See the [decision log](ipv6-decisions.md).

P1 covers unscoped address text and storage. Local wildcard tests and the TCP worker fix
are also in place. See [TODO.txt](../../TODO.txt) for remaining network and release work.

## What success looks like

Run both scenarios in **each** network mode, starting with empty profiles.

**LAN.** Disconnect the LAN from the internet. Two machines must discover each other
automatically without manual addresses or cached peers. Search, browse, download and
resume files in both directions. Verify the bytes. Disconnect and rejoin one machine
and confirm it reappears once, even when reachable over both families.

**Internet.** Bootstrap independently of LAN discovery. After bootstrap
and the first stats refresh, inspect the tracker for a server advertising two working
public addresses. Check the addresses under the same server CID.

| Local tracker mode | Initial contact | Expected verified addresses |
|---|---|---|
| IPv4 only | IPv4 | IPv4 only |
| IPv6 only | IPv6 | IPv6 only |
| Dual-stack | IPv4 | Both IPv4 and IPv6 |
| Dual-stack | IPv6 | Both IPv4 and IPv6 |

The alternate comes from server stats during the same crawl. Verify it independently.
If the server only has one usable address, retain it where supported.

Search by server and file, browse, download, quit, resume and verify the bytes. Have a
second machine discover this installation and download from it. In dual-stack mode,
repeat with IPv4 failing and then with IPv6 failing. Test upgraded single-stack clients
against a dual-stack server and the reverse direction for each supported family.

| Requirement | Priority | Design component | Status |
|---|---|---|---|
| IPv4-only, IPv6-only and dual-stack operation | Must Have | [Addresses](#addresses), [Connections](#connections), P1–P7 | Covered |
| Automatic inbound TCP and UDP access on supporting IPv4 and IPv6 gateways | Must Have | [Gateway control](#gateway-control), P7 and P6 | Covered |
| Internet discovery | Must Have | [Peer exchange](#peer-exchange) and [Discovery](#discovery), P2–P4 | Covered |
| Automatic LAN discovery | Must Have | [Discovery](#discovery), [Wi-Fi tests](#wi-fi-tests), P5 | Gap |
| LAN operation without internet access | Must Have | [Connections](#connections) and [Search and transfer](#search-and-transfer), P3–P6 | Covered |
| Search and downloads | Must Have | [Search and transfer](#search-and-transfer), P4–P6 | Covered |
| One-way 101 and bidirectional 102 share the server stats format | Must Have | [Server stats](#shared-stats-format-for-101-and-102), P2 and P6 | Covered |

Covered means the design addresses the requirement. Every requirement must pass before release.

## Addresses

P1 keeps a resolved `InetAddress` and port in `MysterAddress`. The factory and picker
use `MysterAddressStringParser` for syntax and canonical formatting.
`UnresolvedMysterAddress` holds the parsed numeric IP or hostname and port. Tracker preferences and partial
downloads write `toString()` and read through the same factory. The header uses
`toStringWithPort()`. The picker, pool, restored tracker addresses and search queue
exclude wildcard peers by testing `InetAddress.isAnyLocalAddress()`.
The tracker rejects loopback peers (`127.0.0.0/8` and `::1`) on suggestion, crawl
and restore. Direct connections to loopback verify the server over TLS and return
its stats to the caller without adding the server to the tracker.

D-002 gives the picker, direct connection, preferences and resume a common grammar.
Accept `example.com` at port 6669 and `example.com:7000` at port 7000, whether DNS
returns IPv4, IPv6 or both. Keep domain names unbracketed.
Accept `2001:db8::1`, `[2001:db8::1]` and `[2001:db8::1]:7000`. A bare multi-colon
literal always means the whole address at port 6669. An explicit port is decimal 1–65535.
Parse locally and resolve hostnames off Swing's event thread. The factory rejects DNS on
that thread and accepts numeric IPs there. Ignore malformed entries individually,
preserving good siblings. Keep signed onramp strings intact.

Use one canonical IPv6 spelling throughout, following
[RFC 5952 §4](https://www.rfc-editor.org/rfc/rfc5952.html#section-4).
For example, `[2001:0DB8:0:0:0:0:0:1]:6669` and `2001:db8::1` both produce
`2001:db8::1` from `MysterAddress.toString()`. A custom port produces `[2001:db8::1]:7000`.
The copyable header always includes the port. Preserve IPv4 syntax. Compare and hash
the normalized IP and port directly so equivalent spellings share one tracker key.

D-004 separates address, scope and identity. Normalize IPv4-mapped addresses to IPv4.
A link-local IPv6 address requires the receiving interface or an explicit local zone.
Include the interface index in equality and hashing for that case only. Accept local zone
syntax in P5 once scope-aware keys and storage rules exist. Reject ambiguous unscoped
link-local destinations. Never trust a remote zone identifier. Use local discovery to
recover scoped routes by verified identity. For partials with only a scoped source, store
a source identity when available and mark the route for rediscovery. Leave an unidentifiable
partial paused for source selection rather than trying a stale interface. Do not rewrite old
profiles wholesale. Old unbracketed IPv6 with an appended port is inherently ambiguous.

## Connections

| Owner | Current behavior | Target and failure handling |
|---|---|---|
| ServerFacade and Operator | TCP wildcard on the main port plus LAN discovery bindings on 6669 when the main port differs | Verify both families on the configured port and keep discovery-only listeners distinct. |
| AsyncDatagramSocket and datagram managers | Wildcard DatagramChannel and shared dispatch | Verify replies travel over the appropriate family and port, including ping, encrypted transactions and stats. Keep one logical registration per protocol. |
| TLSSocket and client protocol | Connect to a resolved address | Preserve expected keys, timeouts and cancellation across alternatives. Close losing sockets. |
| IdentityTracker and server pool | Rank addresses and prune down addresses, with two different LAN predicates | Keep reachability per address and family. Retain a usable alternate during cleanup, port correction and restart. |

Under D-005, keep the current wildcard bindings. On a dual-stack host, integration tests must
exchange traffic with both `127.0.0.1` and `::1` through the same running TCP listener and
through the same running UDP socket. Check replies and ports. Keep single-stack operation
working when only one family is available. Investigate separate listeners only after reproducing
a shared binding problem on a supported platform.

Surface an unexpected bind failure, preserve working listeners and roll back a failed port
switch. Start each gateway operation independently after the main listeners are ready.
Check local resource links (`MysterLinkService` hardcodes 127.0.0.1), singleton startup and
local host diagnostics with IPv4 disabled. Choose a reachable local loopback for self links.

D-006 adds an ordered list alongside the existing factory that returns one address. Use all DNS answers,
deduplicate and alternate families starting with the system preference. Start the next candidate
on failure or a bounded delay within the existing operation deadline. A working UDP route does
not prove TCP reachability. Verify the expected identity before accepting a connection. Never
downgrade verification. Cancel pending work, discard stale callbacks and show one final error
when all candidates fail. Audit Add Server, messages, startup, picker and crawlers for blocking DNS.

### Gateway control

D-011 makes automatic router configuration a Must Have in P7. On supporting gateways
Myster must enable inbound TCP and UDP for its committed service port on each available
family. IPv4 uses same-port UPnP mappings. IPv6 uses the gateway's
[WANIPv6FirewallControl service](https://upnp.org/specs/gw/UPnP-gw-WANIPv6FirewallControl-v1-Service.pdf)
to admit traffic to this host's global IPv6 address without translation.

P7 starts with a library evaluation. Check IPv6-only discovery and control, IPv4
mapping target inspection, lease management, maintenance, licensing, transitive
dependencies and packaging on all three desktops. Compare a maintained library with
extending WaifUPnP or a small dedicated client. Record the selection and evidence
before committing to a dependency. P3 retains the current IPv4 integration and
provides listener readiness, committed port changes and shutdown to P7.

The application owns independent background work for each family. Discover the gateway
on the relevant interface, request both protocols, maintain leases and replace the rules
on a committed port or network change. Release owned rules on shutdown.
Check IPv4 mapping ownership before replacement or removal. Preserve user rules.
For IPv6, select a stable public address on the gateway-facing interface, use it for
control and track each pinhole ID and expiry separately. Test partial failures,
stale callbacks and address changes without losing valid hints for the other family. Never expose a
separate discovery port, the launcher or another device. Preserve working rules on a
failed rebind. Failure or absence of one service must leave the other family, local
service and outbound connections usable. Explain which protocol needs manual setup.

Only a current pair of gateway rules supplies a gateway-derived stats hint for that family.
Keep P2's independent observations and remote identity verification. Router success
cannot establish end-to-end reachability through upstream or host firewalls.
From an independent network test both protocols on each family without prior outbound
traffic to the test peer. Repeat after renewal, port change, gateway restart and app
restart. Verify cleanup and denied or unavailable gateway behavior separately.

## Peer exchange

**Top Ten parity (D-007).** TCP `MysterServerLister` and UDP `TopTenDatagramServer`
use `TopTenReply` for private-type access, ranked selection and UTF encoding. The limit
is 100 distinct servers or 4096 payload bytes including the empty terminator, whichever
comes first. A skipped server consumes no slot. Only transport framing differs.

**One address per server (D-003).** Apply the same rule to TCP and UDP Top Ten and
each [3DNS](Myster%203DNS.md) exact or neighbor candidate. First select live, verified,
publishable routes. Use the observed TCP peer or UDP source family after normalizing
IPv4-mapped addresses. Rank routes within the chosen family.

| Eligible addresses for this server | Request over IPv4 | Request over IPv6 |
|---|---|---|
| Both | IPv4 | IPv6 |
| IPv4 only | IPv4 | IPv4 |
| IPv6 only | IPv6 | IPv6 |
| None | Omit | Omit |

Count one server slot for each returned address. Skip empty candidates before applying
limits. A different-family result still counts. Preserve section and transaction 10's UTF
strings and empty terminator. Keep FIND_CLOSEST's single literal IP and port per key,
zero or one exact match, existing per-side limits and 16 KiB cap. No family negotiation
or extra address fields are needed in discovery replies.

**Receiving mixed lists.** A client can receive a family it cannot use. Skip that entry
before enqueueing, connecting or adding it to the tracker. Keep processing the remaining
entries. For 3DNS, skip unsupported candidates after validating the wire response and
before consuming a query attempt. An unusable exact candidate cannot complete a lookup.
Preserve valid neighbors and the existing key verification and retry limits.

Test mixed lists in both single-stack modes. Put an unsupported address between two
supported entries and verify the client still discovers both usable peers.

### Server stats and tracker state

D-009 carries the sender's known public IPv4 and IPv6 addresses together in server stats.
For example, an IPv4 Top Ten reply gives A one IPv4 address for B. A contacts B at that
address and obtains B's stats, including its IPv6 address. A dual-stack tracker verifies
the IPv6 route against B's key and stores both under one identity. It can now return B's
IPv6 address to an IPv6 caller without a second crawl. A separate verification exchange
with B may still be needed.

Use one stats schema throughout the upgraded network (D-010).
Filter unsupported families at ingestion, including restored addresses, bootstrap seeds
and incoming cards. Keep per-route health and preserve a verified sibling on timeout,
key mismatch or refresh of the other route. A single failed probe does not disable an
entire family. Do not publish an unverified alternate or create a second server for it.

### Shared stats format for 101 and 102

Keep 101 for one-way queries, including startup before local file lists are ready.
Use UDP 102 for mutual discovery when the requester can send its own stats. Both operations
use the same [server stats card](Myster%20Bidirectional%20Server%20Stats%20Protocol.md)
wherever stats are present. Preserve the distinct request formats.

| Operation | Request | Reply |
|---|---|---|
| TCP section 101 | Section selection only | Stats card |
| UDP transaction 101 | Empty payload | Stats card |
| UDP transaction 102 | Stats card | Stats card |

Use a common MessagePak encoder and validator. Preserve caller-specific file visibility.
When the responder's file lists are unavailable, return the same minimal card for all three
operations. Omit unavailable file counts. Preserve the existing optional identity and
descriptive fields.

Each card describes the sender's own server. Full and minimal cards use the same fields
with the same meaning in either direction.

| Field | MessagePak wire type | Represents | Meaning for the sender |
|---|---|---|---|
| `/Port` | `int` | Listening port | The port my Myster server listens on. |
| `/Destination` | `String` | `MysterAddress` | The IP address and port I'm sending this card to. |
| `/publicAddresses` | `String[]` | `MysterAddress[]` | The public addresses I think peers can use to reach my Myster server. I include both IPv4 and IPv6 when known and send `[]` if I know none. |

Each address string represents one numeric IP and port using the D-002 syntax, for example
`"203.0.113.8:8000"` or `"[2001:db8::8]:8000"`. Use MessagePak's `putString` for
`/Destination` and `putStringArray` for `/publicAddresses`. Parse each string as a
`MysterAddress` on receipt. Bound the size of `/publicAddresses` and validate the fields
before changing tracker state. Receive `/Destination` and `/publicAddresses`
independently. If omitted, skip the destination observation or use an empty hint
list respectively. Reject mistyped, malformed or oversized address fields.
An omitted `/Port` means 6669 in both requests and replies. If the supplied port is
mistyped or outside 1–65535, reject a 102 request and use 6669 for a 101 or 102 reply.
Keep the observed peer route and configured port available for ordinary discovery.
No legacy decoder, capability negotiation or retry of a failed 102 as 101 is required.

For example, A listens on 6669 and knows no public address yet. B listens on 8000
and its router forwards TCP and UDP port 8000 to port 8000 on B. A sends a UDP 102 request to
`203.0.113.8:8000`. B receives the packet from `198.51.100.4:53124`. The documentation
addresses here stand in for public IPs. The public address filter excludes the literal
example addresses.

| Card | `/Port` | `/Destination` | `/publicAddresses` |
|---|---|---|---|
| A → B request | `6669` | `"203.0.113.8:8000"` | `[]` |
| B → A reply | `8000` | `"198.51.100.4:53124"` | `["203.0.113.8:8000"]` |

B replies to A on port 53124. For a new connection to A, B tries the observed IP
at A's advertised port 6669. A learns how its outbound traffic appears to B.

For a 102 request, use the resolved target in `MysterDatagramImpl` before encoding and
encryption. For UDP replies, use `transaction.getAddress()` before substituting the
advertised port. For TCP replies use the socket's remote IP and port, since the connection
context may carry a default Myster port. A TCP client's source port can be ephemeral too.
Compute `/Destination` for every card and keep it out of cached data shared across peers.

**Public address filter.** Only ordinary public unicast addresses qualify. Normalize
IPv4-mapped IPv6 addresses to IPv4 before checking the address. Exclude all multicast
groups at every scope, covering [IPv4 `224.0.0.0/4`](https://www.rfc-editor.org/rfc/rfc5771.html)
and [IPv6 `ff00::/8`](https://www.rfc-editor.org/rfc/rfc4291.html#section-2.7).
Also exclude scoped addresses, IPv4 broadcast, reserved space and the special-purpose ranges in the IANA
[IPv4](https://www.iana.org/assignments/iana-ipv4-special-registry/) and
[IPv6](https://www.iana.org/assignments/iana-ipv6-special-registry/) registries. This
covers private IPv4, IPv6 unique-local, link-local, loopback, unspecified, carrier-grade
NAT shared space (`100.64.0.0/10`), documentation and benchmarking addresses.

**Learning our own routes.** Send the actual `/Destination` even on a LAN. Apply the
public address filter to the reported address and to UPnP results before recording an
observation. If the address fails the filter, skip that observation. Continue processing
the rest of the card and keep valid LAN routes available for local use.

Keep a bounded, expiring local record of public observations by address, port, direction,
network and reporting peer. Distinguish repeated reports by one peer from independent
observations. Prefer a current public UPnP mapping or a corroborated inbound
destination over a reply-only source mapping. Pair each observed public IP with the
configured service port for advertisement. Never assume an ephemeral UDP port accepts new sessions.
Discard stale hints on interface, mapping or port changes. An IPv4 exchange alone cannot
discover an unknown IPv6 address. It can carry an IPv6 candidate already learned elsewhere.

**Sharing our own routes.** Apply the same filter to our own addresses before including
them in `/publicAddresses`. Avoid exposing unrelated interfaces or rotating privacy
addresses. Never copy a peer's claim directly into
our next advertisement. If no useful candidate exists, continue with the observed source
and configured port as today.

**Verifying a peer.** Filter each received `/publicAddresses` entry before probing it.
Skip excluded entries and keep eligible ones as hints. Keep anonymous peers on
the existing path. Submit each eligible address from an authenticated card through
`suggestAddress` with the same key. A reply can introduce more addresses. The pool
checks the dead-address cache, suppresses repeat suggestions for a minute and shares
in-flight checks. Reuse the pool's TCP ping and expected-key UDP stats exchange. Confirm the same identity at the candidate before sharing
it through Top Ten or 3DNS. An IPv4-only intermediary cannot verify an IPv6 candidate.
Do not let one failed alternate displace a working address.

**Port correction.** Keep one configured service port for LAN and internet access.
Router forwarding must preserve that port for TCP and UDP. Separate external port
configuration is outside the IPv6 project. Each check uses the supplied IP and port.
A LAN discovery reply from 6669 advertising 8000 records that IP on 8000 without
an immediate retry. Verify it on 8000 before sharing it. During a 102 exchange, combine the observed sender IP
with its advertised service port. Skip individual `/publicAddresses` entries whose
port disagrees with `/Port`. Preserve healthy siblings when a verification fails.

Test one decoder against TCP 101, UDP 101 and both UDP 102 cards over IPv4 and IPv6.
Check the MessagePak fields before parsing addresses. Each sender's `/Destination` must
be a `String` for its actual target and `/publicAddresses` a `String[]` of its own addresses.
Round-trip empty, IPv4-only, IPv6-only and mixed arrays.
Test each excluded address class, including IPv4-mapped forms such as `::ffff:127.0.0.1`.
Use the [mDNS groups](https://www.rfc-editor.org/rfc/rfc6762.html#section-3) `224.0.0.251`
and `ff02::fb` in both `/Destination` and `/publicAddresses`. Verify that neither group
is learned, advertised or probed as a peer. mDNS must still use both groups for discovery
when both families are available.
Repeated reports and UPnP results must never add excluded addresses to public observations
or advertisements. Verify that LAN discovery still works and a mixed `/publicAddresses`
array triggers verification only for eligible entries. Include positive cases for both families.
Check minimal replies, omitted and malformed address fields, conflicting observations,
outbound-only UDP mappings, same-port forwarding, LAN discovery on 6669, port changes and a
dual-stack peer verifying and sharing an IPv6 alternate learned over IPv4 in one crawl.

## Discovery

**Internet.** Tracker.LAST_RESORT currently contains only `myster.ddnsgeek.com`. The resolver
used for P2 returned no AAAA answer on 2026-12-19. Verify DNS and inbound TCP and UDP
service with the seed operator.
Provision a reachable dual-stack onramp or separate family seeds before release. After first
contact, learn alternate addresses through stats. Use controlled A-only, AAAA-only and
mixed fixtures, then verify the shipped seed from an independent IPv6-only network. No cached
peers or manual entry in that test. When offline, keep local browsing and retries available.

**LAN.** ServerUtils.isLanAddress tests IPv4 prefixes without checking family. Both mDNS and
ServerUtils.massPing consume findMyLanAddress(). Split their inputs before enabling IPv6
for mDNS because massPing varies the fourth byte of every address it receives. NetUtils uses
different predicates. Separate classification, interface selection, publication and transaction
reply matching. Treat IPv6 unique-local addresses as private, link-local as scoped and global
unicast as potentially public. Keep IPv4 subnet ping strictly IPv4. Never enumerate an IPv6
subnet. Do not widen TransactionManager's LAN exception by changing a shared predicate.

A Linux probe started JmDNS 3.6.5 on one IPv6 link-local interface. P5 still needs to
verify announcements and discovery between two hosts, including Wi-Fi.
Bind JmDNS on eligible up, multicast-capable local interfaces, including IPv6-only links.
Keep the existing service type and actual port. MysterMdnsDiscovery currently selects the first
record and concatenates address and port. Construct typed addresses for every usable record,
derive scope from the receiving interface and track service/interface/address sets. Expire only
withdrawn routes. Refresh on interface or port change and close listeners on shutdown.
A local JDK 26 check of the current `MysterAddress` found that `fe80::1` at port 6669
with scope IDs 1 and 2 collapses to one `HashSet` entry. P5 must retain both entries and
remove only the affected route when one link disappears.
If JmDNS cannot announce and browse over IPv6, replace
the backend behind the existing announcer/discovery boundary. Keep manual connections usable
when multicast fails.

### Wi-Fi tests

The existing IPv4 mass ping covers Wi-Fi networks where mDNS traffic fails to reach
peers. Keep it independent of mDNS in IPv4-only and dual-stack modes. A successful
JmDNS startup cannot tell us whether the access point forwards its packets.

Test the reported ASUS setup early in P5. With internet access disconnected, compare
wired-to-wired, Wi-Fi-to-wired and Wi-Fi-to-Wi-Fi traffic in both directions. First check
direct Myster connections over each available family. Then reset the profiles and observe
which discovery path first finds the peer. Check mDNS queries and announcements at both
ends, since an IPv4 ping success can hide a multicast failure.

- If direct connections fail too, check client isolation and local firewalls first.
- If mDNS fails but unicast works, verify IPv4 mass ping still discovers peers on the
  same IPv4 /24. On dual-stack hosts also check whether IPv6 mDNS works independently.
- On IPv6-only Wi-Fi with mDNS blocked, test reconnection to a known peer separately.
  Automatic discovery from empty profiles remains an open gap without another way to
  learn a peer address. Manual entry and cached peers cannot satisfy this release check.

## Search and transfer

Feed locally discovered peers directly into the tracker and search queues. Start LAN
searches and transfers without waiting for public bootstrap or DNS. On restart, use
local discovery to reconnect to verified sources even when public seeds are unreachable.

ServerSearch, MysterSearch and AsyncNetworkCrawler should share one crawl across families.
Use stats to learn alternate addresses for retries. Deduplicate visible servers by verified CID
while preserving alternate addresses.
Track anonymous peers by address until verified. Isolate bad responses and keep cancellation
and empty-result behavior. Maintain one client window per identity.

For downloads, use the other verified route on connection failure and retain progress through
[existing source reconnect](Download%20Source%20Reconnect.md). Reuse address and CID
deduplication, hash checks and cancellation. Test partial headers, bookmarks, server lists and
restored windows after restart, especially a server reachable only on the other family.

## Delivery order and release checks

Each slug names a proposed pair under `docs/plans/<slug>.md` and
`docs/impl_summary/<slug>.md`. Links mark available plans and results. No project has shipped.

| Project | Depends on | Independently checkable result |
|---|---|---|
| P1 [Address parsing and formatting](../plans/ipv6-endpoints.md) · [Results](../impl_summary/ipv6-endpoints.md) | None | Implemented. Automated checks cover canonical text, key equality, header copy, saved addresses, partial file restoration and DNS outside the EDT. Live network checks remain in P2–P7. |
| P2 [Peer exchange](../plans/ipv6-peer-exchange.md) · [Results](../impl_summary/ipv6-peer-exchange.md) | P1 | Implemented. Controlled peers passed all four bootstrap cases, shared stats and discovery selection. 156 focused tests passed with IPv4 forced and again with IPv6 preferred. Live multi-host bootstrap, path failure and router forwarding remain open. |
| P3 [IPv6 transports](../plans/ipv6-transports.md) | P1–P2 | Run the shared wildcard tests from [Connections](#connections). Verify IPv4-only, IPv6-only and dual-stack ping, stats, TLS browse and direct transfer at 6669 and a changed port, including restart and failed rebind. Preserve existing IPv4 UPnP behavior. |
| P4 ipv6-bootstrap-search | P2–P3 | Verify the [post-bootstrap tracker matrix](#what-success-looks-like) from one crawl. Test one family timing out in each direction, wrong keys, cancellation and a DNS name with multiple answers. |
| P5 ipv6-lan | P2–P3, can overlap P4 | Two LAN machines discover each other, withdraw and rejoin in all three modes. Include scoped IPv6 links, dual-stack deduplication and the [Wi-Fi tests](#wi-fi-tests). |
| P7 ipv6-gateway-control | P2–P3, can overlap P4 and P5 | Select and validate the [gateway control](#gateway-control) implementation. Prove independent IPv4 mappings and IPv6 pinholes for TCP and UDP from outside the LAN, including renewal, recovery and cleanup. |
| P6 ipv6-transfer-release | P4, P5 and P7 | Run the [full scenario](#what-success-looks-like) in all three modes, including interrupted multi-source transfers. Repeat external inbound checks and exercise both 101 and 102 across upgraded peers. Verify no duplicate results or leaked listeners. |

Use deterministic unit fixtures first, then actual network interfaces on Linux, macOS and Windows.
Record OS, JDK, network mode, client/server builds, advertised and connected addresses and file
hashes. A skipped IPv6 test or a loopback-only run cannot establish release readiness.

### D-003 wire format checks

[TestTopTenProtocol](../../src/test/java/com/myster/transaction/TestTopTenProtocol.java)
exercises both handlers and readers with one address per server. Section and transaction 10
preserve mixed lists, including an IPv4 entry following IPv6. Each UTF-8 string has a
two-byte length. Both readers also preserve a supplied `[2001:db8::1]:7000` entry.
The P1 tests compare both replies with exact address strings and parse every entry back
to the original numeric address and port through `createMysterAddress`.

[TestFindClosestDatagramProtocol](../../src/test/java/com/myster/transaction/TestFindClosestDatagramProtocol.java)
verifies an IPv4 request can receive an IPv6 exact candidate with port 7000 alongside
an IPv4 neighbor. MessagePak keeps `/ip` as raw text and `/port` as an integer.
The 3DNS reader constructs the address directly.

[P2 tests](../impl_summary/ipv6-peer-exchange.md) cover family preference, identical TCP/UDP
Top Ten payloads, exact and neighboring 3DNS results and local filtering. Controlled
exchanges cover one initial contact from either family. P4 still needs a live crawl.

### D-005 integration results

On Linux with OpenJDK 26, [TestOperator](../../src/test/java/com/myster/net/server/TestOperator.java)
and [TestAsyncDatagramSocket](../../src/test/java/com/general/net/TestAsyncDatagramSocket.java)
passed all 10 tests. Each new test exchanged payloads on both loopback families without rebinding.
With `-Djava.net.preferIPv4Stack=true`, eight tests passed and the two dual-stack tests skipped.
These tests isolate transport binding from application request handling.

The second concurrent TCP ping previously timed out even with IPv4 forced. With zero core
workers and an unbounded queue, ServerFacade queued a second session behind the first.
A fixed pool of up to 120 virtual-thread workers restored concurrency without changing bindings.
[TestServerFacadePortChange](../../src/test/java/com/myster/net/server/TestServerFacadePortChange.java)
now verifies that IPv4 and IPv6 clients on the original port stay responsive while new clients
ping the replacement port and that shutdown closes all four connections. The original single-family
case also passes with IPv4 forced. Bounding the queue of waiting sockets remains separate work.

## Convergence review

- **Resolved architecture.** D-001 through D-011 cover scope, addresses, transport, selection,
  Top Ten parity, shared stats for 101 and 102 and independent gateway control.
  P1 implements the unscoped address contract. P2 implements peer exchange. Prefer current sockets, tracker, framing and mDNS service over new
  infrastructure. Coordinate the protocol upgrade across the network, including the onramp.
- **Blockers.** Public IPv6 bootstrap is a release dependency.
  Check DNS and service ownership before P4.
- **Assumptions.** P7 must verify IPv6-only gateway discovery, control from the selected
  global address and inbound TCP/UDP on real hardware. Record missing gateway features
  separately from application failures. Extend wildcard validation across supported desktops in P3 and verify
  IPv6 multicast in the early P5 probe. Test single-stack discovery and propagation with
  a dual-stack seed before relying on that policy for P4.
- **Gaps.** Local wildcard traffic and concurrent TCP port changes have been verified on Linux.
  P5 needs a discovery path for an isolated IPv6-only LAN if Wi-Fi blocks mDNS but allows
  direct connections. Verify the ASUS behavior before choosing a fallback.
  All Must Haves still need end-to-end verification. The riskiest integration cases
  are cold start, scoped resume and learning both address families from one crawl.
- **Scope and dependencies.** P7 isolates gateway selection and implementation from P3.
  WaifUPnP 1.0 lacks IPv6 firewall control. P7 evaluates alternatives against P3's
  listener lifecycle. P4 and P5 can proceed independently. P6 requires all three.
- **Deferred.** Host firewall configuration and cross-family translation remain outside scope.
- **Outcome.** P3 can proceed. Epic convergence remains blocked by the P5 discovery gap.
  P6 must repeat inbound checks alongside full workflows.

[P2](../plans/ipv6-peer-exchange.md) applies D-003 and D-007 through D-010.
Verify port correction and both stats operations before deploying the upgrade.
