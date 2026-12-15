# Myster text chat — requirements specification

**Revision:** 0.11 — 5 December 2026\
**Readiness:** Ready with assumptions for epic design; not an approved or scheduled release baseline.\
**Scope:** Persistent hosted text chat, server-scoped connected-people lists, shared community/room foundations, and prioritized text-chat extensions.\
**Companion:** [Live voice/video chat requirements](voice-video-chat.md), scoped separately.

## 1. Intent and sources

Make a Myster server a place for ongoing text conversations. The server's existing
identity identifies the community. Participants use their Myster node identities.
Rooms can be organized into nested chat groups of their own, entirely separate
from shared-file folders.

Text is asynchronous and persistent. People can return, find where they left off,
and continue. The text-chat MVP uses public shared rooms; privileges, roles, and
configurable access restrictions are Should-haves that can follow working chat.
Private one-to-one and ad hoc group conversations are separate Should-haves.

Each server has its own list of people currently connected to chat. Users can display
that list independently of the selected text room. Myster has connections to particular
servers, rather than one network-wide connected or available status. For this list a
person is connected or absent; permission to access a server and previous visits do
not establish a current connection.

This document owns text chat and the shared community identity, room hierarchy,
discovery, and optional access-control requirements. [Live voice/video](voice-video-chat.md)
has its own requirement list and scope decisions (U11). Text chat can be evaluated
and delivered without live audio/video. When live media is included, it remains
attached to the same rooms under REQ-029 in the companion document; the split does
not introduce a separate room hierarchy.

This specification defines product outcomes, not architecture or implementation
steps. Jabber and Slack comparisons describe behavior; they do not mandate XMPP,
interoperability with those products, or their entire feature sets.

### Sources and authority

- **U1:** Maintainer's initial dictated specification, 10 November 2026.
- **U2:** Maintainer's Q-001 clarification, 11 November 2026: inherited whitelists,
  individual grants, people-groups, roles, and Myster-wide access harmonization.
- **U3:** Maintainer's answers to Q-002–013, 11 November 2026: chat moderation versus
  server administration; unified rooms; private conversations as Shoulds;
  notifications, deletion, content, search, read state, scheduling, and media controls.
- **U4:** Follow-up clarification, 11 November 2026: replies have **one level only**.
  Opening a thread as a separate conversation does not create another reply level.
- **U5:** REQ-021 confirmation, 11 November 2026: Unicode support with UTF-8 as the
  standard encoding is a Must.
- **U6:** Maintainer's role clarification, 14 November 2026: user-defined named
  sets of privileges are Musts. Assigning privileges to a user/CID must support
  individual privileges, one or more roles, and their combination.
- **U7:** Maintainer's group clarification, 14 November 2026: Unix-style groups of
  users/CIDs are excluded for the foreseeable future. Assigning roles provides
  the intended shared-privilege capability.
- **U8:** Maintainer's privilege-system scope clarification, 14 November 2026:
  privileges and roles are general Myster capabilities, not restricted to chat.
  Chat is the first consumer; the system can also support other resources.
- **U9:** Maintainer's MVP scope revision, 14 November 2026: move all Must-level
  privileges, roles, and access-control requirements to Should. The MVP focuses on
  working chat without requiring the privilege system first. U7's user-group
  exclusion and U8's general Myster scope remain applicable to the later feature.
- **U10:** Maintainer's terminology correction, 18 November 2026: CID is the
  existing connecting server identity; the earlier abbreviation was a dictation error.
- **U11:** Maintainer's scope split, 18 November 2026: separate text chat from
  voice/video chat into two documents so their features can be balanced independently.
- **U12:** Maintainer's unread-navigation addition, 18 November 2026: a button
  to move to the next set of unread messages in a conversation the user can access
  is a Must; ignoring selected conversations for this feature is a Could.
- **U13:** Maintainer's link-target requirement and priority clarification,
  18 November 2026: each message and conversation should have a UUID so
  `myster://` URLs can link to them. This is a Should.
- **U14:** Maintainer's connected-people requirement, 5 December 2026: displaying
  each server's currently connected people is P1 / Must. Only an open chat connection
  qualifies; file-transfer or other service connections alone do not. The list excludes
  disconnected people, including those with access or previous visits. Status is binary
  and specific to that server, with no network-wide availability state. Text-room
  selection does not determine membership; a future voice-participant list belongs
  to the room's live conversation. The maintainer requested this specification update.
  A client command returns the complete connected-people list in its response;
  subsequent connect/disconnect events identify the person. Each person object
  contains their CID and name.
- **U15:** Maintainer's person-icon command and priority, 5 December 2026: a client
  can request an icon representing someone, specifying a square size up to 128 pixels
  and the formats it understands. Icons use 32-bit image data, usually PNG-encoded.
  The maintainer confirms this as a Should enhancement, separate from the P1 / Must roster.
- **E1:** [Resource-link design](../design/Myster%20Resource%20Links.md) and
  [implementation summary](../impl_summary/myster-resource-links.md). Server-only,
  type, and file destinations already exist; chat destinations are additional work.
- **E2:** [Codebase structure](../codebase-structure.md), including existing identities,
  discovery, types, and file access control.
- **E3:** [Deferred private-type join requests](../plans/private-types-access-lists-milestone6.md).
  Related messaging context, not an added approval-inbox requirement.
- **E4:** Existing [access-list roles](../../src/main/java/com/myster/access/Role.java)
  and [type-access policy](../../src/main/java/com/myster/access/Policy.java).
  MEMBER/ADMIN and public/member file access are foundations to investigate;
  they do not establish a general named privilege-bundle system across Myster.

Later user clarifications supersede earlier wording. U11 separates the two feature
baselines without changing their existing priorities.
Existing Myster identity and federation capabilities remain existing context;
the optional new text-chat outcome is cross-host chat.

## 2. Vocabulary, success, and priorities

| Term | Meaning |
|---|---|
| Host / community server | The Myster server hosting these conversations. Its identity is the community identity. |
| Participant / member | A person represented initially by one existing server identity, identified by its CID. No separate chat account system is requested. |
| Connected person | A participant with an open chat connection to the particular host. This is current connection state, not access-list membership, visit history, or network-wide availability. |
| Chat group | An organizational container for rooms or further chat groups. “Folder” in earlier drafts was an analogy, not a shared filesystem folder. Final UI naming is undecided. |
| Chat room / area | A persistent text conversation location in the chat hierarchy. The live-media companion uses this same room identity when voice/video is included. |
| Private conversation | Optional persistent one-to-one or ad hoc group messaging within a host; not a global inbox. |
| Reply thread | A sub-conversation attached to a top-level message. Messages can be added within it, but cannot spawn replies-to-replies. |
| Owner | The host operator. Server administration is distinct from chat moderation. |
| Moderator / chat admin | Someone with admin permission in the relevant chat scope. This does not confer server administration or authority to delegate server powers. |
| Permission rule | A whitelist at a chat group/room scope, listing identities and their read, write/post, and optional chat-admin grants. |
| Role | A user-defined, named set of privileges that can be assigned to an identity alongside other roles or individual privileges; not a collection of people. |
| Privilege system | Myster's general model for privileges, named roles, and their assignment to users/CIDs. Chat is its first consumer; other resources can use the same concepts. |

