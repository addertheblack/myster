# IPv6 address parsing and formatting

> **Related plan:** [P3 · IPv6 transports](./ipv6-transports.md) — required by: P3 passes typed addresses to local connections.

> **Related plan:** [P2 · IPv6 peer exchange](./ipv6-peer-exchange.md) — follow-up: uses canonical addresses in peer discovery and stats.

> **Related plan:** [Peer-to-Peer Connection Server Picker](./peer-to-peer-server-picker.md) — follow-up: extends the deliberately IPv4-only literal grammar while preserving name search and CID selection.

> **Related plan:** [Client Window Server Header](./client-window-server-header.md) — follow-up: shares the existing bracketed, explicit-port display with the address formatter.

> **Related plan:** [Myster resource links](./myster-resource-links.md) — follow-up: preserves the resolved address and expected server identity when browsing files.

P1 of [IPv6 compatibility](../design/ipv6.md), using the user-confirmed scope there and
[decisions D-001–D-004](../design/ipv6-decisions.md). No prior implementation dependency.
Implemented for unscoped addresses. See the [implementation summary](../impl_summary/ipv6-endpoints.md)
for the verification results and remaining work.

## Design section

### 1. Summary

`MysterAddress` is Myster's internal representation of an IP address and port. Modules
pass that value directly to one another. Convert between text and `MysterAddress` only
where Myster reads or writes text. Accept equivalent IPv6 spellings on input and write
one unambiguous, canonical string for each address and port.

### 2. Non-goals

No scoped LAN routes, DNS fallback, listener changes, public seed work, protocol extensions,
new storage schema or changes to server identity. Network reachability is tested in later projects.

### 3. Assumptions and open questions

No blocking decision. Keep 6669 as the default. Old unbracketed multi-colon text is a single
literal if valid. A former nondefault port cannot reliably be reconstructed from such a string.
Do not guess or rewrite saved data. Retain the current single-address DNS result in P1.

### 4. Proposed design

