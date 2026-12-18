# Myster Bidirectional Server Stats Protocol

## Purpose

The Myster bidirectional server-stats protocol is UDP transaction `102`. A requester sends
its local server stats and receives the responder's server stats in the same
transaction. The requester's advertised Myster port is used instead of its UDP
source port, which may be ephemeral or rewritten by NAT.

TCP section `101` and UDP transaction `101` remain one-way requests. They let a
client retrieve stats without supplying its own card. Normal pool refresh uses
`102` without retrying a failed exchange as `101`.

## Planned shared card for 101 and 102

The [coordinated IPv6 upgrade](ipv6.md#shared-stats-format-for-101-and-102) uses one
MessagePak schema for TCP and UDP `101` replies and both cards in UDP `102`. The
request for `101` still carries no card. All replies use the same minimal form while
file lists initialize. Earlier protocol versions are outside the upgrade requirements.

The requester and responder each describe their own server using the same fields.
Every full or minimal card requires all three address fields.

| Field | MessagePak wire type | Meaning |
|---|---|---|
| `/Port` | `int` | The sender's Myster listening port. |
| `/Destination` | `String` | The IP address and port the sender is sending this card to. |
| `/publicAddresses` | `String[]` | The public addresses the sender believes peers can use to reach its own server. |

Each string represents one `MysterAddress`, for example `"[2001:db8::8]:8000"`.
Always send the actual `/Destination`, including on a LAN. Exclude LAN addresses,
multicast groups and other special-purpose addresses from public observations and
`/publicAddresses` in both directions. Skip ineligible addresses individually and
process the rest of the card.
Include both IPv4 and IPv6 in `/publicAddresses` when known. Send `[]` when none are
known. Trackers verify each supported address before publishing it under the sender's CID.

## Current transaction 102 wire contract

The request and successful response each contain one length-prefixed
MessagePak using the `ServerStats` field paths. `/Port` is required and must be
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
minimal response containing `/Port` plus available `/Identity` and
`/ServerName` and `/ServerDescription`. A malformed payload, invalid port, or malformed encoded identity
rejects the request without suggesting an address to the pool.

## Address and CID discovery

The responder combines the observed UDP source IP with the advertised `/Port`.
When `/Identity` is present, it derives the corresponding `ServerCid` and hands
the corrected address and `PublicKeyIdentity` to the address/identity overload
of `MysterServerPool.suggestAddress(...)`. An anonymous card uses the existing
address-only operation.

The pair is a discovery hint, not trusted pool state. `MysterServerPoolImpl`
performs a callback transaction `102` using
`ParamBuilder.withExpectedServerPublicKey(...)`. The request is encrypted to
the advertised key, and the returned `/Identity` must match that key byte for
byte before existing server creation/update and listener behavior runs.

`IdentityTracker` currently stores one identity per exact `MysterAddress`.
Adding a different CID at the same IP/port removes the previous association;
its `getIdentity(address)` API is singular and the pool's in-flight refreshes
are also keyed only by address. The bidirectional-stats path now carries an explicit
address/CID pair through verification, but simultaneous retention of multiple
CIDs at one exact socket address requires a separate tracker API/data-model
change.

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

- Reject a request whose `/Port` is missing, mistyped, or outside 1–65535.
- Use port 6669 when a decoded stats reply has a missing, mistyped, or out-of-range
  `/Port`.
- Malformed MessagePak or encoded identity: reject the request.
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
