# Myster Bidirectional Server Stats Protocol

## Purpose

The Myster bidirectional server-stats protocol is UDP transaction `102`. A requester sends
its local server stats and receives the responder's server stats in the same
transaction. The requester's advertised Myster port is used instead of its UDP
source port, which may be ephemeral or rewritten by NAT.

TCP section `101` and UDP transaction `101` remain one-way requests. They let a
client retrieve stats without supplying its own card. Normal pool refresh uses
`102` without retrying a failed exchange as `101`.

## Shared card for 101 and 102

The [coordinated IPv6 upgrade](ipv6.md#shared-stats-format-for-101-and-102) uses one
MessagePak schema for TCP and UDP `101` replies and both cards in UDP `102`. The
request for `101` still carries no card. All replies use the same minimal form while
file lists initialize. Earlier protocol versions are outside the upgrade requirements.

The requester and responder each describe their own server using the same fields.
Myster sends `/Destination` and `/publicAddresses` on full and minimal cards.
Receivers accept either or both fields being absent. A missing destination supplies
no observation. An omitted public address list supplies no alternate routes.
The observed sender IP and advertised service port still identify the direct route.
An omitted `/Port` means 6669 in either direction.

| Field | MessagePak wire type | Meaning |
|---|---|---|
| `/Port` | `int` | The sender's Myster listening port, default 6669. |
| `/Destination` | `String` | The IP address and port the sender is sending this card to. |
| `/publicAddresses` | `String[]` | The public addresses the sender believes peers can use to reach its own server. |

Myster uses one service port on the LAN and externally. TCP and UDP forwarding
must preserve that port. A LAN discovery reply on 6669 advertises the main service
port in `/Port`. A 102 recipient uses the sender's observed IP and `/Port` to contact
its server. Each `/publicAddresses` entry uses that same service port. Skip an entry
with a conflicting port and continue processing the card.

Each string represents one `MysterAddress`, for example `"[2001:db8::8]:8000"`.
Always send the actual `/Destination`, including on a LAN. Exclude LAN addresses,
multicast groups and other special-purpose addresses from public observations and
`/publicAddresses` in both directions. Skip ineligible addresses individually and
process the rest of the card.
Include both IPv4 and IPv6 in `/publicAddresses` when known. Send `[]` when none are
known. Trackers verify each supported address before publishing it under the sender's CID.

`ServerStatsCard` owns the field paths, full and minimal builders, file-count visibility
and decoding. TCP and UDP clients return the decoded card to callers. The tracker and
direct connections use its address, identity, metadata and per-type counts. Each caller
checks the claimed identity against its authenticated peer before trusting it.

Both builders return a complete MessagePak for the specific recipient.
TCP and UDP responders use `ServerStatsCard.reply` to select the startup
fallback. The UDP 102 requester always uses the full builder. `ServerStats` handles
TCP section 101 only.

`ServerStatsCard` accepts up to eight public addresses and at most 64 characters per
address string. Decoding uses numeric IPs only. Reject supplied address fields with
invalid syntax, incorrect types or exceeded bounds.

Only authenticated reports feed `PublicAddressObservations`. A report must match the
transport family. Keep up to 64 reports for 30 minutes. Prefer a confirmed same-port
IPv4 UPnP mapping, then inbound destinations confirmed by distinct peers at different
source IPs. An observed temporary source port can supply an IP only. Advertise that
IP at the configured service port. Interface and port changes invalidate old reports.
Changing an IPv4 mapping leaves IPv6 observations intact.

## Transaction 102 wire contract

The request and successful response each contain one length-prefixed
MessagePak using the `ServerStatsCard` field paths. When present, `/Port` must be
within `1..65535`. `/Identity` contains the encoded RSA public key when an
identity is available. Name, description, version, uptime, speed, and file counts
are included when available. `/ServerDescription` is a string limited to 255
Unicode characters; an absent field is treated as an empty description.

The requester sends transaction `102` only after all locally shared file lists
are initialized. Before that point, `MysterDatagramImpl` selects
transaction `101`, which does not require a local card. If the transaction
`102` codec nevertheless encounters an uninitialized list, it reports an
illegal state rather than constructing a partial request.

A transaction `102` responder whose file lists are not initialized sends a
minimal response containing all three address fields and available identity,
name and description. A malformed payload, invalid port, or malformed encoded identity
rejects the request without suggesting an address to the pool.

## Address and CID discovery

The responder combines the observed UDP source IP with the advertised `/Port`.
When `/Identity` is present, it derives the corresponding `ServerCid` and hands
the corrected address and `PublicKeyIdentity` to the address/identity overload
of `MysterServerPool.suggestAddress(...)`. An anonymous card uses the existing
address-only operation.

The pool checks the suggested address with a TCP ping over TLS and a stats exchange
using the expected public key. The returned `/Identity` must match. On first contact the
TLS peer supplies the key. Each check contacts the exact IP and port supplied.
If the discovery listener advertises another service port, the pool records that
address without issuing a second stats request. It becomes eligible for referrals
when a later check verifies the identity at that port.

`IdentityTracker` retains one identity per exact `MysterAddress`. One identity may have
many addresses. The observed address and each additional address on an authenticated
card go through `suggestAddress` under the same key. The card decoder filters public
claims. The pool accepts supported LAN and public addresses, checks the dead-address
cache and remembers up to 512 address/key pairs for a 60-second suggestion cooldown.
The cooldown schedules no retries. Explicit resolution bypasses both caches.

A verified reply can supply further addresses. Known live addresses require no new
stats exchange and matching in-flight checks share one result. Only live, verified
addresses are eligible for referrals. Restored addresses need verification again.
See [P2 results](../impl_summary/ipv6-peer-exchange.md).

If the original card arrived through the encrypted datagram wrapper with a
verified caller CID, the handler also requires that CID to equal the CID
derived from the advertised `/Identity`. A signed caller therefore cannot
advertise a different identity.

## Registration and lifecycle

`Myster` registers transaction handlers `101` and `102` on the main server
port. `ServerFacade` tracks both with the other main-port protocols so dynamic
port changes move them together. The transaction encryption wrapper forwards
the inner `102` code and payload and encrypts the response without changing the
bidirectional server-stats codec.

When the main server uses a non-default port, the LAN discovery listener on
port `6669` also serves TCP section `101` and UDP transactions `101` and `102`.
Discovery stats advertise the configured main port rather than `6669`; the UDP
`102` handler uses the same requester-card validation and pool suggestion path
as the main-port handler. Other TCP application sections remain unavailable on
the discovery listener. During port changes, main-port UDP handlers move first,
then discovery handlers are reinstalled so migration cannot remove them.

## Failure behavior

- Reject a request with a mistyped or out-of-range `/Port` using `BadPacketException`.
- Use port 6669 when a decoded stats reply has a missing, mistyped, or out-of-range
  `/Port`.
- Reject requests and replies containing malformed MessagePak or invalid encoded RSA keys.
- Local requester file lists unavailable: select transaction `101` before send.
- Local responder file lists unavailable: return a valid minimal `102` response.
- Request serialization failure: complete the datagram future with an
  `IOException` and send no packet.
- Datagram request codecs declare checked `IOException`; `UncheckedIOException`
  is not part of the codec or wrapper contract.
- Unexpected runtime failures while inspecting or building local stats propagate;
  they are not converted into failed futures or fallback cards.
- Unsupported transaction `102` after it is sent: fail through the existing pool refresh/dead
  address path; do not retry `101`.
- Expected-key or returned-identity mismatch: do not onboard the hinted pair.
