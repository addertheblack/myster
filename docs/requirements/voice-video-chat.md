# Myster live voice/video chat — requirements specification

**Revision:** 0.8 — 18 November 2026 (split from the combined chat specification)\
**Readiness:** Ready with assumptions for epic design; not an approved or scheduled release baseline.\
**Scope:** Room-associated live voice/video, live presence, media controls, and prioritized live-media extensions.\
**Companion:** [Text chat and shared community/room requirements](chat.md).

## 1. Intent and sources

Let people in a Myster community room converse live by voice, with or without
video, and see who has joined the live conversation. Existing Myster server CIDs
identify participants. A persistent room has one attached live conversation,
with zero-to-n participants, using the same room identity and hierarchy as text
chat.

The maintainer split text chat and live media into separate requirements documents
because balancing their features together was difficult (U11). Text chat can be
evaluated and delivered without live audio/video. Live media retains the existing
shared-room relationship; the split does not introduce unrelated voice rooms or
a second identity system.

This specification defines product outcomes. Transport, codecs, libraries, UI
toolkits, and delivery order belong to design. Historical work is context, not
evidence that hosted multi-participant rooms are already delivered.

### Sources and authority

- **U1:** Maintainer's initial dictated specification, 10 November 2026; source
  shared with [the text-chat baseline](chat.md#sources-and-authority).
- **U3:** Maintainer's answers to Q-002–013, 11 November 2026: unified rooms,
  private/live conversation scope, media controls, presence, and transcription.
- **U9:** Maintainer's MVP scope revision, 14 November 2026: privileges, roles,
  and configurable access controls are Shoulds and need not precede working chat.
- **U10:** Maintainer's terminology correction, 18 November 2026: CID is the
  existing connecting server identity; the earlier abbreviation was a dictation error.
- **U11:** Maintainer's scope split, 18 November 2026: separate text chat from
  voice/video chat into two documents so their features can be balanced independently.
- **H1:** [Voice-channel design exploration](../design/Myster_WebRTC_Voice_Design_Exploration.docx),
  4 October 2026. Historical voice, transport, WebRTC, and Swing discussion.
- **H2:** [WebRTC calling phase index](../plans/webrtc-video-call.md) and
  [basic calling plan](../plans/webrtc-phase-4-basic-calling.md). A separate
  one-to-one calling effort, not delivery of hosted community rooms.

Later user clarifications supersede earlier wording. H1's voice-only boundary and
H2's exclusion of community rooms do not override the requested voice/video scope.
The split retains existing priorities without committing either baseline to a
schedule.

## 2. Vocabulary, success, and priorities

| Term | Meaning |
|---|---|
| Host / community server | The Myster server hosting the room; its existing identity identifies the community. |
| Participant / CID | A person represented initially by an existing Myster server identity and its CID, without a separate chat account. |
| Room | A location in the shared chat hierarchy, defined by the companion's REQ-011. |
| Live conversation | The room's attached audio/video conversation. There is at most one simultaneous live conversation in that room. |
| Live participant | Someone who has joined the live conversation. Reading or posting text does not require joining it. |
| Ad hoc direct live conversation | A Should-level temporary live room for a direct person-to-person conversation, distinct from persistent private text messaging. |

Success for core live media means multiple participants can join a room's live
conversation, exchange usable audio with optional outgoing video, see the live
roster, select audio devices, and control their microphone and camera. One
participant can take part in only one live room at a time across open hosts.
Gain control is required; automatic adjustment is sufficient initially.

Must, Should, Could, and Won't this time retain their established meanings and
priorities. Musts are required within this live-media baseline. Echo cancellation,
noise suppression, blur, and speaking indicators are Should enhancements.
Transcription is a Could. Deafen controls remain excluded. A reduced voice/video
scope requires explicit agreement; splitting the documents does not itself agree
an audio-only release.

Priorities express importance rather than delivery phases. **Explicit** marks
user-assigned priorities; **Proposed** marks author proposals. Rows retain their
original sources and globally stable IDs. No IDs are renumbered or reused.
Acceptance evidence describes observable behavior, not completed testing.

No room capacity, latency, or media-quality targets have been supplied.
Zero-to-n describes participation in the room model, not unlimited capacity.

### Shared requirements and document ownership

This document owns REQ-029–030, REQ-032–033, REQ-050–052, and REQ-056–062.
All other chat requirements have their authoritative rows in [text chat](chat.md).
Imported requirements retain their original priority and acceptance evidence;
they are references, not duplicate requirements to balance in both documents.

| Shared requirements / issues | Owner and relevance here |
|---|---|
| REQ-001–002 | [Text chat §3.1](chat.md#31-identity-access-and-administration): existing community and participant identities. |
| REQ-010–011 | [Text chat §3.2](chat.md#32-rooms-persistence-private-conversations-and-threads): host room and independent chat hierarchy, imported by REQ-029. |
| [REQ-012](chat.md#32-rooms-persistence-private-conversations-and-threads) | Persistent text history, imported by the optional transcription REQ-051. |
| [REQ-031](chat.md#32-rooms-persistence-private-conversations-and-threads) | Text use remains independent of joining live media. |
| REQ-004–009, REQ-045–046, REQ-048 | [Text chat §3.1](chat.md#31-identity-access-and-administration): optional access controls, roles, and moderation. REQ-029 respects restrictions when those features are included; they are not prerequisites for core media. |
| REQ-038–044 | [Text chat §3.6](chat.md#36-exclusions): shared service exclusions, including general AI except the specific transcription Could. |
| Q-004, Q-017 | [Text-chat issue register](chat.md#4-questions-decisions-and-assumptions): shared optional private-conversation policy and the text/live reach of kicks and bans. These remain unresolved where stated; the split does not choose a privacy or ban policy. |

Dependencies in the live-media rows link to their text-chat owners. This
relationship does not require every text-chat extension before live media,
and it creates no live-media prerequisite for text chat.

## 3. Requirements

### 3.1 Room conversations and presence

Each persistent room has one attached live conversation, with zero-to-n
participants. There cannot be several simultaneous audio conversations within
that same room. Text remains available to people who have not joined its live
portion (the companion's REQ-031). A participant may be in only one live
audio/video room at a time across open hosts.

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-029 | Must — Explicit; U3, U9 removes access-control prerequisite | **Voice/video belongs to the room.** Participants in a room can converse live by voice, with or without video, using that room's attached live conversation. Demonstrate a multi-participant room, not just a direct server call. If access controls are included, live participation respects the room's restrictions. | [REQ-002](chat.md#31-identity-access-and-administration), [REQ-010](chat.md#32-rooms-persistence-private-conversations-and-threads), [REQ-011](chat.md#32-rooms-persistence-private-conversations-and-threads) | Q-003 |
| REQ-030 | Must — Explicit; U3 | **Live presence.** Show who is currently in the room's live conversation and update the roster as participants join/leave. An idle room can have no live participants. | REQ-029 | Q-003 |
| REQ-050 | Should — Explicit; U3 | **Ad hoc direct live conversations.** People can create a temporary live room for a direct person-to-person conversation outside the persistent room structure. This is distinct from private text messaging and is not required for persistent hosted rooms. | REQ-029, REQ-052 | [Q-004](chat.md#4-questions-decisions-and-assumptions) |
| REQ-052 | Must — Explicit; U3 | **One live room per participant.** A participant cannot simultaneously take part in two live audio/video rooms. Demonstrate the restriction across different rooms, including rooms on different open hosts. Switching UX is a design choice. | REQ-029 | A-005 |

### 3.2 Audio and camera controls

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-032 | Should — Explicit; U3 narrows former audio-processing umbrella | **Echo cancellation.** Enable available echo cancellation and demonstrate reduced speaker-to-microphone echo in the selected implementation. No custom echo-cancellation engine is prescribed. | REQ-029 | Q-012 |
| REQ-033 | Should — Explicit; U3 | **Background blur.** Participants can blur the background of their outgoing video. Unblurred video is sufficient if omitted. | REQ-029 | Q-012 |
| REQ-056 | Should — Explicit; U3 | **Noise suppression.** The selected audio path offers noise suppression; demonstrate its effect with background noise. | REQ-029 | Q-012 |
| REQ-057 | Must — Explicit; U3 | **Gain control.** Audio gain is controlled to provide usable levels. Automatic gain adjustment alone is acceptable initially; manual gain controls are not required. | REQ-029 | Q-012 |
| REQ-058 | Must — Explicit; U3 | **Audio-device selection.** Select the microphone/input and speaker/headphone output used by live chat and demonstrate the selected devices in use. | REQ-029 | Q-012 |
| REQ-059 | Must — Explicit; U3 | **Microphone mute.** A participant can mute/unmute their outgoing microphone. Muted input is not transmitted. | REQ-029 | Q-012 |
| REQ-060 | Must — Explicit, conditional on video; U3 | **Camera toggle.** When video is delivered, participants can turn outgoing video off/on while retaining audio participation. No camera frames are sent while video is off. | REQ-029 | Q-012 |
| REQ-062 | Should — Explicit; U3 | **Speaking indicators.** Show which live participants are currently speaking. The participant roster works without this enhancement. | REQ-030 | Q-012 |

Rationale: room-associated voice/video, gain control, device choice, mute, and
camera control are necessary for the requested usable live experience. Echo
cancellation, noise suppression, background blur, and speaking indicators are
important optional improvements. Other H1 conveniences do not become requirements
merely by appearing in the old design.

### 3.3 Transcription

| ID | Priority / source state | Outcome and acceptance evidence | Dependencies | Issues |
|---|---|---|---|---|
| REQ-051 | Could — Explicit; U3 | **Live and persistent transcription.** Live speech can appear as text in the room while participants contribute typed messages. A person unable to listen/use a microphone can follow along by reading and typing. The transcript remains available to people who missed the live conversation. This does not require text-to-speech. | [REQ-010](chat.md#32-rooms-persistence-private-conversations-and-threads), [REQ-012](chat.md#32-rooms-persistence-private-conversations-and-threads), REQ-029 | Q-022 |

Transcription is an optional accessibility and catch-up capability. It depends on
the companion's text conversation and persistence requirements as well as live
media; neither text chat nor core audio/video depends on it. The exception to the
general AI exclusion is recorded under REQ-040 in the companion. No provider,
cloud dependency, or implementation technology is prescribed here.

### 3.4 Exclusions

| ID | Priority / source | Excluded outcome and rationale |
|---|---|---|
| REQ-061 | Won't this time — Explicit; U3 | Deafen controls. Microphone mute remains a separate Must. |

Acceptance evidence for exclusions is a scope review: no required product flow
or implementation dependency introduces the excluded behavior. REQ-061 has no
enabling dependencies. The companion's shared exclusions remain applicable.

## 4. Questions, decisions, and assumptions

The original IDs and resolved intent are retained. Live-media-specific records
moved here; shared optional-feature questions Q-004 and Q-017 remain in the
[text-chat issue register](chat.md#4-questions-decisions-and-assumptions).

| ID | Requirements | Answer / current position | Readiness effect |
|---|---|---|---|
| Q-003 | REQ-011, REQ-029–030, REQ-050–052 | **Resolved U3.** One room has text and one attached audio/video conversation, with zero-to-n live participants. Ad hoc direct live rooms are a Should. One live room at a time per participant. | Resolved. |
| Q-012 | REQ-029, REQ-032–033, REQ-056–062 | **Resolved U3.** Gain control, devices, mute, and camera toggle are Musts; echo cancellation, suppression, blur, and speaking indication Shoulds; deafen Won't. Automatic gain is acceptable initially. Video may warrant a separate project, with scope renegotiation if needed. | Resolved; no unbounded “modern features” requirement. |
| Q-022 | REQ-051 | **Deferred Could details.** Transcript generation, speaker attribution, correction, visibility/retention, and failure behavior need definition if included. No provider, service, or model is chosen. | No dependency from core chat to transcription. |

| ID | Author assumption / interpretation | Status |
|---|---|---|
| A-005 | “Only one live room at a time” applies across the participant's currently open hosts. Initial enforcement concerns the active participant/client session; coordination between separate devices or grouped CIDs is not an added guarantee. | Proposed implementation boundary; preserve the user-visible single-live-room rule. |

Q-003 describes the room relationship when live media is included. U11 separates
the baselines, so that relationship is not a requirement to deliver live media
before text chat. CID terminology is confirmed by U10 and defined in the
companion's A-001. Proposed assumptions remain proposals, not user approvals.

## 5. Bounded scope and dependency review

| Finding | Requirements | Resolution and owning stage |
|---|---|---|
| Feature balancing needs its own baseline. | All local requirements; companion REQ-031 | U11 separates text and media decisions. Preserve priorities and shared-room integration. Media Musts are not text-chat prerequisites. |
| Shared identity and room foundations remain imports. | REQ-029; companion REQ-001–002, REQ-010–011 | Use the linked authoritative rows. Design reviews the integration boundary; the document split does not select components or transport. |
| Privileges and access controls can follow working chat. | REQ-029; companion REQ-004–009, REQ-045–046 | U9 removes the access-control prerequisite. When controls are included, live participation respects them. Shared ban semantics remain Q-017. |
| Voice/video can be substantial. | REQ-029–030, REQ-032–033, REQ-050–052, REQ-056–062 | Preserve Must priorities. Design evaluates historical transport/native findings and hosted-room feasibility. Any omitted Must requires scope renegotiation. H1/H2 do not prove room delivery. |
| Persistent transcription crosses the document boundary. | REQ-051; companion REQ-010, REQ-012, REQ-040 | Keep this Could optional. Resolve Q-022 if included; do not prescribe a provider or treat it as a dependency of text or media. |
| One-live-room enforcement has a proposed boundary. | REQ-052 | Carry A-005 into design. Do not infer coordination across separate devices or grouped CIDs as an added guarantee. |

No core live-media Must depends on a Should, Could, or excluded capability.
External identity and room prerequisites are Musts in the companion. Shared
optional controls do not become core dependencies by being referenced here.
Design should examine concrete costs of deferring enhancements without requiring
their implementation frameworks in the initial live-media scope.

## 6. Readiness and design handoff

**Ready with assumptions:** the core live-media product intent is settled, and
no known unanswered Must-level product question currently prevents meaningful
epic design. A-005 remains an explicit proposed enforcement boundary. Q-022 and
shared Q-004/Q-017 concern optional features. Readiness is not user approval,
architecture convergence, a schedule, implementation, or test completion.

The next requested stage can be epic design through
`$myster-design docs/requirements/voice-video-chat.md` and
[the repository's design skill](../../.agents/skills/myster-design/SKILL.md).
Proposed outputs are `docs/design/voice-video-chat.md` and
`docs/design/voice-video-chat-decisions.md`. This split does not start design
or implementation automatically.

The design consumer must:

- Preserve IDs, priorities, source states, acceptance evidence, dependencies,
  assumptions, and optional-feature questions. Import shared requirements from
  the companion rather than redefining them.
- Cite affected requirements for significant architectural decisions and record
  a companion decision log. Reconcile hosted-room scope with H1/H2, transport/native
  constraints, and existing Myster identity and room facilities.
- Include every requirement owned here exactly once in a
  `Requirement | Priority | Design component | Status` matrix, linking the
  contributing design sections. Identify imported prerequisites separately.
  `Covered` means a credible design path, not implementation or test completion.
  Use `Needs decision`, `Gap` (including partial), `Deferred`, or `Out of scope`
  elsewhere, with reasons. Deferral does not change priority.
- Review unnecessary complexity, dependencies across priorities, and concrete
  expensive-deferral risks, linking this issue register and shared issue owners.
  Newly consequential product ambiguities need a linked issue and, where needed,
  an explicit baseline revision; do not reopen settled intent without new evidence.
- Keep importance separate from delivery order. Obtain explicit renegotiation for
  any omitted media Must. Every in-scope Must needs credible coverage before
  formal convergence.

The design skill owns architectural alternatives, the companion log, and
convergence. Bounded project plans and implementation follow only when requested.

## 7. Revision history and lineage

| Revision | Source | Substantive changes |
|---|---|---|
| 0.1–0.7 — 10–14 November 2026 | U1–U9 | Originated in the combined `docs/requirements/chat.md`. The full shared revision history remains in [the text-chat document](chat.md#7-revision-history-and-lineage). Original requirement, question, and assumption IDs remain valid. |
| 0.8 — 18 November 2026 | U10/U11 | Created this separate live-media baseline by moving REQ-029–030, REQ-032–033, REQ-050–052, and REQ-056–062 with their existing priorities and acceptance evidence. Moved Q-003, Q-012, Q-022, and A-005 here. REQ-031 and shared identity/room/access requirements remain authoritative in text chat. Corrected identity terminology to CID. No requirements were dropped, duplicated, renumbered, or reprioritized. |