The rules below apply to every supported address. The examples illustrate those rules.
For quick verification see the [smoke tests](#smoke-tests). For the list of direct
factory references see the [source inventory](#address-conversion-review).

#### 4.1 Accepted input

`MysterAddress.createMysterAddress(String)` accepts valid expanded and compressed IPv6
literals, including upper or lower case, leading zeros, a single zero group written as
`::` and addresses with no zero groups. The parser accepts any legal choice of which zero
run to compress. The formatter chooses one spelling in §4.3.

Parse the host and port before resolving a name. An omitted port means 6669. An explicit
port is decimal 1–65535. Brackets identify the end of an IPv6 host with an explicit port.

**Example of equivalent inputs.** These five strings specify the same IPv6 address and port.

```text
2001:0DB8:0000:0000:0000:0000:0000:0001
2001:db8:0:0:0:0:0:1
2001:db8::1
[2001:DB8::0001]
[2001:db8::1]:6669
```

| Example input | Host to parse or resolve | Port |
|---|---|---|
| `2001:db8::1:7000` | `2001:db8::1:7000` (the entire literal) | 6669 |
| `[2001:db8::1]:7000` | `2001:db8::1` | 7000 |
| `[::ffff:192.0.2.4]:7000` | `::ffff:192.0.2.4` | 7000 |
| `192.0.2.4` or `192.0.2.4:6669` | `192.0.2.4` | 6669 |
| `Example.COM` or `Example.COM:6669` | `example.com` | 6669 |
| `Example.COM:7000` | `example.com` | 7000 |

#### 4.2 The value inside MysterAddress

Keep the existing two fields, `InetAddress fullAddress` and `int port`. Every spelling
in the first example produces the same 16 address bytes and the same integer port.

```text
fullAddress.getAddress()  20 01 0d b8 00 00 00 00 00 00 00 00 00 00 00 01
port                      6669
```

The position of `::`, letter case, brackets and leading zeros disappear during parsing.
A hostname that resolves to those bytes at the same port produces an equal value.
Apply the same normalization to parsed literals, DNS results and direct construction
from an `InetAddress`. IPv4-mapped IPv6 addresses use the equivalent four IPv4 bytes.

For unscoped addresses, `equals()` compares the normalized address bytes and port.
`hashCode()` uses the same two values. The existing `InetAddress` comparison and hash
already cover the bytes. Keep these fields stable for the life of a map key. Neither
operation formats text, compares hostnames or performs DNS. Two different ports on the
same IP are distinct keys. P5 adds the interface index for IPv6 link-local addresses
under D-004.

#### 4.3 Canonical string output

`MysterAddress.toString()` omits the default port. For any other port, append the
decimal port without leading zeros and enclose an IPv6 address in brackets. Write
IPv4 in dotted decimal.

Format the numeric IPv6 address using [RFC 5952 §4](https://www.rfc-editor.org/rfc/rfc5952.html#section-4).
Use lowercase hex and omit leading zeros in each group. Compress the longest run of
two or more zero groups with `::`, choosing the first run in a tie. A lone zero stays `0`.

**Output examples.** All five spellings in §4.1's first example produce the first row.

| Numeric IP | Port | Exact `toString()` |
|---|---|---|
| `2001:db8::1` | 6669 | `2001:db8::1` |
| `2001:db8::1` | 7000 | `[2001:db8::1]:7000` |
| `2001:db8::1:7000` | 6669 | `2001:db8::1:7000` |
| `192.0.2.4` | 6669 | `192.0.2.4` |
| `192.0.2.4` | 7000 | `192.0.2.4:7000` |

For every supported unscoped value `a`, parsing `a.toString()` must recover an equal
value with the same hash code. For any two such values `a` and `b`, `a.equals(b)`
must hold exactly when `a.toString().equals(b.toString())`. These are tests of the
encoding. The implementation of equality uses §4.2.

Some formats need a different view of the same value. For example, `getIP()` supplies
just the numeric IP for 3DNS `/ip`, which has a separate `/port`. The copyable client
header always shows the port, including `[2001:db8::1]:6669`. Pasting it recovers the
same value.

### 5. Architecture connections

Follow the [network address convention](../conventions/myster-coding-conventions.md#network-addresses).
The rule applies to every module. The callers named below illustrate how it applies.

- **Reading text.** Use `MysterAddress.createMysterAddress(text)` for a complete
  address string. Numeric input needs no DNS. Resolve hostnames off the EDT.
- **Receiving a numeric address.** When a socket or discovery API supplies an
  `InetAddress` and port, construct `MysterAddress` directly.
- **Passing an address.** Reuse the existing `MysterAddress` in method arguments,
  events, return values and address-based map keys.
- **Writing text.** Use `MysterAddress.toString()` for a complete address string. Use
  the shared explicit-port or IP-only views from §4.3 when the display or protocol
  calls for them.

`MysterAddressStringParser` implements the shared syntax and returns an
`UnresolvedMysterAddress` with a numeric IP or hostname and a port. The picker uses
the parser before resolution. A pending hostname lookup can use a lowercase name and
port as its key. The existing delayed background lookup produces a `MysterAddress`
for the rest of the application. The factory rejects hostname lookups on the EDT.

| New / changed thing | Owned / created by | Called / used by | Connects to (existing) |
|---|---|---|---|
| Input parsing (§4.1) | Stateless `MysterAddressStringParser` parser | Picker and address factory | Existing literal, hostname and port handling |
| Pending lookup key | `ServerAddressCandidate` | Picker model and `ServerLookup` | Asynchronous lookup, cancellation and deduplication |
| Resolved value (§4.2) | `MysterAddress` factory or typed constructor | Tracker and connections | Existing address-keyed maps and sets |
| Text output (§4.3) | `MysterAddress` using the shared formatter | Text writers and client header | Tracker preferences, partial downloads and peer lists |

Compact text still flows into existing UTF lists through address formatting. P2 verifies
mixed lists with upgraded peers in each network mode. [D-003 and D-009](../design/ipv6-decisions.md)
keep one address per server in discovery replies and carry alternates in server stats.

### 6. Key decisions and edge cases

Reject malformed brackets, empty hosts, invalid ports and zone suffixes in P1. Fail
invalid syntax locally without DNS. The picker treats ordinary single words as searches
and gives 32-digit hexadecimal CIDs precedence. The general factory may receive
single-label local names.

Address validity and suitability for a connection are separate checks. For example,
`::` is a valid IPv6 value and a wildcard listener address. Reject it as a remote peer.
Preserve loopback for local use. Defer link-local IPv6 destinations to P5, when the
receiving interface can disambiguate them.

### 7. Acceptance criteria

- [x] Components that already have a resolved address pass it on as a `MysterAddress`
  without formatting and reparsing it. Text readers and writers share the rules in §4.
- [x] All equivalent numeric spellings of an address and port yield the same bytes,
  port and picker lookup key.
- [x] Equal `MysterAddress` values have equal hash codes and retrieve the same map entry.
  A different address or port produces a distinct key.
- [x] Each supported value has one canonical string. Parsing it recovers the original
  address and port. Formatting it again produces exactly the same text.
- [x] Header copy/paste preserves address and port at 6669 and custom ports.
- [x] Domain names keep the default or explicit port when they resolve to IPv4 or IPv6.
- [x] Saved IPv4 and new IPv6 destinations reopen unchanged in meaning.
- [x] Invalid input cannot accidentally resolve to localhost or silently change the port.
- [x] Search text, CID lookup, IPv4 and delayed DNS behavior remain intact. Parsing is local.
- [x] The factory accepts numeric addresses on the EDT and rejects DNS there.
  Add Server, Message and search resolve names on a background thread.

#### Smoke tests

Run these quick checks with local fixtures and temporary storage.
No live peer or public DNS is needed. Each check samples one path. Use §10 for broader
regression coverage and §8 to review callers.

| Path | Action | Pass condition |
|---|---|---|
| Address as a map key | Insert `[2001:0DB8:0:0:0:0:0:1]:6669` as a parsed key. Look up `2001:db8::1` and `[2001:db8::1]:7000`. | The first lookup finds the entry. The second misses. The stored key prints as `2001:db8::1`. |
| Header to picker | Open a test client window for IPv6 address `2001:db8::1` on port 7000. Paste the header address into the picker with a fake resolver. | The header shows `[2001:db8::1]:7000`. The picker recovers the same IP and port. |
| Save and reopen | Save `192.0.2.4` and `[2001:db8::1]:7000` in temporary tracker preferences. Reopen them through the tracker reader. | Both addresses return with their respective ports 6669 and 7000. |

---
## ✦ IMPLEMENTATION DETAILS (for the implementation agent)
---

### 8. Affected files / classes

Paths are relative to `src/main/java/com/myster/`. Tests mirror them under
`src/test/java/com/myster/`. See the inventory below for the original callers.

- **New** `net/MysterAddressStringParser.java` and `UnresolvedMysterAddress.java` — pure
  parsing and shared rendering, with hostname resolution in the parsed value.
- `net/MysterAddress.java` — adapt createMysterAddress, getIP, toString and explicit-port
  formatting. Verify equals and hashCode across construction paths.
- `net/ServerAddressCandidate.java` — reuse syntax, retain picker validation.
- `ui/menubar/event/AddMysterServerMenuAction.java` and `net/datagram/message/MessageWindow.java`
  — take the entered text from Swing and resolve it on a worker.
- `search/MysterSearch.java` — resolve each Top Ten reply in a worker stage before
  delivering the typed addresses to the EDT listener.
- `client/ui/ClientWindow.java` and `FileListerThread.java` — use explicit-port rendering
  for the header and pass the existing address directly to the file listing worker.
- `server/ui/DownloadInfoPanel.java` and `DownloadMCListItem.java` — retain the event's
  address for Browse and Message actions. Format it only for display.
- Verify existing `tracker/ui/ServerLookup.java` and `ServerLookupCandidate.java` in the same package.
- `tracker/MysterServerImplementation.java` and `tracker/MysterServerPoolImpl.java` — read
  saved addresses once, ignoring invalid and wildcard entries.
- `search/IPQueue.java` — exclude wildcard destinations from crawls.
- Verify `net/stream/client/msdownload/MSPartialFile.java` storage boundaries.

#### Address conversion review

**Exhaustive inventory of direct factory references.** At commit `1d0643708958`, the
Java sources in `src/main/java` contain 17 direct calls to `createMysterAddress` and
one method reference across 15 files. The table accounts for all 18 uses in that scope.
P1 removed the three redundant UI conversions and consolidated two tracker readers.
The [implementation summary](../impl_summary/ipv6-endpoints.md) records the remaining uses.

To refresh the inventory, run this search from the repository root. Classify every
match, excluding declarations and documentation. The recorded commit also matches
the factory declaration and one Javadoc link.

```sh
rg -n -w --glob '*.java' createMysterAddress src/main/java
```

| Source of the address | Direct references | Review |
|---|---|---|
| User input and lookup | 4 | `AddMysterServerMenuAction`, `MessageWindow`, `ServerLookup` and `MysterServerPoolImpl.suggestAddress(String)` accept text. Keep resolution off the EDT. |
| Saved state | 4 | Check both reads and writes in `ClientWindow`, `MSPartialFile`, `MysterServerImplementation` and `MysterServerPoolImpl`. |
| Bootstrap and search | 5 | Trace seeds and Top Ten replies through `Myster`, `ServerSearch`, `AsyncNetworkCrawler` and both calls in `MysterSearch`. P2 covers peer lists and P4 covers bootstrap. |
| Existing `MysterAddress` | 3 | Remove the redundant parse in `FileListerThread` and both parses in `DownloadInfoPanel`. |
| Local and discovered addresses | 2 | P3 constructs self links in `MysterLinkService`. P5 uses the address and port from `MysterMdnsDiscovery` directly. |

**Additional review.** The inventory leaves out indirect callers and text writers.
For example, Top Ten writes combined strings, 3DNS writes separate fields and the
client header formats an explicit port. Check for
manual concatenation, splitting on colons, implicit string conversions and methods
that pass address text between modules. Follow each value from its source to its
consumer to determine where conversion belongs.

### 9. Step-by-step implementation

1. Repeat the review in §8 against the current source. Record additional conversion
   issues in `TODO.txt` under the project that owns the fix. Capture old IPv4, picker
   and storage behavior in tests. Move valid IPv6 examples out of
   TestServerAddressCandidate's rejected list. Keep malformed cases.
2. **Parse input (§4.1).** Add `MysterAddressStringParser.parse` returning an optional
   `UnresolvedMysterAddress`.
   Trim outer whitespace. Reject internal whitespace, paths, stray brackets and zones.
   Parse a leading bracket pair first. Require an IPv6 literal inside and either
   nothing or a colon and port after it. Treat
   multiple unbracketed colons as literal-only input. For one colon split host from port.
   Require ASCII decimal digits, catch overflow and enforce 1–65535. Validate IPv6 with
   `InetAddress.ofLiteral`. Preserve picker `normalizeIpv4` and DNS label rules.
3. **Construct the value (§4.2).** In `MysterAddress.createMysterAddress` translate syntax
   failures to `UnknownHostException`. Resolve names off the EDT only after parsing. Route literals,
   DNS results and typed inputs through the same constructor. Normalize mapped IPv4
   there and keep the resolved address and port immutable. Verify `equals` and
   `hashCode` independently of the formatter.
4. **Write output (§4.3).** Render the normalized address bytes in `MysterAddressStringParser`.
   JDK 26 `getHostAddress()` alone leaves zero runs expanded. Share the numeric formatter
   between `getIP()`, `toString()` and the explicit-port method.
5. Wire ServerAddressCandidate.parse, addressText and lookupKey to the shared contract.
   Keep ServerLookupCandidate.parse CID-first and ServerLookup.resolveAddress off the EDT.
   Replace manual bracket assembly in ClientWindow.updateServerHeader.
6. Remove redundant conversions. Pass `ClientWindow.getCurrentIP()` directly through
   `FileListerThread` to `ParamBuilder`, preserving the expected key. Keep the
   `ConnectionManagerEvent` address on the download row for actions. If absent, keep
   the display placeholder and skip address-dependent actions.
7. Exercise MysterServerImplementation.ADDRESSES and MSPartialFile.getServerAddress through
   real read/write paths. Verify saved text remains one token and no signed onramps change.
   Record any additional peer-list writers for P2.

### 10. Tests to write

#### Automated regression tests

Include the [smoke test scenarios](#smoke-tests) in the relevant fixtures below.
Exercise the rules across a wider range of inputs and failure cases.

Use independent fixtures in new `net/TestMysterAddressStringParser.java` and `net/TestMysterAddress.java`.

- **Input.** Parse the §4.1 examples and assert host or numeric bytes and port directly.
  Cover loopback, ports 1 and 65535, empty hosts, signs, zero ports, overflow, bracketed
  DNS names, trailing junk, invalid literals and zones. Use no public DNS.
- **Value.** Build the §4.2 value directly from bytes. Use it as a `HashMap` key, then
  look it up with every spelling in §4.1's first example and a named `InetAddress` with
  the same bytes. Check symmetric and transitive equality, matching hashes and `HashSet`
  deduplication. Repeat for mapped and native IPv4. Different addresses or ports must
  coexist in both collections, even if their hashes collide.
- **Output.** Start with typed addresses and check the exact strings in §4.3. Include
  zero runs at each end, a single zero group, no zeros and ties
  (`2001:db8:0:0:1:0:0:1` becomes `2001:db8::1:0:0:1`).
- **Round trips.** Generate a deterministic sample of unscoped IPv6 values with varied
  zero runs. For each, try full-width, mixed-case and legally compressed inputs at
  default and custom ports. Check the original bytes and port, equality, hash and a
  single stable output. Include compression of a shorter run when a longer one exists.

#### Integration tests

- In `client/ui/TestFileListerThread.java`, supply an IPv6 address with a custom port.
  Verify that the connection receives the same `MysterAddress` instance and preserves
  the expected server key separately.
- In new `server/ui/TestDownloadInfoPanel.java`, check that Browse and Message use
  the event address even if the display text changes, and handle a missing address.
- Test Add Server and Message with a local name entered on the EDT. Check that Message
  rejects typed wildcards. In file search, deliver a Top Ten reply with a hostname,
  literals and a malformed entry. Verify that the usable addresses reach the search
  queue and tracker on the EDT, including the resolved hostname.
- Extend `tracker/ui/TestServerAddressCandidate.java`, `TestServerLookupCandidate.java` and
  `TestServerLookup.java` with equivalent keys, unchanged CID/search cases and a fake resolver
  receiving an unambiguous address with a custom port after the lookup delay. Exercise both DNS
  rows with controlled IPv4 and IPv6 results. For `example.com:7000` resolving to
  `2001:db8::1`, verify that the resolved header brackets the literal and retains port 7000.
- Extend `tracker/TestMysterServerImplementation.java`, new
  `net/stream/client/msdownload/TestMSPartialFile.java` and `client/ui/TestClientWindow.java`
  for saved mixed addresses, partial round trips and explicit header restoration. Use temporary
  state. Run window cases with a display if headless execution skips them.

#### Test commands

Run sequentially with IDE builds idle.

```sh
mvn -Dtest=TestMysterAddressStringParser,TestMysterAddress,TestServerAddressCandidate,TestServerLookupCandidate,TestServerLookup,TestMysterServerImplementation,TestMysterServerPoolImpl,TestMSPartialFile,TestClientWindow,TestFileListerThread,TestDownloadInfoPanel,TestIPQueue,TestTopTenProtocol,TestFindClosestDatagramProtocol test
mvn -Djava.awt.headless=true test
```

### 11. Docs / Javadoc to update

Document accepted input and blocking resolution on the factory, value equality on
`MysterAddress` and canonical output on `toString()`. Describe the parser and formatter
on `MysterAddressStringParser` and picker lookup keys on `ServerAddressCandidate`. Update the network
address section of the [coding conventions](../conventions/myster-coding-conventions.md) with the actual API.
Record implementation results and remaining P2 peer-exchange work in the implementation summary.
