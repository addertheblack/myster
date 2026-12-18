# P1 · IPv6 address parsing and formatting

[Plan](../plans/ipv6-endpoints.md) · [IPv6 design](../design/ipv6.md#addresses) ·
[Decisions D-002 and D-004](../design/ipv6-decisions.md#d-002--address-text--resolved)

Myster accepts equivalent unscoped IPv6 spellings and writes one canonical address
string for each IP and port. The parser, picker, client header, tracker preferences
and partial downloads now agree on the numeric value. Network discovery and transfers
across all three network modes remain release work.

## Implementation

| Area | Changed files | Result |
|---|---|---|
| Address text and values | `MysterAddressStringParser.java`, `UnresolvedMysterAddress.java`, `MysterAddress.java`, `ServerAddressCandidate.java` | Parsing and formatting are static. The parsed value holds the host and port and defers DNS. Mapped IPv4 uses the same key as native IPv4. |
| Client | `ClientWindow.java`, `FileListerThread.java` | The copyable header shows the port. Listing passes the resolved address directly and keeps the expected public key. |
| Download rows | `DownloadInfoPanel.java`, `DownloadMCListItem.java` | Browse and Message use the original event address. A missing address displays `?` and skips those actions. |
| Tracker and search | `MysterServerImplementation.java`, `MysterServerPoolImpl.java`, `IPQueue.java` | Parse saved entries once, preserve usable siblings and ignore wildcards during restoration, pool lookup and crawling. |
| Hostname lookup | `AddMysterServerMenuAction.java`, `MessageWindow.java`, `MysterSearch.java` | Resolve typed hostnames in the background. File search converts Top Ten replies to addresses on a worker before updating the queue and tracker on the EDT. |

`getIP()` gives the numeric IP alone. `toString()` omits port 6669 and
`toStringWithPort()` always shows it. Thus `2001:db8::1:7000` is a complete IPv6
literal at port 6669. `[2001:db8::1]:7000` has a different IP and port. Old ambiguous
strings cannot reliably reveal a former custom port. No profile migration or wire
schema change was made.

## Review and scope

The [initial inventory](../plans/ipv6-endpoints.md#address-conversion-review) counted
18 direct factory references. P1 removed three UI conversions and combined two tracker
readers. The same search now finds 13 calls and one method reference across 13 files.
This count covers production Java references to the factory. Indirect callers and text
writers require separate inspection.

P1 brought forward wildcard checks in the pool and the search queue because each
can accept a peer independently. The review also caught overlong IPv6 groups accepted
by JDK 26, irrelevant scope IDs on global addresses and a saved first token that could
hide later usable addresses. Regression tests cover all four cases.

Updated the address, picker, tracker, listing and download row Javadoc, the
[network conventions](../conventions/myster-coding-conventions.md#network-addresses),
[client header guidance](../conventions/myster-important-patterns.md), plan, parent
design and [TODO](../../TODO.txt). The decisions remain unchanged.

Numeric input can be converted on Swing's event thread. The resolver throws
`UnknownHostException` before a hostname lookup on that thread. Message rejects
typed wildcards and ignores a pending lookup when the window closes.

## Verification

Linux, JDK 26.0.2.1 and Maven 3.9.11. The initial sandbox run blocked sockets and
profile writes. The full rerun used local socket access and a temporary home.

| Run | Result |
|---|---|
| Headless Maven suite after the Top Ten worker update | 1,105 passed. The desktop-only `TestSearchThumbnailGui` was skipped. |
| Focused parser, lookup and Swing tests with `-Djava.net.preferIPv4Stack=true` | 59 passed |
| Focused parser, lookup and Swing tests with `-Djava.net.preferIPv6Addresses=true` | 59 passed |

The three smoke scenarios ran as automated tests with fixtures. They cover map lookup,
header copy into the picker and mixed tracker restoration. The following test classes
were added or extended.

- `TestMysterAddressStringParser` and `TestMysterAddress` check accepted and invalid inputs, exact
  output, equality and hashing. Generated cases cover all 256 placements of zero
  groups at two ports, with a sample of nonzero values. EDT tests distinguish
  numeric input and local parsing from a hostname lookup.
- `TestServerAddressCandidate`, `TestServerLookupCandidate` and `TestServerLookup`
  cover delayed lookup, names, ports, search text and CID precedence.
- `TestAddMysterServerMenuAction` and `TestMessageWindowAddress` cover hostname entry
  from Swing, including wildcard rejection and preserving a selected message recipient.
  `TestMysterSearch` covers mixed Top Ten replies, EDT delivery and cancellation.
- `TestClientWindow`, `TestFileListerThread` and `TestDownloadInfoPanel` exercise
  Swing actions, restoration and the original address and key using test doubles.
- `TestMysterServerImplementation`, `TestMysterServerPoolImpl`, `TestIPQueue` and
  `TestMSPartialFile` cover saved peers, mixed address lists, queue keys and reopening
  real partial files in a temporary directory.
- `TestTopTenProtocol` and `TestFindClosestDatagramProtocol` check exact wire strings
  and decoding through Top Ten and 3DNS.

## Follow-up

- Text input requires ports 1–65535. The typed constructor retains its previous
  behavior for zero and negative values at the owner's request.
- P2 must test multi-address server selection, publication filters and both stats
  operations. P3 covers self links and live transports.
- P4 covers multiple DNS answers and retry behavior. P5 adds link-local scope to
  address keys and LAN discovery.
- JVM address preferences exercise the text and application paths. Live IPv6-only,
  IPv4-only and dual-stack discovery, search and transfers still need the epic's
  multi-machine checks.
