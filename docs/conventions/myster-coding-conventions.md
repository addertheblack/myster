# Myster Coding Conventions

This document captures Myster-specific coding conventions, preferred libraries, and architectural patterns. It serves as a reference for AI agents and developers working on the codebase.

**Quick index** — what lives here:
- **Simplicity** — investigate ways to reduce special cases, independent state and coordination
- **Conditionals** — always use braces and multiline bodies, including guard clauses
- **Code paragraphs** — separate conceptual steps with blank lines; keep related statements together
- **AnswerDialog** — never use `JOptionPane`; use `AnswerDialog` instead
- **JMCList** — prefer over raw `JTable` for multi-column lists
- **Modal Dialogs** — must extend `JDialog`, not `JFrame`
- **SVG Icons & FlatLaf colors** — `IconLoader.loadSvg`, magic hex colors, `#6E6E6E` / `#DB5860` etc.
- **Display scaling** — support arbitrary Java-reported factors; keep logical geometry separate from device pixels
- **GridBagLayout** — use `GridBagBuilder`; never `setLayout(null)`
- **Preferences** — Java `Preferences` API; `MysterType.toHexString()` as key
- **Testing** — add `main()` to UI panels for standalone testing
- **Test mocks** — prefer Mockito for mocks/stubs
- **Test constructors** — no extra production constructors for test convenience; keep setup helpers in tests
- **Test access** — keep minimal visibility and mark methods exposed for unit tests
- **Unused code** — do not keep methods whose only callers are tests
- **Preference Panel save semantics** — add = immediate; edit/delete = on save
- **Naming** — reserve `listener` names for callbacks; no banner comments; `Utils` suffix for static-only classes
- **Fields** — retain object state, not inlineable method references
- **CID types** — use `MysterTypeCid` or `ServerCid`; never expose raw `Cid128` or CID byte arrays internally
- **Network addresses** — pass `MysterAddress` and resolve hostnames off the EDT
- **Enums** — prefer Java `enum`; use `TypeSafeEnum` only across version-skewed wire boundaries;
  never model enum values as raw string constants
- **Serialization** — use `MessagePak` for forward-compatible binary formats
- **Access Lists** — single source of truth; `AccessListManager` singleton; key-file edit gate
- **Access-list operation framing** — new operation payloads must be length-framed for older readers
- **Prefs enabled/disabled** — store only identifier + `enabled` boolean
- **Code commenting style** — see [`Code Comments.md`](Code%20Comments.md)
- **Standing Refactors** — see [`standing-refactors.md`](standing-refactors.md); apply when you touch an affected file
- **Exception Handling** — catch only expected failures with a concrete handling strategy; let unexpected runtime exceptions propagate; never use `UncheckedIOException`
- **Invoker-confined async state** — actor-style state, `AsyncTaskTracker`, listener and deadline rules