Success for the core text-room experience means participants can exchange and
retrieve text, resume with host-maintained unread state, use a button to reach the
next unread messages in a readable conversation, search a conversation, and display
the current host's connected-people list.
Configurable access restrictions, privileges, roles, private conversations, richer
content conveniences, and cross-host chat do not have to precede these outcomes.
Live audio/video has separate success evidence in the companion document.

Existing participant identities, message authorship, per-identity read state, and
authors editing/deleting their own messages remain core behavior. They do not
require a configurable privilege or role system. When a Should access-control or
private-conversation feature is included, its stated restrictions apply to all
relevant content, search, media, and links; deferral does not permit bypassing an
implemented restriction.

**MoSCoW priorities express relative importance, not delivery phases (U3).** Design
may include an easy Should alongside a related Must, or split large work into
separate projects. A Must that cannot be delivered requires an explicit scope or
priority renegotiation. No priority is silently changed to fit implementation cost.
Could means optional value, not a prohibition; Won't this time is an explicit
exclusion. No fixed phase-one/phase-two/phase-three mapping is implied.

Priorities below apply to the text-chat baseline. The companion's live-media Musts
apply to its own scope; they are not prerequisites for delivering text chat.
Separating the documents does not demote those Musts or prescribe delivery order.
No room capacity, attachment size, or storage-capacity numbers have been supplied.

**Explicit** means the user assigned the priority. **Proposed** means the outcome
was requested but its priority remains an author proposal. Rows default to U1;
U2–U15 markers identify revisions or additions. Stable requirement IDs are never
renumbered or reused. Dependencies identify product prerequisites, not work order.
Acceptance evidence below describes observable behavior, not completed testing.

