# IPv6 compatibility decisions

Companion to the [IPv6 design](ipv6.md). References are to the user's scope in that design.
There is no separately baselined requirements document. Technical choices are author decisions unless indicated.

## D-001 · Reachability and interoperability · Resolved

The user classified all [release requirements](ipv6.md#what-success-looks-like) as Must Haves.
Run the full client and server workflows in IPv4-only, IPv6-only and dual-stack modes,
including discovery, search and downloads. Automatic LAN discovery and LAN operation
must work independently of internet bootstrap. The user subsequently removed the
requirement to support earlier protocol versions (D-010). IPv4-only operation remains
required. Communication between isolated families still needs a shared route or translator.
Building a relay is outside the proposed work.

## D-002 · Address text · Resolved

Use `MysterAddress` throughout the application for a resolved IP address and port.
Pass it directly between modules. Convert to and from text at the point of input or output.

Parse domain names, IPv4 and IPv6 literals without a DNS lookup. Accept `example.com` and
`example.com:7000` even when the name resolves only to IPv6. Parse the port before resolution
and preserve it for every result. Only IPv6 literals need brackets to specify a port.
Bare IPv6 uses the default port. Splitting on the last colon silently changes valid addresses.
Never guess a port when recovering old ambiguous IPv6 text. Use existing identity recovery
when available.

Give each resolved `MysterAddress` one canonical `toString()` value. Use
[RFC 5952 §4](https://www.rfc-editor.org/rfc/rfc5952.html#section-4) for IPv6, preserve
IPv4 spelling and omit port 6669. Use brackets when an IPv6 port is shown. The header
always shows the port. 3DNS keeps the canonical IP and integer port in separate fields.
Base `equals()` and `hashCode()` on the normalized address and port, with the link-local
scope rule in D-004. Equivalent input spellings must work interchangeably as map keys.

## D-003 · One address per server in discovery replies · Resolved

The user chose one address per server in Top Ten and 3DNS. When both families have a
usable address, prefer the family the client used for this request. If only one family
is available, return it even when the request arrived over the other family. Omit servers
with no eligible address. A server occupies one slot. Normalize IPv4-mapped addresses first.

This keeps existing reply formats and lets single-family servers propagate across a
dual-stack network. The recipient skips unsupported families locally. Server stats (D-009)
supply alternate routes. This replaces the proposed family selector and grouped replies.
The [wire format checks](ipv6.md#d-003-wire-format-checks) confirm the existing formats
can carry these addresses. Text parsing and family selection remain separate changes.

## D-004 · Scope and identity · Resolved

For LAN discovery, include the local interface index in both `MysterAddress.equals()`
and `hashCode()` for IPv6 link-local addresses. A byte-only comparison can merge different
machines on two links. Keep scope local and ephemeral. Persist stable identity
and rediscover the address after restart. Keep public-key verification authoritative across
families. A LAN classification is neither authorization nor a reason to weaken reply matching.
Keep IPv4 mass ping active alongside mDNS. The user added it because Wi-Fi can suppress
discovery traffic even when direct connections work. IPv6 multicast forwarding on the
ASUS network remains unverified. See the [Wi-Fi tests](ipv6.md#wi-fi-tests).

## D-005 · Keep wildcard bindings · Resolved

The user chose to keep the existing main-port bindings. Use one wildcard ServerSocketChannel
in Operator and one wildcard DatagramChannel per UDP port in AsyncDatagramSocket. Preserve
the separate LAN discovery bindings used when the main port changes.

An isolated Linux/OpenJDK 26 probe exchanged TCP and UDP payloads over both loopback families
with one wildcard per transport. A second IPv4 TCP wildcard on the same port failed with
“Address already in use”. Cover both families with integration tests against Myster itself.
Revisit separate listeners only if a supported configuration reproduces a problem with the
shared binding. Keep protocol dispatch, TLS identity and same-port IPv4 UPnP policy unchanged. D-011 adds IPv6 gateway control.

## D-006 · Candidate selection · Resolved

For search and transfers, keep health per address under one verified server identity.
Choosing only the first DNS result strands clients with a broken route. Resolve once per attempt
off the EDT, interleave families and try alternatives within the operation deadline. Race only
connection establishment or read-only probes. Never blindly replay a message or transfer request.

## D-007 · Top Ten parity · Resolved

UDP established the one-address-per-server rule. Both transports now use
`TopTenReply` for D-003 family preference, private-type access and list encoding.
Identical inputs produce the same ordered results, including empty replies. Transport framing remains separate.

## D-008 · Server stats `/Destination` · Resolved

The sender writes the target `MysterAddress` to `/Destination` as a MessagePak `String`.
This covers 102 requests and replies, plus TCP and UDP 101 replies under D-010, including
minimal replies. The 102 request can reveal the public IP used to contact the server.
A reply reports the client's source IP and port. The port may be ephemeral.
Neither observation establishes the sender's listening port.
Always send the actual `/Destination`. Before recording an observation, the receiver
filters out LAN addresses, multicast groups at every scope and other special-purpose
addresses. It continues processing the rest of the card and preserves valid LAN routes.
See the [shared stats format](ipv6.md#shared-stats-format-for-101-and-102).

## D-009 · Learn all supported addresses through server stats · Resolved

The sender writes `/publicAddresses` as a MessagePak `String[]`. Each string represents
one `MysterAddress` where the sender believes peers can reach its own server.
Include both IPv4 and IPv6 when known, regardless of which family carried the exchange.
Apply D-008's public address filter to UPnP results and to each `/publicAddresses` entry
on send and receipt. Send `[]` when none qualify. After bootstrap,
a dual-stack tracker should know both verified routes for one CID when available.
Single-stack trackers keep only their supported family. No second crawl is needed.

Myster has one configured service port. LAN discovery and internet card exchange use
`/Port` to tell peers which port to contact. TCP and UDP forwarding must preserve it.
Separate internal and external ports are out of scope. Every `/publicAddresses` entry
uses that same port. Keep the actual target port in `/Destination` even when it differs.
Verify new routes before publication. Preserve the working route if a peer has no hints
or verification fails.

## D-010 · Coordinated upgrade and one stats schema · Resolved

The user controls the deployed peers and can upgrade them together. This supersedes the
earlier mixed-version requirement. Preserve IPv4 operation and local data. Keep TCP and
UDP 101 as one-way queries that work without a requester card. Use the same MessagePak
card for their replies and for both directions of UDP 102. Select 101 at startup when
the requester cannot yet supply stats. A failed 102 does not trigger a downgrade.

Every card describes the sender's server. Send `/Destination` and `/publicAddresses`
in both directions, including minimal replies while file lists initialize. As clarified
by the user, address information is optional on receipt. Skip absent observations and
hints while retaining validation of supplied addresses and the direct route. A LAN-only
server can answer either query with an empty `/publicAddresses` array.
An omitted `/Port` means 6669 in either direction. If a supplied port is mistyped or
outside 1–65535, reject a 102 request and use 6669 for a 101 or 102 reply.

## D-011 · Automatic inbound gateway access · Resolved

The user requires independent TCP and UDP setup for both families on the configured
service port, including maintenance across changes. This revises the earlier exclusion
of automatic IPv6 firewall configuration and supports D-001 and D-009. See
[P7 gateway control](ipv6.md#gateway-control) and the [delivery order](ipv6.md#delivery-order-and-release-checks).

Keep IPv4 same-port forwarding and add leased IPv6 firewall pinholes. Router support
and permission are environmental prerequisites. Never rely on IPv4 discovery to
configure IPv6. A manual rule is a fallback when automatic setup is unavailable.
Keep gateway-derived hints separate by family and verify candidates through P2 as usual.

The user requested a separate project for the gateway work. P7 depends on P3's
listener lifecycle and must pass before P6 release checks. P3 keeps the existing
IPv4 integration. WaifUPnP 1.0 discovers gateways only over IPv4, has no IPv6
pinhole API and cannot confirm a mapping's target with its isMapped check.

Library selection remains open for P7. Evaluate a maintained dual-stack library
first, then a licensed extension or a dedicated client if necessary. No new
dependency or removal of WaifUPnP is assumed. PCP remains outside the initial
UPnP scope.