**For architectural patterns**, see **[myster-important-patterns.md](myster-important-patterns.md)**:
- Event System, Promise/Future, Listener Pattern, Dependency Injection, Threading
- **FlatLaf Theming** — `UIManager.getColor("Actions.Red")` etc.; never hardcode `new Color(...)` (https://github.com/JFormDesigner/FlatLaf/blob/main/flatlaf-core/src/main/java/com/formdev/flatlaf/FlatIconColors.java)

---

## Table of Contents

- [Simplicity](#simplicity)
- [Conditional Formatting](#conditional-formatting)
- [Code Paragraphs](#code-paragraphs)
- [UI Components](#ui-components)
  - [Dialogs — AnswerDialog not JOptionPane](#dialogs--use-answerdialog-not-joptionpane)
  - [JMCList](#jmclist-preferences)
  - [Modal Dialogs](#modal-dialogs)
  - [Icon Loading & SVG Colors](#icon-loading-convention)
  - [Display Scaling](#display-scaling)
- [Layout](#layout)
- [Data Persistence](#data-persistence)
- [Testing](#testing)
  - [Use Mockito for Mocks](#use-mockito-for-mocks)
  - [Avoid Test-Only Constructors](#avoid-test-only-constructors)
  - [Do Not Keep Test-Only Production Methods](#do-not-keep-test-only-production-methods)
  - [Visibility Widened for Unit Tests](#visibility-widened-for-unit-tests)
- [Preference Panels](#preference-panels)
- [Naming Conventions](#naming-conventions)
  - [Listener Names](#listener-names)
  - [Fields Represent State](#fields-represent-state)
  - [No Banner Comments](#no-section-divider-banner-comments)
  - [Utils Classes](#utils-classes)
  - [Network Addresses](#network-addresses)
  - [Domain-Specific CID Types](#domain-specific-cid-types)
- [Enums and TypeSafeEnum](#enums-and-typesafeenum)
- [Serialization Extensibility](#serialization-extensibility)
- [Exception Handling](#exception-handling)
- [Invoker-Confined Asynchronous State](#invoker-confined-asynchronous-state)
- [Access Lists as Canonical Metadata](#access-lists-as-canonical-metadata)
  - [Forward-Compatible Access-List Operations](#forward-compatible-access-list-operations)

---

## Simplicity

Actively investigate opportunities to simplify code and eliminate edge cases. Complexity is a
long-term project risk: prefer shared behavior paths and fewer independently coordinated states.
Before adding an abstraction, flag or lifecycle mechanism, check whether an existing path already
provides the required behavior. Judge a simplification by the concepts and cases a maintainer must
reason about, while preserving required behavior.

For example, hash discovery and saved-source recovery both suggest download candidates. Routing
both through `newDownload()` lets them share pause and termination handling.

## Conditional Formatting

Always use braces and multiline bodies for `if`, `else if`, and `else`, even when a branch
contains only one statement. This includes guard clauses, early returns, and throws.
Use a space between `if` and `(`. Never omit the braces or compress a braced body onto one line.

**Use:**

```java
if (condition) {
    return foo;
}
```

**Do not use:**

```java
if (condition) return foo;
if (condition) { return foo; }
```

## Code Paragraphs

Use blank lines as paragraph breaks between groups of statements that perform different
conceptual steps. Keep closely related statements together, and insert one blank line when
the purpose changes. Group by meaning throughout methods and constructors, including tests.

In GUI-building methods, keep a component's construction, configuration, listener wiring,
and addition together. Separate the next component's setup with a blank line:

```java
JPanel detailsPanel = new JPanel(new BorderLayout());
detailsPanel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
add(detailsPanel);

JButton refreshButton = new JButton("Refresh");
refreshButton.setToolTipText("Reload the server's files");
refreshButton.addActionListener(_ -> refresh());
add(refreshButton);
```

Apply the same principle to other code: validation, preparation, execution, and result handling
are distinct paragraphs when they represent separate steps. Make these boundaries visible
through whitespace so the reader can scan the method's structure.

## UI Components

### Display Scaling

All Myster UI code must respect the actual display scale reported by Java, including fractional
factors such as 1.25× and 1.5× and factors greater than 2×. Do not treat HiDPI as a boolean or
hardcode a 2× rendering buffer. Platform support determines which factors Java reports.

Keep layout, row heights, icon dimensions and hit testing in logical coordinates. Paint vector
and composite icons directly with the supplied component and graphics transform. For raster
acquisition, derive device-pixel dimensions from the component's actual graphics configuration,
round up after scaling and apply the relevant API's size limit. Thumbnail callers use
`ThumbnailUiUtils.devicePixelSize`. Recompute scale-dependent requests or buffers when the
window moves to a different graphics configuration; direct painting already uses the current
transform. Avoid applying the display scale twice to dimensions already scaled by Swing.

### Dialogs — use AnswerDialog, not JOptionPane

Pass the originating `Window` (including a `JDialog`) as the alert owner whenever available.
Parentless alerts use the active window; if no visible owner exists, center on the usable area
of the monitor containing the cursor. Do not default to the primary monitor or create a dummy
frame just to show an alert.

**Rule**: Never use `JOptionPane` in Myster UI code. It ignores the application theme and looks wrong. Use `com.general.util.AnswerDialog` instead.

```java
// Simple alert
AnswerDialog.simpleAlert("Something went wrong.");

// Confirmation with custom buttons — returns the button label that was clicked
String answer = AnswerDialog.simpleAlert(
        AnswerDialog.getCenteredFrame(),
        "No extensions specified. Continue?",
        new String[] { "Continue", "Cancel" });
if (!"Continue".equals(answer)) {
    return;
}
```

### JMCList Preferences

**Pattern**: Prefer JMCList over raw JTable for displaying lists of items with multiple columns.

**When to use**: Lists with sortable columns, selection, and custom rendering needs.

**Text clipping**: Do not manually append ellipses to table cell strings. JMCList/Swing renderers clip long text for the visible column width, so model values should remain complete for copying, sorting, and future renderer changes.

**Tree selection and rebuilds**: JMCList stores selection on item objects, and `tableChanged` protects it from JTable clearing selection during model updates. Tree model rebuilds also deselect descendants hidden by closed folders. For operations on multiple selected tree rows, capture item references from `getSelectedIndexes()` before changing visibility, update their states, then rebuild once; row indexes can shift during expansion or collapse.

**Checkbox Columns**:
For boolean columns, use a custom TableCellRenderer and TableCellEditor to provide checkbox widgets:

```java
// Set up checkbox for a boolean column (e.g., column 2)
JTable table = (JTable) mcList;
table.getColumnModel().getColumn(2).setCellRenderer(new CheckBoxRenderer());
table.getColumnModel().getColumn(2).setCellEditor(new CheckBoxEditor());

// Renderer
private class CheckBoxRenderer extends JCheckBox implements TableCellRenderer {
    public CheckBoxRenderer() {
        setHorizontalAlignment(JCheckBox.CENTER);
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value,
            boolean isSelected, boolean hasFocus, int row, int column) {
        if (value instanceof SortableBoolean) {
            setSelected(((SortableBoolean) value).getBooleanValue());
        }
        setBackground(isSelected ? table.getSelectionBackground() : table.getBackground());
        setForeground(isSelected ? table.getSelectionForeground() : table.getForeground());
        return this;
    }
}

// Editor
private class CheckBoxEditor extends DefaultCellEditor {
    private final JCheckBox checkBox;

    public CheckBoxEditor() {
        super(new JCheckBox());
        checkBox = (JCheckBox) getComponent();
        checkBox.setHorizontalAlignment(JCheckBox.CENTER);
    }

    @Override
    public Object getCellEditorValue() {
        // Update underlying data when checkbox is toggled
        int row = ((JTable) mcList).getEditingRow();
        if (row >= 0) {
            MyItem item = (MyItem) mcList.getMCListItem(row);
            item.setEnabled(checkBox.isSelected());
        }
        return new SortableBoolean(checkBox.isSelected());
    }
}
```

### Modal Dialogs

**Pattern**: Modal dialogs must extend `JDialog` (not `JFrame`) with `modal=true` parameter.

**Critical**: If you extend `JFrame` for a modal dialog, the dialog won't block and `showDialog()` will return immediately with the wrong result!

**Example**:
```java
public class MyDialog extends JDialog {
    public MyDialog(JFrame parent) {
        super(parent, "Dialog Title", true); // true = modal
        // ... setup components ...
    }
    
    public Result showDialog() {
        setVisible(true);  // This blocks until dialog is closed (because modal=true)
        return result;
    }
}
```

### Icon Loading Convention

**Pattern**: Icons are loaded using `IconLoader.loadSvg()` and stored in the resources directory matching the package structure of the class that uses them.

**Location**: SVG icon files are placed in `src/main/resources` matching the package path of the Java class that loads them (e.g., `src/main/resources/com/myster/type/ui/add-icon.svg` for a class in `com.myster.type.ui` package).

**CRITICAL - SVG Color Theming**: FlatLaf automatically substitutes specific hex colors with theme-appropriate colors. You **CANNOT** use `currentColor` or `ColorFilter` for stroke-based SVGs.

**Magic Colors** (auto-substituted by FlatLaf):
- `#6E6E6E` - Standard foreground color (changes with theme)
- `#DB5860` - Error / red action color (maps to `UIManager.getColor("Actions.Red")`)
- `#EDA200` - Warning / yellow action color (maps to `UIManager.getColor("Actions.Yellow")`)
- `#59A869` - Success / green action color (maps to `UIManager.getColor("Actions.Green")`)
- See [FlatIconColors.java](https://github.com/JFormDesigner/FlatLaf/blob/main/flatlaf-core/src/main/java/com/formdev/flatlaf/FlatIconColors.java) for full list

**SVG Example**:
```xml
<!-- CORRECT: Use magic hex color -->
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" 
     fill="none" stroke="#6E6E6E" stroke-width="2">
  <circle cx="12" cy="12" r="10"/>
</svg>

<!-- WRONG: currentColor doesn't work with FlatLaf's substitution -->
<svg stroke="currentColor">...</svg>
```

**Loading**:
```java
// Load icon from resources matching the current class's package
FlatSVGIcon icon = IconLoader.loadSvg(MyClass.class, "icon-name", 16);

// ColorFilter is optional and only needed for special cases (e.g., menu item selection states)
// For most icons, FlatLaf's automatic color substitution is sufficient
```

**Toolbar Icons**:
- Use 16x16 size for toolbar buttons
- Create `Action` objects instead of direct `JButton` instances
- Set `Action.SMALL_ICON` for the icon
- Set `Action.SHORT_DESCRIPTION` for tooltip text
- The toolbar will automatically display icon-only buttons with tooltips
- **Use `#6E6E6E` in SVG files** - FlatLaf automatically substitutes this with theme colors
- ColorFilter is NOT needed for toolbar icons (FlatLaf handles it automatically)

**Example** (from ProgressManagerWindow):
```java
pauseAction = new AbstractAction("Pause") {
    @Override
    public void actionPerformed(ActionEvent e) {
        // action logic
    }
};
pauseAction.putValue(Action.SHORT_DESCRIPTION, "Pause download");
pauseAction.setEnabled(false);

// Load icon - FlatLaf automatically applies theme colors
FlatSVGIcon pauseIcon = IconLoader.loadSvg(ProgressManagerWindow.class, "pause-icon", 16);
pauseAction.putValue(Action.SMALL_ICON, pauseIcon);

toolbar.add(pauseAction); // Adds icon-only button with tooltip
```

**Note**: FlatLaf's automatic color substitution handles theme changes for icons that use the magic hex colors like `#6E6E6E`. You only need `ColorFilter` for special cases like menu item selection states.

> **Using these colours in Java code** (not SVGs): use `UIManager.getColor("Actions.Red")` etc.
> rather than hardcoding `new Color(...)`. See the **FlatLaf Theming** section in
> [`myster-important-patterns.md`](myster-important-patterns.md) for the full pattern and rationale.

## Layout

### GridBagLayout with GridBagBuilder

**Pattern**: Use `GridBagLayout` with `GridBagBuilder` for resizable panels, especially preference panels.

**Avoid**: Using `setLayout(null)` or fixed layouts that don't resize properly.

**Example**:
```java
setLayout(new GridBagLayout());
GridBagBuilder gbc = new GridBagBuilder().withInsets(new Insets(5, 5, 5, 5));

add(component, gbc.withGridLoc(0, 0).withWeight(1.0, 0.0).withFill(GridBagConstraints.HORIZONTAL));
```

## Data Persistence

### Preferences Storage

**Pattern**: Use Java `Preferences` for compact, naturally keyed configuration and state whose
aggregate size is predictably small. Use files beneath Myster's private data path for bulk data,
large collections, caches, or anything whose growth or backing-store performance could become a
concern.

The boundary is intentionally a gut check, not a hard quota. Imagine that all of Myster's
preferences share one ordinary preferences file: if a feature could plausibly make that file grow
past roughly 100 KiB, it probably deserves its own file-backed store. A bounded set of small values
such as flags, identifiers, or short operational records is appropriate for `Preferences`; an
11 MiB metadata cache is not. Do not rely on the platform's actual Preferences implementation,
layout, or performance to rescue an otherwise unbounded design.

Requirements other than size can still call for a file, such as an established binary format or a
file that users need to copy independently. Conversely, data does not require a file merely because
it is operational rather than a UI setting.

**Example**:
```java
Preferences prefs = Preferences.userRoot().node("MysterTypes");
prefs.put("key", "value");
prefs.getInt("key", defaultValue);
```

**Location**: Preference nodes follow a hierarchical naming pattern based on feature area.

### Preferences Lifecycle

Preferences-backed collections must not accumulate obsolete history indefinitely. Remove expired,
orphaned, and superseded nodes during normal load or mutation paths and flush successful cleanup.
Lazy cleanup is normally sufficient; a dedicated timer is unnecessary unless the feature requires
prompt expiry while the application remains idle. Treat the approximate 100 KiB boundary above as
a design warning, not as a runtime limit that every feature must count precisely.

### Preferences for Custom Types

**Pattern**: Use `MysterType.toHexString()` as a key/identifier when storing custom types in preferences.

**Purpose**: Creates a shorter identifier for a type than the full public key.

## Testing

Run IntelliJ builds and Maven builds/tests sequentially: `Myster.iml` uses Maven's
`target/classes` and `target/test-classes` directories. Overlapping builds can remove
classes while tests are running and cause misleading `NoClassDefFoundError` failures.

### Unit Test Names and Organization

Name unit test files and classes `Test<ClassName>` and place them in the same package as
that production class under `src/test/java`. For example, `TypeListerThread` is tested by
`com.myster.client.ui.TestTypeListerThread`. Add coverage to that class rather than creating
separate files named after features or scenarios. Tests spanning several production classes
should be split by the class whose behavior each test verifies; broader integration tests
may use names describing the integration.

Larger test files may group related cases in static inner classes while retaining the outer
`Test<ClassName>` name. Ensure the test runner discovers and executes every group.

### Standalone UI TestinAnd SRAM would probably occupy more silicon than the actual processor.g

**Pattern**: Add a `main()` method to UI panels for standalone testing without launching the full application.

**Example**:
```java
public static void main(String[] args) {
    SwingUtilities.invokeLater(() -> {
        JFrame testFrame = new JFrame("Component Test");
        testFrame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        
        MyComponent component = new MyComponent();
        testFrame.add(component);
        
        testFrame.setSize(600, 500);
        testFrame.setLocationRelativeTo(null);
        testFrame.setVisible(true);
    });
}
```

### Use Mockito for Mocks

**Rule**: Prefer Mockito for test mocks, stubs, spies, and interaction verification.

Avoid hand-written fake/mock classes when Mockito can express the behavior clearly. Hand-written fakes are still acceptable when they model meaningful domain behavior, are reused across several tests, or are simpler than Mockito setup.

### Avoid Test-Only Constructors

**Rule**: A constructor used only by unit tests is allowed when absolutely required for a test
to work. Do not add constructor overloads just to make test setup shorter or more convenient.

Keep production construction easy to follow. Use the production constructors and mock existing
dependencies. Put repetitive setup and convenience methods in the test class or test fixtures
under `src/test/java`. Shorter test setup does not justify extra production constructors,
constructor delegation, factory interfaces, or other test-only scaffolding.

Before adding a constructor as a test seam, establish that the production API and existing
mocking facilities cannot reasonably exercise the behavior. Keep any necessary seam minimal.
Its declaration must have a comment containing `Added for unit tests only` and explaining why
the test requires it. Apply this requirement alongside the test-only method and visibility
rules below.

### Do Not Keep Test-Only Production Methods

**Rule**: Do not leave production methods in place when their only callers are unit tests.

If a method has no production callers, remove it or make it private/package-private as appropriate. Unit tests should verify real production behavior; they should not be the only reason a public or protected method exists.

**Exception**: A narrow test seam is acceptable when it supports testing behavior that is otherwise
hard to exercise without UI, network, or filesystem side effects. Prefer package access; use
`protected` when tests require subclass access. Mark the reason using the convention below.

Before keeping an apparently unused method, check callers with `rg` and decide whether the method is real API surface or stale code left behind by a refactor.

### Visibility Widened for Unit Tests

Keep nested-class constructors, fields and methods `private` when only the enclosing class
needs access. Java permits the enclosing class to access private members of its nested classes,
including static nested classes; this does not require package access.

Methods must have the narrowest visibility their intended use requires. When a method that would
otherwise be `private` is made accessible for unit tests, its declaration must carry the appropriate
comment:

- `protected`: `/** Protected for unit tests */`
- Package-private (no visibility modifier): `/** Package protected for unit tests */`
- `public`: `/** Public for unit tests */`, only when a necessary test seam requires public access.

If the method already has Javadoc, include the exact phrase in that documentation and retain its
behavioral contract. Apply this to newly introduced methods with the same access rationale as well
as existing methods whose visibility is widened. The comment records that the broader access is
for tests; production callers should not treat it as an intended API.

These markers do not justify widening visibility for test convenience. Use them only when
test access is the reason the method is not private; do not mark ordinary production APIs
merely because unit tests also call them. Package-private is Java's term for package access;
`Package protected for unit tests` is the project's comment wording, not the `protected` modifier.

## Preference Panels

**Save Semantics**:
- **Add operations**: Saved immediately (cannot be "canceled" - deletion is the undo)
- **Edit/Delete operations**: Applied when the panel is saved (can be canceled)
- **Rationale**: Prevents loss of user data entry effort (add dialogs have their own OK/Cancel)


## Naming Conventions

Use descriptive named constants for opaque external-format identifiers and their
attribute names. Explain their meaning in the name, such as
`PNG_COMPRESSED_LATIN1_TEXT_ENTRY` for ImageIO's `zTXtEntry` node.

Use separate constants for distinct concepts even when their values match, such as
a D-Bus service name and interface name.

### Listener Names

Reserve `listener` and `*Listener` names for callback objects, such as GUI and event listeners.
Name sockets and channels after the resource they represent. For example, name a
`ServerSocketChannel` accepting connections `serverSocketChannel`, rather than `listener`.

### Fields Represent State

Fields should represent retained object state. Inline a method reference at its use sites when it
only exposes another method on the same object; do not store it in a field merely to pass it to
collaborators. Retain a functional object in a field only when its identity, lifecycle, or injected
behavior is independently meaningful.

### No Section-Divider Banner Comments

Do not use banner-style section dividers in Java source files:

```java
// Don't do this:
// ---------------------------------------------------------------------------
// Private helpers
// ---------------------------------------------------------------------------
```

Methods and fields speak for themselves. If a class needs section headers to be readable, it's a sign the class is too large and should be split.

### Utils Classes

**Pattern**: Classes that contain only static methods (no instances) should have `Utils` appended to the class name.

**Examples**: `AccessListStorageUtils`, `FooUtils`, `MultiSourceUtils`

**Note**: The codebase has some historical inconsistency between `Util`, `Utils`, and `Utilities` suffixes, but the convention going forward is `Utils`. The intent is the same in all cases: the class is a collection of static methods, not something you instantiate.

### Network Addresses

Pass a resolved IP and port between components as `MysterAddress`. Keep the original object
on a UI row or worker request and use it directly for actions. When the network API supplies
an `InetAddress` and a port, call the typed constructor.

Use `MysterAddressStringParser.parse(text)` for local input checks without DNS. The result
is an `UnresolvedMysterAddress`. The picker also keeps single words available for search
and checks for a CID first. `MysterAddress.createMysterAddress(text)` accepts numeric
addresses on the EDT and throws `UnknownHostException` if DNS is needed there.
Snapshot input on the EDT, resolve it with `PromiseFutures.execute(...)`, and dispatch
UI work with `useEdt()` or an explicit EDT mapper. Never wait for address resolution on
the EDT.

Use `MysterAddress.toString()` for a complete address token in preferences, partial files
and Top Ten lists. It omits port 6669. Use `toStringWithPort()` for an explicit port in
the client header, or `getIP()` and `getPort()` for separate fields such as 3DNS.
An IPv6 literal with an explicit port needs brackets. Keep formatting in `MysterAddressStringParser`.
JDK 26 leaves zero runs expanded and accepts some overlong groups such as `00001`.
See the [IPv6 compatibility design](../design/ipv6.md#addresses).

`IdentityTracker.getBestAddress()` can return a down address for a local retry.
Use `selectDiscoveryAddress` for a referral. It requires a verified, live address
and applies requester visibility and family preference. A ping alone cannot verify a CID.
Use `MysterAddressStringParser.parseNumeric` for numeric stats strings and `parseIp`
for 3DNS fields with a separate port. Neither permits DNS. Top Ten still accepts names,
so keep that resolution on a worker. Use `PeerAddressPolicy.supports` for local attempts
and `isPublic` for public hints. Private addresses can still work on the LAN.
For the actual remote TCP port use `context.socket().getPort()`. The address in
`ConnectionContext` can carry the default Myster port.

UDP clients and servers share a local socket by port. Both `UDPPingClient` and
`TransactionManager.sendTransaction` look up the **destination port** in
`DatagramProtocolManager`. A port may already host outgoing work when the server
starts using it. Removing a server handler must preserve pending client replies.
For a live same-host UDP test, use an ephemeral peer socket or a shared manager.
Two independent managers can compete to bind the same port.

### Domain-Specific CID Types

Use `MysterTypeCid` for the compact identity derived from a type public key and `ServerCid` for
the compact identity derived from a server public key. Do not expose the package-private raw
`Cid128`, and convert wire byte arrays to the appropriate domain type at the parsing boundary.

Access lists use both domains: the list is identified by the `MysterTypeCid` composed by
`MysterType`, while members and administrators are identified by `ServerCid`.

---

## Enums and TypeSafeEnum

**Default**: Use a Java `enum` for ordinary closed sets of values. Java enums are the preferred
representation when values do not cross a wire/protocol compatibility boundary where a newer peer
may send a value this version does not know.

**Forward-compatible wire values**: Extend `com.general.util.TypeSafeEnum` with a `final` concrete
class and `static final` canonical instances when an enum-like value is serialized over the wire and
must survive version skew. `TypeSafeEnum` preserves a specific unknown value from a newer peer so it
can be relayed or stored without collapsing it to a generic `UNKNOWN` value or failing Java-enum
parsing.

**Never use raw strings as an enum substitute**: Do not model an enum domain with constants such as
`private static final String ENUM_VALUE = "something"`. Use a Java `enum` for ordinary values or a
`TypeSafeEnum` subtype for forward-compatible wire values. Conversion to and from strings belongs at
the serialization boundary.

**Key characteristics**:
- String-based identifiers (not numeric) — self-describing and unlikely to conflict
- `fromString(String)` factory method returns the known constant or creates a non-canonical instance
- inherited `getIdentifier()` and `isCanonical()` distinguish serialized identity and known values
- inherited equality requires the same concrete type and identifier
- known values are indexed with `canonicalValueMap(...)` and resolved with `from(...)`
- subtype-specific normalization and identifier validation stay in the subtype's `fromString(...)`

**When to use `TypeSafeEnum`**: An enum-like wire value may grow independently on newer peers and the
current version must retain the exact unrecognized identifier (for example, `OpType`, `Role`, and
`MetadataTypeId`). Do not use it merely because an ordinary enum has a display or persistence value.

**Example**:
```java
public final class OpType extends TypeSafeEnum<OpType> {
    public static final OpType SET_POLICY = new OpType("SET_POLICY");
    public static final OpType ADD_MEMBER = new OpType("ADD_MEMBER");

    private static final Map<String, OpType> KNOWN_TYPES =
            canonicalValueMap(SET_POLICY, ADD_MEMBER);

    private OpType(String identifier) {
        super(identifier);
    }

    private OpType(String identifier, boolean canonical) {
        super(identifier, canonical);
    }

    public static OpType fromString(String identifier) {
        return from(identifier, KNOWN_TYPES, id -> new OpType(id, false));
    }
}
```

## Serialization Extensibility

**Pattern**: For data structures that may gain new fields in future versions, use `MessagePak` (tree-structured binary format) instead of fixed-field binary layouts. Old nodes silently ignore unknown fields; new nodes can read old data with defaults.

**Example** (from `com.myster.access.Policy`):
```java
public byte[] toMessagePakBytes() throws IOException {
    MessagePak pak = MessagePak.newEmpty();
    pak.putBoolean("/listFilesPublic", listFilesPublic);
    return pak.toBytes();
}

public static Policy fromMessagePakBytes(byte[] bytes) throws IOException {
    MessagePak pak = MessagePak.fromBytes(bytes);
    boolean listFilesPublic = pak.getBoolean("/listFilesPublic").orElse(false);
    // unknown fields silently ignored — forward-compatible by design
    return new Policy(listFilesPublic);
}
```

## Exception Handling

### Catch/Throw Specific Types (Effective Java rule)

**Rule**: Do not throw or catch `Throwable`, and avoid broad `Exception` unless you are at a
true boundary where every checked exception is handled identically.

- Do not catch an exception unless the failure is expected and the catch block has a concrete
  recovery, translation, cleanup, or boundary-handling responsibility.
- Prefer the most specific checked exception your API contract can express.
- Do not catch `Error` subclasses (`OutOfMemoryError`, etc.) in normal application flow.
- Do not use broad multi-catch forms that include `Error` or `RuntimeException`
  (e.g., `catch (Exception | Error e)` or `catch (RuntimeException | Error e)`).
- Treat an unexpected `RuntimeException` like a panic: let it propagate. Do not catch it merely
  to log it, turn it into a failed future, return a fallback value, or make a method appear safer.
- Catch a runtime exception only when that exact failure is an expected part of a library/API
  contract and can be handled meaningfully, or at a genuine process/task boundary responsible
  for isolating failures. Keep such catches as narrow as possible.
- Do not use `UncheckedIOException`. A synchronous API that can fail because of I/O should declare
  `IOException`. An asynchronous or non-throwing API should carry the value or error through its
  established result abstraction, such as `PromiseFuture`, rather than hiding the error in a
  runtime wrapper.
- If a callback type cannot declare a checked I/O failure, move the fallible work outside the
  callback or return an explicit result/error value. Do not use `UncheckedIOException` to escape
  the callback signature.

```java
// Prefer
try {
    parsePacket(bytes);
} catch (IOException e) {
    // transport or payload problem handled here
}

// Avoid
try {
    parsePacket(bytes);
} catch (Throwable t) {
    // catches Error + RuntimeException + checked exceptions
}

// Also avoid
try {
    parsePacket(bytes);
} catch (Exception | Error e) {
    // accidentally swallows RuntimeException paths and Error paths together
}
```

### Incoming-data parse failures map to IOException

**Myster-specific convention**: parsing errors in incoming network/file payloads should usually be
mapped to `IOException` so they share the same handling path as broken TCP sockets, truncated
packets, and other transport-level failures.

Rationale: in most call paths, a corrupt payload and a broken/missing packet are operationally the
same outcome: stop processing this payload/connection and surface an I/O failure.

```java
// Preferred
try {
    return MessagePak.fromBytes(payload);
} catch (RuntimeException parseFailure) {
    throw new IOException("Invalid payload", parseFailure);
}
```

Use a more specific subtype only when callers need to branch on that distinction.

### Exception subclasses preserve failure distinctions

Create a specific checked exception subclass when callers or diagnostics need to distinguish
failure reasons. For example: subclass `BadPacketException` for distinct malformed-packets rather than flattening them into a generic packet error or inspecting
message strings. Preserve an existing subtype when forwarding it through an asynchronous API.
When translating an exception, retain the original exception as the cause, including its stack
trace; do not construct a replacement from only `getMessage()`.

Expected I/O failures may allow another routing candidate to be tried. Unexpected exceptions
already delivered by a child future must propagate to the enclosing future, keeping their
original type and cause, rather than becoming an ordinary no-route/offline result.

---

## Invoker-Confined Asynchronous State

Choose promises for asynchronous result composition, particularly to keep the EDT responsive;
do not introduce them merely because code runs in the background. A `PromiseFuture` API used only
by workers, and especially `PromiseFuture<Void>`, needs a concrete justification. Ordinary worker
threads, synchronized state, callbacks and explicit `start()`/`cancel()` lifecycles are appropriate
for ongoing operations and file stores. A worker may wait on an existing promise-based API at a
subsystem boundary. Distinguish making a result moot from stopping an operation: a preparation
result must not retain cancellation ownership of a transfer after setup hands it off.

Prefer simple cancellation that makes a result moot over extra machinery to stop the worker
sooner. Prompt socket closure or thread interruption is optional unless the operation requires
it; normal resource cleanup and concurrency limits must still hold. See
[Cancellation: prioritize simplicity](myster-important-patterns.md#cancellation-prioritize-simplicity).

For operations using promise composition that discover more work as they run, prefer an actor-style state
object confined to one subsystem `Invoker`. Mutable search/crawl state and ordinary promise
completion handlers all run on that invoker, so the state object does not also need synchronized
methods.

- Name an `AsyncTaskTracker` variable or field `taskTracker` or `asyncTracker` but not `tasks`.
  It owns dynamically created child promises, cancellation propagation, and natural-exhaustion detection.
- Call `AsyncTaskTracker.doAsync(...)`, mutate actor state, and process ordinary completion
  listeners only on the actor invoker.
- Use ordinary promise listeners for application state. `addSynchronousCallback(...)` bypasses
  invoker confinement and is reserved primarily for low-level promise wrapping and composition.
- Connect an enclosing promise with `AsyncTaskTracker.create(context, invoker)` so cancellation of
  the outer operation makes all child work moot. `AsyncTaskTracker.cancel()` is safe from any
  thread and marshals child cancellation to its invoker.
- On successful early completion, publish the outer result first and then call
  `taskTracker.cancel()` to make outstanding and subsequently observed child results moot.
- Do not count an overall deadline as a child task: doing so prevents natural exhaustion until the
  deadline fires. Track the deadline separately on the enclosing context, dispatch its state change
  onto the actor invoker, and cancel it explicitly on normal completion.
- `AsyncTaskTracker` does not signal done when no child was ever started. Fast-return when the
  initial candidate/work set is empty.

`PromiseFuture.withInvoker(...)` is the standard boundary adapter when a child promise may already
have an invoker. It deliberately does not always allocate: it returns the same future for a matching
invoker, assigns an invoker when absent, and returns a cancellation-linked wrapper when replacing a
different listener-dispatch context.

---

## Access Lists as Canonical Metadata

**Pattern**: For types that have access control, the `AccessList` file on disk is the single
authoritative source of truth for all metadata (name, description, extensions, policy, public key).
Java `Preferences` stores **only** the enabled/disabled flag per type — nothing else.

**Rule**: Never duplicate access list metadata into `Preferences`. If you need type metadata at
runtime, load it from `AccessListManager`.

**Ownership / edit gate**: Whether the current machine can edit a type is determined solely by
the presence of an admin key file at `{PrivateDataPath}/AccessListKeys/{mysterType_hex}.key`.
There is no separate "isOwner" flag anywhere else. `AccessListKeyUtils.hasKeyPair(type)` is the
check to use.

**Singleton**: There is exactly one `AccessListManager` instance in the application, created in
`Myster.java` before `DefaultTypeDescriptionList`. Never `new AccessListManager()` anywhere else.

### Forward-Compatible Access-List Operations

**Rule**: Every newly introduced access-list operation must length-frame its payload by writing a
4-byte payload byte count followed by exactly that many opaque bytes. The operation-specific
fields live inside that frame.

`BlockOperation.deserialize(...)` sends an unrecognized operation to `UnknownOp`, which expects
this framing so it can skip, retain, and later reserialize the payload without understanding it.
Writing an unframed payload such as a bare `writeUTF(...)` value for a new operation would make the
advertised older-reader compatibility unsafe. Existing canonical operations predate this rule and
are not rewritten merely to adopt it.

Before merging a new operation, add a compatibility test that treats it as unknown, round-trips it
through `UnknownOp`, and proves that the serialized bytes are unchanged.

Register each canonical payload reader in the immutable `OpType`-to-deserializer map beside
`BlockOperation`. Use a method reference whose checked functional interface accepts the current
`DataInputStream`; do not extend deserialization with a linear `if`/`else` type-dispatch chain.
An absent map entry follows the existing `UnknownOp` path.

---

## Prefs-Based Enabled/Disabled Index

When a subsystem already has authoritative item metadata elsewhere and Preferences only indexes
which items are enabled, store only the item identifier (as the node name) and the `enabled`
boolean. For custom types, all other metadata lives in the access-list file. This rule describes
that index; it does not prohibit other bounded, compact features from storing their complete records
in Preferences.

```
CustomTypes/
  {mysterType_hex}/    ← node name is the unique identifier
    enabled = true     ← the ONLY key written here
```

Old prefs nodes that contain extra keys from a previous implementation are silently ignored
on read. Missing access list → delete the stale prefs node; log a WARNING; skip.

---

## Collection Helpers

When a helper builds a collection or map, prefer returning the result to modifying
a caller-supplied output collection.

Prefer `com.general.util.Util.filter` and `Util.map` over the Java stream API for simple
filter and map operations. They are more concise and faster for typical Myster collection sizes.

```java
// Preferred
List<ServerPickerItem> filtered = Util.filter(allItems,
        item -> term.isEmpty() || item.getServerName().contains(term));

// Avoid for simple cases — too verbose
List<ServerPickerItem> filtered = allItems.stream()
        .filter(item -> term.isEmpty() || item.getServerName().contains(term))
        .toList();
```

Use streams only when you need operations not covered by `Util` (e.g. `flatMap`, `reduce`,
`collect` to a non-list type).

---

*Last updated: August 2026*