REQ-029–030, REQ-032–033, REQ-050–052, and REQ-056–062 are owned by
[the live-media baseline](voice-video-chat.md#3-requirements). All other existing
REQ-001–079 are owned here, including REQ-031's independence of text from live
participation. Each requirement has one authoritative row; gaps in numbering
reflect the split, not removed requirements.

## 3. Requirements

### 3.1 Identity, access, and administration

Privileges and configurable access control are Shoulds, not prerequisites for MVP
chat. The later privilege system is general to Myster, with chat as its first
consumer. It supports named privilege bundles and individual privileges, one or
more roles, or both assigned to a user/CID. Multiple users can receive the same
role; there is no separate Unix-style user-group feature for the foreseeable
future. Chat rules distinguish read, write/post, and chat-admin grants. Moderation
applies to chat; broader server authority is a separate distant Could.

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-001 | Must — Proposed | **Server is community identity.** Opening a community uses the host's existing identity; no separate community identity creation is required. | None | A-001 |
| REQ-002 | Must — Proposed; U9 preserves identity scope | **Existing participant identities.** Message authorship and participant identification use existing Myster node identities, not separate chat accounts. The later access-control feature assigns grants to those same identities. | REQ-001 | A-001 |
| REQ-003 | Could — Explicit | **Multiple community identities.** A host may later offer more than its single community identity. Demonstrate creating/selecting distinct identities if included. | REQ-001 | Q-011 |
| REQ-004 | Should — Explicit; U9 revises former Must | **Separate read/post and file access.** A member can read without posting; unauthorized reads/posts fail. A file grant alone supplies no chat grant. | REQ-002, REQ-011 | Q-001 |
| REQ-005 | Should — Explicit; U9 revises U2/U3 priority | **Public default and inherited whitelists.** Use the closest rule at or above the target chat group/room. It replaces the parent's complete whitelist/grants. With no applicable rule, access is public. Demonstrate the inheritance examples below. | REQ-004, REQ-011 | Q-001, Q-013 |
| REQ-006 | Should — Explicit; U9 revises U2 priority | **Manage individuals and access.** The owner can add known identities and grant/revoke scoped chat access, including a root-level grant. Removing an identity from the effective whitelist prevents subsequent access under that rule. | REQ-002, REQ-005, REQ-008 | Q-001 |
| REQ-007 | Should — Explicit; U9 revises U2/U6 priority | **Individual grants.** A rule can assign individual privileges directly to a user/CID, including different read, write/post, and optional chat-admin grants for different identities. Direct grants can be used alone or alongside role assignments under REQ-045. | REQ-004 | Q-002 |
| REQ-008 | Should — Explicit; U9 revises U3 priority | **Owner chat authority.** The owner can control chat access and act as the room moderator. Ordinary participants cannot perform actions requiring chat-admin permission. This does not require additional server administrators. | REQ-001, REQ-002 | Q-002 |
| REQ-009 | Should — Explicit; U3 scope, qualified by U9 | **Scoped chat moderators.** Granting chat-admin permission lets a person moderate that chat scope. It confers no server administration, room removal, or automatic right to appoint further administrators. Owner moderation is separately covered by the Should REQ-008. | REQ-005, REQ-007, REQ-008 | Q-002 |
| REQ-045 | Should — Explicit; U9 revises U6 priority | **Define and assign reusable roles.** The user can define a set of privileges, give it a name, and reuse it as a role. When assigning privileges to a user/CID, they can select individual privileges, one role, multiple roles, or a combination of direct privileges and roles. Demonstrate each assignment option and the resulting privileges, including reuse of a named role for multiple identities without redefining its bundle. A role is not a collection of people. | REQ-007 | None |
| REQ-046 | Should — Explicit; U9 revises priority, U8 scope retained | **General Myster privilege system, chat first.** Privileges, roles, and user/CID assignments are reusable across Myster resources; they are not limited to chat operations. Chat is the first consumer. Acceptance demonstrates the model can express distinct grants for chat and another resource, such as files, without a separate role or user-group system. A chat grant does not automatically grant unrelated resource access. Delivery of additional resource integrations or migration of existing file-access controls is not required by this initial chat scope; reuse/migration belongs to design. | REQ-004, REQ-007, REQ-045 | E4; reuse/migration is design work. |
| REQ-047 | Should — Explicit; U3 | **Moderator message removal.** A chat moderator can soft-delete another person's message. Ordinary readers cannot see its removed content; the retained content is not hard-deleted by this action. Moderator access to the retained copy is still undecided. | REQ-008, REQ-010 | Q-006, Q-016 |
| REQ-048 | Should — Proposed priority; U3 | **Chat kicks and bans.** A chat moderator can remove a participant from the relevant chat session and ban further participation in that chat scope. These actions confer no server-wide authority. | REQ-008, REQ-010 | Q-017 |
| REQ-074 | Could — Explicit, distant; U3 | **Additional server administrators.** Server administration by someone other than the owner may be explored later. Acceptance would demonstrate specifically agreed server powers; they are deliberately unspecified now. Chat-admin permission alone never satisfies this requirement. | REQ-001 | Q-018 |

#### Confirmed behavior for Should access controls

The following inheritance rules apply when REQ-005 is delivered; implementing
whitelists is not a prerequisite for public MVP rooms.

A local rule replaces the whole inherited rule. A group/room without a local rule
inherits its nearest ancestor's rule; it does not become public under a restricted
parent. Root-level rules follow the same model. Initial rows identify individuals
and their particular grants, rather than granting all listed users the same rights.

| Configuration | Effective outcome |
|---|---|
| No local rule and no ancestor rule. | Public access. |
| `Vintage` grants Alice read/write and Bob read only; descendants have no local rules. | The whitelist and distinct grants apply throughout the subtree; unlisted identities have no access there. |
| `Vintage/Repairs` has a rule granting only Carol read/write. | Carol receives those grants; Alice and Bob get no inherited access to this subtree. |
| `Vintage/Repairs/Parts` has no local rule. | It inherits Carol's rule from `Repairs`. |
| A sibling of `Repairs` has no local rule. | It still inherits Alice and Bob's grants from `Vintage`. |

Removing a local rule restores the nearest remaining ancestor rule, or public
access if none remains. Revoking a grant is distinct from imposing a ban. Navigation
to a permitted child under a restricted parent must preserve the child grant
without exposing the parent's restricted content; presentation belongs to design.

Rationale: the MVP establishes working chat before configurable privileges and
access controls. Direct grants, reusable roles, owner controls, and moderation can
follow as Shoulds. When introduced, shared privileges are assigned through roles
and the privilege model supports use beyond chat. These features retain their
acceptance behavior without becoming prerequisites for core rooms.

### 3.2 Rooms, persistence, private conversations, and threads

REQ-078 includes U14's protocol constraint: a client requests the complete current
list with a command and receives it in that command's response. Connect/disconnect
events notify clients as people come and go. List entries and the person object in
each event contain CID and name. Demonstrate an initial full response followed by
both event kinds updating the displayed list. Exact operation names and wire encoding
belong to design.

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-010 | Must — Proposed; U9 removes access-control prerequisite | **Hosted room conversations.** Participants exchange text in a chosen host's public room; other participants can read it. If the Should access controls are included, the room enforces those restrictions. | REQ-011 | None |
| REQ-011 | Must — Explicit; U3 | **Independent chat hierarchy.** Nested chat groups contain groups and rooms. Demonstrate navigation through several levels, with no requirement to create or reuse shared-file folders. | REQ-001 | Q-013 |
| REQ-012 | Must — Explicit; U3 | **Persistent history, no automatic purge initially.** Text survives later visits and a normal host restart. History and stored images do not disappear due to age. Explicit deletion follows REQ-018, REQ-047, and REQ-066. | REQ-010 | Q-006 |
| REQ-031 | Must — Explicit | **Asynchronous text independent of live presence.** A member can read/post text without joining the live portion. A live text-reader roster is not required. REQ-078 separately requires the server-wide chat-connection list. | REQ-010, REQ-012 | None |
| REQ-078 | Must — Explicit; U14 (P1) | **Server-scoped connected-people list.** Users can display each host's current list of people with an open chat connection, updated as they connect/disconnect. A person is connected or absent for that host; no global Myster availability state is introduced. Changing text rooms alone does not change this list. People with access but no chat connection and previous visitors are absent; file-transfer-only connections do not qualify. Demonstrate live connection changes and independent rosters across two hosts. | REQ-001, REQ-002, REQ-010 | Q-025 |
| REQ-079 | Should — Explicit; U15 | **Person-icon retrieval.** A client can send a command for a person's 32-bit icon, requesting a square size no greater than 128 pixels and listing the image formats it understands. The response uses an understood format; PNG is the usual encoding. Demonstrate a requested supported size/format, independent of loading the CID/name roster. Exact encoding, absent-icon behavior and no-common-format handling belong to design. | REQ-002, REQ-010 | None |
| REQ-013 | Should — Explicit | **Configurable retention.** A configured age can expire/delete history if this feature is included. Without it, history simply remains stored. It is not a prerequisite for persistence. | REQ-012 | Q-019 |
| REQ-014 | Should — Explicit; U3 revises proposed Must | **Persistent one-to-one private conversations.** Two members can exchange private text and reopen that conversation on the same host. Unrelated ordinary members cannot read it. No global or cross-host inbox is required. | REQ-002, REQ-004, REQ-012 | Q-004 |
| REQ-015 | Should — Revised with REQ-014; U3 | **Returning private-message recipients.** If private conversations are included, new messages remain indicated when the recipient next opens that host. Core room unread behavior is independently required below. | REQ-014, REQ-053, REQ-054 | Q-004, Q-005 |
| REQ-016 | Must — Explicit; U4 confirms | **One reply level.** A top-level message can start an attached conversation. Participants can open it as a separate conversation and add messages within it. They cannot start nested replies to those replies. The parent conversation need not remain visible while viewing the thread. | REQ-010, REQ-012 | Q-007, Q-014 |
| REQ-017 | Could — Explicit; U4 retains original scope | **Deeper replies.** Replies-to-replies may be supported later. If included, demonstrate an additional reply level and its relationship. This is not required for opening a first-level thread. | REQ-016 | Q-014 |
| REQ-018 | Must — Explicit; U3 | **Hard-delete own messages.** An author can delete their message; its actual content is hard-deleted and cannot be recovered through moderator views. Image cleanup follows REQ-066; a structural deleted-message indicator may remain under REQ-070. Editing is separately preserved in REQ-071. | REQ-002, REQ-010, REQ-012 | Q-006 |
| REQ-049 | Should — Explicit; U3 | **Ad hoc private group conversations.** Members can bring several people into a persistent private conversation on the same host. This is distinct from one-to-one messaging and from a public/restricted shared room. Unrelated ordinary members cannot read it. | REQ-002, REQ-004, REQ-012 | Q-004 |
| REQ-067 | Must — Explicit; U3 | **Discover reply conversations.** Members can tell which messages have reply threads and get an idea of the threads within a chat, at least through visible reply indicators while browsing messages. Each thread can be opened as a conversation; a separate thread index or exact aggregate counter is not prescribed. | REQ-016 | Q-007 |
| REQ-068 | Should — Proposed priority; U3 | **Mark important conversations.** A member can flag a conversation, including a reply conversation, as important and recognize that flag later. No particular UI or shared-versus-personal flag policy is prescribed yet. | REQ-010, REQ-016 | Q-020 |
| REQ-070 | Must — Explicit; U3/U4 | **Deleted parents preserve replies.** Deleting a thread's parent leaves a deleted-message indicator and all its replies accessible. Both author hard deletion and moderator soft deletion have this visible structure; the difference is retention of the underlying parent content. | REQ-016, REQ-018 | Q-006, Q-007 |
| REQ-071 | Must — Proposed, carried forward from REQ-018 | **Edit own messages.** An author can edit their own text message and later readers see the updated content. No authority to edit someone else's message is conferred. | REQ-002, REQ-010, REQ-012 | None |

Persistence, one-level threads, self-deletion, and navigable reply conversations
support the core room experience. Private one-to-one and private group messaging
are independently prioritized Shoulds. Their initiation/owner-access policy can be
settled for those extensions without blocking shared rooms.

For moderator removal, soft-deleted content is hidden from ordinary users and
retained, possibly accessible to moderators later. For author deletion, the content
is hard-deleted, including its stored images. A deleted-message indicator preserves
thread structure without preserving that author's deleted message body. Moderator
soft-deletion behavior is conditional on the Should removal feature being included;
it does not promote that feature to Must.

### 3.3 Content, formatting, and search

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-019 | Must — Explicit; U3 | **Paste URLs.** Members can paste a URL into a message and recipients can open its destination. A graphical preview is a separate Should. | REQ-010 | Q-008 |
| REQ-020 | Must — Explicit; U3, U9 removes access-control prerequisite | **Paste images.** Copying an image and pasting it into the chat attaches it to the message on the host; readers can view it now and in stored history. A file-picker upload control is not required for this path. If access controls are included, images follow the conversation's restrictions. | REQ-010, REQ-012 | Q-008 |
| REQ-021 | Must — Explicit; U5 | **Unicode and emoji, UTF-8 standard encoding.** Chat text supports Unicode, including emoji, and uses UTF-8 as its standard encoding for transmission and persistent storage. Representative non-ASCII text and emoji survive sending, storage, and reopening without corruption, subject to available client rendering. | REQ-010, REQ-012 | None |
| REQ-022 | Must — Explicit; U3 confirms | **Bold, italic, underline.** Members can compose and read all three formats. Underline is confirmed, not a transcription guess. | REQ-010 | Q-009 |
| REQ-023 | Should — Explicit; U3 confirms | **Bullet lists.** Members can compose/read bullets. Plain text is the workaround if omitted. | REQ-010 | Q-009 |
| REQ-024 | Could — Explicit; U3 confirms | **Tables.** Members can compose/read tables if included; tables are optional, not an inferred Must. | REQ-010 | Q-009 |
| REQ-025 | Should — Explicit | **Emoji picker.** A picker inserts Unicode emoji; pasting or OS input remains sufficient without it. | REQ-021 | None |
| REQ-026 | Should — Explicit | **Mentions.** Mentioning a member gives that member a distinct indication in the relevant conversation. Complex mention rules are not required. | REQ-002, REQ-010 | Q-005 |
| REQ-027 | Must — Explicit; U3, U9 removes access-control prerequisite | **Search one conversation.** Search a selected room or reply conversation's text history and locate a matching message. If access controls or private conversations are included, search respects their restrictions and exposes no unreadable conversation content. | REQ-012, REQ-016 | Q-010 |
| REQ-028 | Should — Explicit; U3 | **Search across selected histories.** Choose a scope covering multiple rooms and/or reply conversations on the current host and find readable matching messages across that scope. Searching each conversation separately is the workaround. | REQ-027 | Q-010 |
| REQ-063 | Should — Explicit; U3 | **Rich link previews.** A URL such as a YouTube link can show a small representative preview/thumbnail. A player or embedded playback is not required. This is separate from the Must URL/title outcome. | REQ-019, REQ-072 | Q-008 |
| REQ-064 | Should — Explicit; U3 | **File-picker uploads and arbitrary attachments.** An upload control can attach images, text files, or other arbitrary file data to a message, subject to a file-size limit. Authorized recipients can retrieve an accepted attachment; oversized attachments are refused. No size value has been chosen. | REQ-004, REQ-010, REQ-012 | Q-008, Q-021 |
| REQ-065 | Must — Explicit; U3 | **Rich-text composition.** Formatting uses a rich-text editor, not a user-entered markup authoring mode. Demonstrate composing formatted text through editor controls without formatting syntax; storage representation and implementation toolkit remain design choices. | REQ-022 | Q-009 |
| REQ-066 | Must — Explicit; U3 | **Stored-image lifecycle.** Stored images persist without automatic purge. Author hard deletion deletes the message's stored images; moderator soft deletion, if included, retains them while hiding them with the removed message. | REQ-012, REQ-018, REQ-020 | Q-006 |
| REQ-072 | Must — Explicit; U3 | **URL titles.** A pasted URL has an associated title visible somewhere in its message presentation. Demonstrate a titled link without requiring the graphical preview feature. Handling an unavailable external title is a design detail to specify. | REQ-019 | Q-008 |

Plain pasted links with titles and pasted images are core capabilities. Preview
artwork, arbitrary uploads, lists, and the emoji picker can be added opportunistically.
Search is host-local; a thread is itself a searchable conversation. Searching a
parent plus other conversations/threads is cross-conversation search, a Should.
Private-message search adds no initial requirement because private conversations
are not part of the core room scope.

### 3.4 Read state, history, and notifications

Read/unread state is authoritative on the host, initially per connecting identity.
It is not merely remembered by the local client. Real-time desktop notifications
are limited to hosts whose client/chat window is currently open; no background
notification infrastructure for closed hosts is required.

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-053 | Must — Explicit; U3 | **Host-maintained read state.** The host tracks what each connecting CID has seen/read. Reconnecting as that identity preserves its read position without depending only on local client state. | REQ-002, REQ-012 | Q-010 |
| REQ-054 | Must — Proposed priority; U3 | **Unread and read-position indicators.** A person can identify rooms/conversations with unread messages and where they previously left off. Reading further updates the host's tracked state. | REQ-053 | Q-005 |
| REQ-055 | Must — Proposed priority; U3 | **Resume history with context.** On reconnect, show unread conversation history with some preceding context. On the first visit, with no prior read state, open at the end of the conversation instead of starting at the oldest message. This does not silently mean all older messages have been read. No context-message count is prescribed. | REQ-012, REQ-053 | Q-010, A-006 |
| REQ-075 | Must — Explicit; U12 | **Next unread button.** A button takes a participant to the next set of unread messages in a conversation they can read, switching conversations when necessary. Demonstrate successive uses reaching unread sets in readable rooms and reply conversations, skipping conversations without unread messages and excluding conversations the participant cannot read. When no eligible unread messages remain, indicate that there are none. The button works without the optional ignore feature. | REQ-010, REQ-016, REQ-053 | A-006, A-008 |
| REQ-076 | Could — Explicit; U12 | **Ignore conversations for unread navigation.** A participant can exclude selected conversations from REQ-075's navigation and include them again. Demonstrate an ignored conversation with unread messages being skipped while other eligible conversations remain reachable, then becoming eligible again when no longer ignored. This exclusion applies only to unread navigation; ignoring or skipping a conversation does not itself mark its messages read, change access, or mute mention notifications. | REQ-075 | A-008 |
| REQ-069 | Should — Proposed priority, future; U3 | **Conceptual-person CID grouping.** Several identities can represent the same conceptual person, with shared read/unread state on a host. Demonstrate reading under one grouped CID and observing that position under another. Initial per-CID tracking works without grouping. | REQ-002, REQ-053 | Q-023 |
| REQ-073 | Should — Proposed priority; U3 | **Mention desktop notifications and opt-out.** A direct mention can produce an OS toast while that host's chat/client window is open and notifications are enabled. A preference disables these alerts. No real-time toast is generated for a closed host. Mention support remains a Should; this adds no always-on push service. | REQ-026 | Q-005, A-007 |

Mentions/desktop alerts can be deferred while read state and unread indicators
still provide the core return-to-room experience. Private-message notification
REQ-015 is an extension using these foundations, not a Must dependency on private chat.

Unread navigation uses the host-maintained read state and considers only readable
conversations. A-008 proposes current-host scope, including private conversations
when those optional features are included. Traversal order and the boundary of a
"set" of unread messages are design choices; no batch size is prescribed. Read
state follows the existing seen/read rules. The optional ignore selection filters
this navigation without becoming a prerequisite for the Must button.

### 3.5 Discovery and links

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-034 | Must — Proposed | **Existing discovery/bookmarks.** Find hosts through the existing tracker/type mechanism and bookmark them as today, without a separate community directory. | REQ-001 | A-003 |
| REQ-035 | Must — Proposed | **Server URL.** A shareable Myster URL opens/connects to the chosen server without creating a new front page. Reuse E1's existing server destination where sufficient. | REQ-001 | None |
| REQ-036 | Must — Proposed; U9 removes access-control prerequisite | **Room URL.** A URL identifies a room on a host and takes its recipient there. If access controls are included, the URL neither grants access nor bypasses the room's restrictions. | REQ-011, REQ-035 | Q-001, Q-013 |
| REQ-077 | Should — Explicit; U13 | **UUIDs and direct links for messages and conversations.** Each message and conversation has a stable UUID so a shareable `myster://` URL can identify and open that conversation or locate that specific message within it. This includes reply messages and reply conversations, and private conversations when included. Demonstrate distinct UUIDs and links reaching the intended targets, with the same UUIDs and links still usable after reopening history and a normal host restart. If access restrictions are included, links respect them and do not grant access. | REQ-010, REQ-012, REQ-016, REQ-035 | E1; UUID version and URL syntax belong to design. |
| REQ-037 | Could — Explicit; U3 | **Cross-host chat.** A person in one hosting context can communicate with a person in another. If included, demonstrate delivery across hosts. It is optional, expected to be later work, and not required for hosted rooms. Existing Myster identity/federation facilities are not removed or declared absent. | REQ-001, REQ-002 | Q-011 |

Tracker/bookmarks are sufficient discovery. Cross-host chat stays a Could, not a
Won't, and must not become a prerequisite for core room messaging.

REQ-077 adds UUID-based addressing for chat objects and direct message/conversation
links as a Should. REQ-036 retains its existing Must priority for room URLs without
depending on this Should. UUID version, generation, and URL syntax belong to
design. Server identity continues to use the existing CID. Links follow the
existing message-deletion rules and cannot restore hard-deleted content.

### 3.6 Exclusions

Acceptance evidence for exclusions is a scope review: no required product flow or
implementation dependency introduces the excluded behavior. These have no enabling
dependencies. Explicit exceptions are listed so unrelated exclusions do not defeat
newly confirmed requirements.

| ID | Priority / source | Excluded outcome and rationale |
|---|---|---|
| REQ-038 | Won't this time — Explicit; U1 | Subscriptions and monetization; not part of the requested chat service. |
| REQ-039 | Won't this time — Explicit; U1 | Bots, automation, and webhooks; no general integrations platform. |
| REQ-040 | Won't this time — Explicit; U1, qualified by U3 | General AI features and embedded games. The specific transcription Could [REQ-051](voice-video-chat.md#33-transcription) is an exception; it does not authorize other AI features. Its implementation technology is not prescribed. |
| REQ-041 | Won't this time — Explicit; U1 | Enterprise administration/analytics. The server-admin Could REQ-074 is not an enterprise administration suite. |
| REQ-042 | Won't this time — Explicit; U1/U2, qualified by U6/U8/U9 | Fine-grained permission systems beyond the agreed grants and named privilege bundles. Inherited whitelists, reusable roles, and the general Myster privilege system remain Shoulds under REQ-005 and REQ-045–046. |
| REQ-043 | Won't this time — Explicit; U1 | Community recommendations, rankings, or new discovery infrastructure; existing discovery is sufficient. |
| REQ-044 | Won't this time — Explicit; U7 supersedes U2/U3 | **Unix-style user groups.** No separate named collections of users/CIDs with group membership and group-level grants for the foreseeable future. Shared privileges are provided by assigning roles to individual CIDs under REQ-045. Scope acceptance confirms no group-management feature or dependency on user groups is introduced. |

Room removal is not a chat-moderator power (REQ-009). Configuring/owning the server
is distinct from giving someone chat-admin permission. No server-power delegation
is inferred from the moderation features.

## 4. Questions, decisions, and assumptions

The original question IDs are retained with their answers; they are not repeatedly
reopened. Newly deferred optional-feature decisions are separate from resolved
core scope. None currently blocks meaningful design of the core text-chat Must outcomes.
Q-003, Q-012, Q-022, and A-005 moved with their live-media requirements to
[the companion issue register](voice-video-chat.md#4-questions-decisions-and-assumptions).
Q-004 and Q-017 stay here as shared optional-feature questions; the live-media
document links to them.

| ID | Requirements | Answer / current position | Readiness effect |
|---|---|---|---|
| Q-001 | REQ-004–007, REQ-011, REQ-036 | **Behavior resolved U2; priority revised U9.** Public with no applicable rule; nearest full whitelist overrides its parent. Examples in §3.1 apply when the Should access controls are delivered. Hierarchy identity was separated into Q-013. | Resolved; configurable access controls do not block MVP chat. |
| Q-002 | REQ-006–009, REQ-047–048, REQ-074 | **Resolved scope U3.** Chat admin means moderator, not server admin. Message removal, kicks/bans are allowed; room removal and server-power delegation are not. Message removal is explicitly Should. Individual read/post/admin grants remain distinct; broader server administration is a distant Could. | No core blocker. Ban details are Q-017. |
| Q-004 | REQ-014–015, REQ-049–050 | **Scope resolved; policy deferred U3.** One-to-one private text and ad hoc private groups are separate Shoulds. Initiation rules and host-owner access will be decided for those features. No encryption or owner-reading policy is assumed. | Does not block core rooms; resolve before finalizing those optional designs. |
| Q-005 | REQ-015, REQ-026, REQ-053–055, REQ-073 | **Resolved core intent U3.** Host-maintained unread state and visible read position; mention OS notifications only for currently open hosts, with an opt-out. “Open” needs an operational UI definition, not a new background-push requirement. Desktop-alert priority is proposed; see A-007. | No core blocker. |
| Q-006 | REQ-012, REQ-018, REQ-047, REQ-066, REQ-070 | **Resolved U3.** Authors hard-delete message content/images. Moderator removal is a Should and soft-deletes content while retaining images, hidden from ordinary readers. A structural deleted-parent indicator may remain. | Resolved. Optional moderator review is Q-016; retention settings are Q-019. |
| Q-007 | REQ-016–018, REQ-067, REQ-070 | **Resolved U3/U4.** Deleted parents leave an indicator and retain replies. Threads are navigable conversations with reply indicators; the parent need not remain visible. One reply level only. | Resolved; clarification recorded in Q-014. |
| Q-008 | REQ-019–020, REQ-063–064, REQ-072 | **Resolved scope U3.** Paste images to host: Must. Arbitrary file upload control with size limit: Should. Paste URLs with titles: Must. Graphical rich previews: Should, after the user's explicit priority correction. Embedded playback is not required. | No core blocker. Upload limit remains Q-021. |
| Q-009 | REQ-022–024, REQ-065 | **Resolved U3.** Bold/italic/underline and rich-text composition are Musts; bullets Should; tables Could. Users do not need to enter formatting syntax. Internal representation is design work. | Resolved. |
| Q-010 | REQ-027–028, REQ-053–055, REQ-069 | **Resolved U3.** Search/read history is current-host and readable-content only, including threads. Each thread is a conversation; selected cross-conversation search is Should. The host tracks read state per CID initially and provides unread history/context; first visits open at the end. | Resolved; grouping is Q-023. |
| Q-011 | REQ-003, REQ-017, REQ-037 and all priorities | **Resolved U3.** Priorities express importance, not phases. Design schedules opportunistically; inability to deliver a Must requires renegotiation. Cross-host chat is optional, not prohibited. Existing Myster federation/identity is acknowledged. No new blanket compatibility obligation is intended. | Resolved. |
| Q-013 | REQ-005, REQ-011, REQ-036 | **Resolved U3.** Chat groups/rooms have their own hierarchy. They are not shared-file folders. Harmonizing access concepts does not merge these content structures. | Resolved. |
| Q-014 | REQ-016–017, REQ-067 | **Resolved U4.** U3's navigation/nesting wording prompted clarification. The user confirmed one level of replies: top-level messages can open reply conversations; messages inside them cannot spawn deeper reply conversations. Deeper nesting remains Could. | Resolved; no promotion of REQ-017. |
| Q-016 | REQ-047 | **Deferred optional decision.** May chat moderators inspect retained soft-deleted content, and through what authorization/view? U3 says “possibly admins.” | Resolve for a review UI; ordinary-user hiding and retention are already settled. |
| Q-017 | REQ-048 | **Deferred detail.** Define kick/rejoin behavior, ban persistence/duration, and whether a scoped ban prevents text, live access, or both. U3 allows chat kicks/bans but does not specify these details or their priority. | Should-feature refinement; no core blocker. |
| Q-018 | REQ-074 | **Deferred distant scope.** Additional server-admin powers and their assignment model are unspecified. Do not infer them from chat moderation. | Could-feature definition only. |
| Q-019 | REQ-013 | **Deferred optional decision.** Expiry configuration, applicable histories/media, and interaction with explicit deletion need definition if retention settings are delivered. | Should-feature design; no automatic purge initially. |
| Q-020 | REQ-068 | **Deferred optional decision.** Are important-conversation flags personal or shared? Confirm proposed Should priority. | Does not block core thread discovery. |
| Q-021 | REQ-064 | **Unspecified limit.** Arbitrary uploads require a file-size limit; value/configuration has not been chosen. | Set before upload acceptance validation; no invented number. |
| Q-023 | REQ-069 | **Deferred future decision.** Define authorization for grouping identities into one conceptual person and confirm the proposed priority. Existing identity-equivalence facilities should be investigated rather than replaced by assumption. | Per-CID state remains sufficient initially. |
| Q-024 | REQ-004–008, REQ-044–046 | **Resolved U6/U7/U8; priority revised U9.** Privileges, roles, individual grants, inherited access rules, and owner access controls are Shoulds so working chat can precede them. Named bundles and direct/single-role/multiple-role/combined assignments retain their acceptance behavior. Unix-style user groups remain excluded. The later privilege system remains general to Myster, with chat as its first consumer. | Resolved; no MVP dependency on configurable access controls, roles, user groups, or another resource integration. |
| Q-025 | REQ-078 | **Resolved U14.** The roster contains people with an open chat connection to that host. File-transfer/other connections alone, access grants, and past visits do not qualify. Connection status is binary and host-scoped; the same person can be connected to one host and absent from another. Displaying the list is P1 / Must. Future voice participants are a separate room-scoped list under companion REQ-030. | Resolved; snapshot/update consistency, connection-loss detection and multiple-session handling belong to design. |

| ID | Author assumption / interpretation | Status |
|---|---|---|
| A-001 | Normalize dictated “Meister/Maister” to repository spelling **Myster**. CID means the existing connecting server identity, not a newly prescribed wire-format identifier. | Editorial; CID confirmed by U10; exact identity types belong to design. |
| A-002 | “Never deleted” means no automatic expiry, not a prohibition on explicit deletion. | Confirmed by U3; exact author/moderator distinction is now in requirements. |
| A-003 | Preserve existing tracker/type discovery and bookmarks. | Interpretation of U1; no new discovery service. |
| A-004 | Search covers readable current-host content, including reply conversations; no global cross-host search. | Confirmed by U3. |
| A-006 | First-visit scrolling to the end does not itself mark unseen older history read. When displayed content becomes “seen/read” and the exact context amount are design details. | Proposed interpretation of U3's first-visit behavior. |
| A-007 | Desktop toasts inherit a proposed Should priority from the explicit Should mention feature. Their opt-out is part of the same feature. No notifications for ordinary messages or closed hosts are inferred. | Confirm priority during scope review; unread indicators are independent. |
| A-008 | REQ-075 initially considers readable conversations on the current host: rooms, reply conversations, and private conversations when included. REQ-076 filters that same candidate set. Navigation across multiple hosts is not inferred from U12. Traversal order, unread-set boundaries, and storage of optional ignore preferences belong to design. | Proposed host-scope interpretation of U12; no new cross-host or preference-synchronization guarantee. |

Proposed priorities remain proposals, not user approvals. Hard deletion requires
removing the underlying message content and stored images, not merely hiding them;
no additional secure-media-erasure or backup-management feature is inferred.

## 5. Bounded scope and dependency review

| Finding | Requirements | Resolution and owning stage |
|---|---|---|
| Moderation had been conflated with server administration. | REQ-008–009, REQ-047–048, REQ-074 | Corrected in place: chat-admin permission is scoped moderation, not delegated server authority. Message removal Should; kicks/bans priority proposed. Define distant server powers separately. |
| Private messages were initially proposed as Must. | REQ-014–015, REQ-049 | U3 explicitly makes one-to-one/private groups Should. Core unread/history requirements now stand independently in REQ-053–055. Initiation/owner privacy decisions no longer block core rooms. |
| Persistence and explicit deletion are different lifecycle operations. | REQ-012–013, REQ-018, REQ-047, REQ-066, REQ-070 | No age-based purge initially. Author deletion hard-deletes content/images; moderator deletion retains them with restricted visibility. Keep reply structure. Conditional soft-delete behavior does not make moderator removal a Must dependency. |
| Opening a thread could be mistaken for recursive reply nesting. | REQ-016–017, REQ-067, REQ-070 | U4 settles one reply level. Independent conversation navigation, reply indicators, and parent tombstones do not require recursive replies or a prescribed left-hand tree UI. |
| Content features now have distinct priorities. | REQ-019–024, REQ-063–066, REQ-072 | Paste images and titled URLs Must; graphical previews/arbitrary uploads Should; tables Could. Keep rich editor behavior without choosing toolkit/markup storage. Attachment limit and unavailable-title behavior need design detail. |
| Read state is hosted, not only client-local. | REQ-053–055, REQ-069, REQ-073 | Host state initially keyed to CID; grouping later. Limit live notification scope to open hosts. Design considers reconnect/restart persistence and history delivery without adding always-on push infrastructure. |
| Unread navigation is core; conversation ignoring is optional. | REQ-075–076 | U12 makes the button a Must and ignoring selected conversations a Could. The button uses existing read state and excludes unreadable conversations without requiring the Should access-control system first. There is no dependency from REQ-075 to REQ-076. Preserve unread state when a conversation is skipped; carry A-008's proposed current-host boundary into design. |
| UUID addressing extends the existing room-link outcome. | REQ-036, REQ-077 | U13 makes stable message/conversation UUIDs and their `myster://` links a Should. Preserve the room-URL Must without adding a dependency on REQ-077. Design defines UUID and URL details using E1 as existing context, while respecting access and deletion behavior. |
| Working text chat precedes privileges and access controls. | REQ-004–008, REQ-010, REQ-020, REQ-027, REQ-036, REQ-045–046 | U9 moves all seven Must-level privilege/access-control requirements to Should. Core text, image, search, and room-link requirements have no prerequisite on them. Identity, authorship, own-message operations, and per-identity read state remain core. Epic design reviews the cost of adding later access controls without requiring their framework in the MVP. |
| Roles provide shared privileges without user groups. | REQ-007, REQ-044–045 | U9 makes named privilege sets and direct/single-role/multiple-role/combined assignments Shoulds. U7 continues to exclude Unix-style user groups for the foreseeable future. Preserve individual privilege selection and assign reusable roles to CIDs when roles are introduced. |
| General privileges have chat as the first consumer. | REQ-004, REQ-007, REQ-045–046 | U8's general Myster scope is retained as a Should under U9. Additional resource integrations and existing file-access migration are separate delivery decisions; investigate E4 before choosing reuse/migration. |
| Chat hierarchy and file hierarchy are independent. | REQ-005, REQ-011, REQ-046 | A general privilege model does not merge the content hierarchies or make chat grants confer unrelated file access. |
| Text chat and live media have separate baselines. | REQ-031; [live-media requirements](voice-video-chat.md#3-requirements) | U11 separates feature balancing. Text chat has no dependency on live media; the live-media baseline imports the existing identity and room requirements. Preserve the same-room relationship, existing priorities, and single ownership of each requirement. Integration design belongs to the requested design stage. |
| Server connection state differs from room participation and access rights. | REQ-078, REQ-031; companion REQ-030 | U14 adds a P1 / Must server roster based only on active chat connections. It needs neither room-reader tracking, historical membership, configurable access controls nor live-media delivery. Preserve a separate room-scoped voice roster when media is included. Connection tracking and snapshot/update consistency belong to design. |
| Person icons enhance a usable CID/name roster. | REQ-078–079 | U15 makes icon retrieval a Should. The P1 / Must roster can display CID and name without an icon response. Keep its initial list and connection updates independent of icon availability; image bytes/format negotiation belong to the optional command, not every roster event. |
| Priorities must not be converted into fixed phases. | All | Design groups work by dependencies/cost and can include convenient Shoulds. Could cross-host chat is not a ban; no core Must requires it. Existing identity/federation is not being redesigned by this spec. |
| Older join-request work anticipated messaging. | REQ-006, REQ-039 | E3 remains related context; no approval inbox, bots, or webhooks are added implicitly. |

No core Must depends on a Should, Could, or excluded capability. Conditional
requirements describe required behavior when the optional feature is present;
they do not silently promote it. The general privilege system and configurable
access controls are Shoulds; MVP chat has no dependency on their delivery.

## 6. Readiness and design handoff

**Ready with assumptions:** core text-chat product intent is resolved, and no known
unanswered Must-level product question currently prevents meaningful text-chat
design. A-006–008 and proposed priorities remain visible for review. Deferred
questions concern optional features. Live-media readiness and its assumptions are
reported separately in the companion. This status is not user approval, design
convergence, a schedule, implementation, or test completion.

U14 resolves the new Must roster's product scope in Q-025. Carry its host-specific,
active-chat-only membership and P1 priority into the existing epic design; technical
session and synchronization details do not reopen that settled intent.

The next requested stage can be epic design through
`$myster-design docs/requirements/chat.md` and
[the repository's design skill](../../.agents/skills/myster-design/SKILL.md).
Proposed outputs are `docs/design/chat.md` and `docs/design/chat-decisions.md`;
this requirements revision does not create them or start design automatically.
Use the companion's shared-room references when considering later live integration;
text-chat design has no prerequisite on a live-media implementation.

The design consumer must:

- Preserve stable IDs, priorities, source states, acceptance evidence, dependencies,
  decisions, assumptions, and open optional-feature questions for this text-chat baseline.
  Treat the companion's requirements as external references, with their own scope.
- Cite requirements for significant architectural decisions and record the companion
  decision log. Investigate existing identity/access facilities and the shared-room
  boundary without making live media a text-chat prerequisite.
- Include every requirement owned by this document exactly once in a
  `Requirement | Priority | Design component | Status` matrix, with linked sections
  and explicit reasoning. `Covered` means a credible design path, not implemented
  or tested. Otherwise use `Needs decision`, `Gap` (including partial), `Deferred`,
  or `Out of scope` with reasons. Deferral does not change priority.
- Review unnecessary complexity, dependencies on optional/excluded work, and concrete
  expensive-deferral risks. Link this issue register rather than duplicating it.
  Any newly consequential product ambiguity needs a linked issue and, where needed,
  explicit baseline revision. Do not reopen settled answers without new evidence.
- Keep importance separate from delivery sequencing. Obtain renegotiation for any
  omitted text-chat Must and record the rationale for proposed project boundaries.
  Every in-scope Must needs credible coverage before formal convergence.

The design skill owns architectural alternatives, its decision log, and convergence.
Bounded project plans and implementation follow only when requested.

## 7. Revision history and lineage

| Revision | Source | Substantive changes |
|---|---|---|
| 0.1 — 10 November 2026 | U1 | Initial REQ-001–043 and Q-001–012. |
| 0.2 — 11 November 2026 | U2 | Resolved Q-001 inheritance; clarified REQ-005–007. Added Shoulds REQ-044–046. Split unanswered hierarchy identity into Q-013. |
| 0.3 — 11 November 2026 | U3/U4 | Resolved moderation/server distinction, unified rooms, separate hierarchy, notifications/read state, deletion/media lifecycle, content/editor/search, scheduling, and media priorities. REQ-009 now covers chat moderators only; new REQ-074 isolates distant server administration. REQ-014 changed proposed Must to explicit Should; REQ-015 follows that optional scope, with core return/unread behavior captured separately in REQ-053–055. REQ-018 now covers explicit Must author hard deletion; its original edit outcome is preserved as proposed Must REQ-071. REQ-032 is narrowed to echo cancellation; distinct audio features are REQ-056–062. Added REQ-047–074, retaining prior IDs. U4 confirms REQ-016's single level and REQ-017's Could priority. REQ-040 gains the explicit transcription exception. No requirement retired or renumbered. |
| 0.4 — 11 November 2026 | U5 | REQ-021 confirmed as an explicit Must; Unicode/emoji support uses UTF-8 as the standard text encoding for transmission and storage. Existing ID and dependencies retained. |
| 0.5 — 14 November 2026 | U6 | REQ-045 promoted from Should to explicit Must: users define named privilege sets and assign individual privileges, one role, multiple roles, or their combination to users/CIDs. REQ-007's Must priority is confirmed explicitly. Removed contradictory wording allowing roles to be deferred; retained existing IDs. |
| 0.6 — 14 November 2026 | U7/U8, following U6's Must clarification | REQ-044 changed from Should to Won't this time: Unix-style user groups are excluded for the foreseeable future, with shared privileges provided through role assignments. REQ-046 revised from a harmonization Should dependent on people-groups to a general Myster privilege-system Must with chat as its first consumer. Additional resource integrations and file-access migration are not prerequisites for chat. Preserved IDs and removed the dependency on REQ-044. |
| 0.7 — 14 November 2026 | U9 | REQ-004–008 and REQ-045–046 moved from Must to explicit Should so the MVP can deliver working chat before privileges, roles, and configurable access control. Removed access-control prerequisites from REQ-010, REQ-020, REQ-027, REQ-029, and REQ-036; their restriction enforcement is conditional on those Should features being included. Existing identities, authorship, own-message editing/deletion, and per-identity read state remain core. U7's user-group exclusion and U8's general Myster scope are retained. All IDs preserved. |
| 0.8 — 18 November 2026 | U10/U11 | Corrected the dictated identity abbreviation to CID. Split text chat and live voice/video into separate baselines: REQ-029–030, REQ-032–033, REQ-050–052, and REQ-056–062 moved to `voice-video-chat.md`; REQ-031 remains here. Q-003, Q-012, Q-022, and A-005 moved with live media; shared Q-004/Q-017 remain here. All 74 requirement IDs and their priorities are preserved, each with one owner. Text chat no longer requires live media to satisfy its own baseline. Existing same-room integration remains applicable when media is included. |
| 0.9 — 18 November 2026 | U12 | Added REQ-075 as an explicit Must for a next-unread button restricted to readable conversations. Added REQ-076 as an explicit Could for excluding selected conversations from that navigation. The Must does not depend on ignoring, configurable access controls, or private conversations. A-008 records the proposed current-host scope; traversal order and unread-set boundaries remain design choices. Existing IDs and priorities are retained. |
| 0.10 — 18 November 2026 | U13 | Added REQ-077 as an explicit Should: each message and conversation has a stable UUID so `myster://` URLs can link to the exact target. Includes replies and optional private conversations when present. UUID version and URL syntax remain design choices. REQ-036's existing room-URL Must and all prior IDs/priorities are retained. |
| 0.11 — 5 December 2026 | U14/U15 | Added REQ-078 as an explicit P1 / Must for displaying each server's currently chat-connected people. A command returns the complete list; connect/disconnect events carry person objects with CID and name, as do list entries. Resolved Q-025: only an open chat connection qualifies; access grants, historical visitors and other service connections alone do not. Status is binary and host-scoped, with no global Myster availability state. Text-room selection is independent; companion REQ-030 retains room-scoped voice participation. Added REQ-079 as an explicit Should for a separate person-icon command: requested square size up to 128 pixels, 32-bit image data, client-understood formats, usually PNG. REQ-031's text/media independence and all existing IDs/priorities are preserved. |
