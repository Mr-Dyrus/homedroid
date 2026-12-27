# Game Servers: checklist sections and short development batches

Planning reference: the user's 19-page **Lodestone — Exhaustive Technical & Feature Checklist**
(`ChheckList.pdf`), read in full. Source baseline remains
`405f68c7451c1e875ed0ad5c9efe0dd437e32c38`; exact behavior, limits, API names and compatibility
claims must be checked against source before implementation. The PDF is an input to the audit,
not evidence that Homedroid already supports its contents.

Current foundation: `c889f44`; completed coding sections: 1 (`fdcd048`), 2 (`47d9a75`),
3 (`281164c`), 4 (`b4fedfa`), and 5 (see Git history for its checkpoint).
Implementation status and remaining validation gates are in [`game-servers.md`](game-servers.md).
Launcher-derived features belong inside Homedroid, not a separate launcher app. These sections
are source/automated-validation checkpoints, not claims of physical-device verification.

## How the work is divided

- **Area** means a logical subject such as backups, UI, versions or permissions.
- **Section** means one small, independently reviewable development batch, targeting roughly
  **30 minutes of active work**, including focused tests and notes. An entire area is not
  expected to fit into 30 minutes.
- UI, API, validation and tests belong together where practical. We will not build all the UI
  first and leave its buttons disconnected until a later backend phase.
- A section can finish a narrowly defined slice without completing its parent area. Its notes
  must distinguish implemented, automated-tested, device-tested and still pending.
- Time is a planning target, not a guarantee. CI builds, provider outages, Android testing,
  difficult recovery bugs and transport compatibility may take longer. If a slice is too large,
  split it; do not remove safety checks or call unfinished functionality complete.
- Full regression checks are a push gate. If they exceed the active-work budget, report the
  additional wait rather than hiding it. Never push a known-broken slice just to meet a timer.

## Complete checklist grouping

The batches below are candidate slices. Completed sections have detailed scope and checkpoints below;
subsequent slices will receive equally specific completion criteria before implementation.
The listed batches cover the work areas but are not a promise that every complex bullet can
be implemented in exactly one session.

### A. Backend foundation, instance state and Android lifecycle

**PDF:** §1; §3.1–3.2; §3.5; relevant Host lifecycle requirements in §6.2.

Includes:
- Minecraft instance identity, storage layout, metadata/schema migration and atomic persistence.
- Independent process control, ports, stdin, graceful shutdown deadlines, forced cleanup,
  autostart, clean exits versus crashes and restart backoff.
- Android foreground-service ownership, background/screen-off behavior and native ABI support.
- Bounded jobs, cancellation, progress, operation conflicts and restart recovery.
- Separation of generic game infrastructure from Minecraft-specific providers.

Candidate sections:
1. **Correct terminal instance state and action safety** — detailed below.
2. Startup/shutdown/readiness observations, scoped to a process attempt, with anchored log parsing.
   Durable lifecycle-event history/replay is a separate later slice.
3. Bounded/cancellable operation state with per-instance failure reporting.
4. Service-session/autostart intent hardening and automated tests. Android resource/lifecycle
   device checks remain a separate pending validation gate, not a completed coding section.

Do not copy desktop lock-file flags, Tokio configuration or GPUI supervision literally into
Android. Preserve the purpose using Homedroid's existing service/supervisor architecture.

### B. Game Servers UI, navigation and setup

**PDF:** §6.1; hosting UI and accessibility portions of §6.2.

Includes:
- Server library/selection, metadata editing, addresses, status/power controls and creation wizard.
- Per-server Overview, Console, Players, Files, Content, Settings, Backups and History surfaces.
- Installation progress, notification/error states and recovery guidance.
- Responsive layout, keyboard/accessibility support, localization and selected-phone context.
- Multi-host connection/version compatibility behavior where relevant to Homedroid clustering.

Candidate sections:
- Per-instance details navigation and deep-link state.
- A complete small setup-wizard step with its backend validation.
- Shared operation progress/error display that does not erase forms while polling.
- Mobile/large-font/RTL/focus checks for the new Game Servers surfaces.

This is **functional Game Servers UI work**, not another global visual redesign. Most new
screens are delivered alongside their corresponding backend area, not as disconnected mockups.

### C. Minecraft versions and Java compatibility

**PDF:** §3.4–3.5; hosting-relevant manifest/runtime material in §5.1 and §5.3.

Includes:
- Vanilla, Paper, Fabric, Forge and NeoForge metadata and supported version/build lists.
- Loader/installer versions, compatible native Java selection and no silent CPU emulation.
- Explicit refresh, bounded responses, timeouts, caching and useful provider errors.
- Persisted installed-version/build/source metadata distinct from an available update.

Candidate sections:
- Paper release catalogue API and parser tests, reusing existing Homedroid provider code safely.
- Version catalogue UI and provider-error/empty-state handling.
- Vanilla manifest/version metadata support.
- Java compatibility resolver with boundary/legacy cases.
- One loader's metadata adapter at a time; Fabric, Forge and NeoForge remain separate slices.

Do not fetch version/provider information from every dashboard status poll.

### D. Installation, updates, version switching and rollback

**PDF:** §3.5–3.6; transactional installation/update concepts in §4 and §5.3.

Includes:
- Bounded, checksum-verified downloads; trusted source/redirect policy; cancellation and progress.
- Staging and validation before activating an artifact; crash/interruption cleanup.
- Installer-based loaders and their generated Java argument files.
- Game/loader version changes, backups before risky changes and downgrade warnings/refusal rules.
- Independent instance updates that leave unrelated services untouched.

Candidate sections:
- Shared verified-artifact download/staging primitive with failure tests.
- First Paper installation job and activation metadata.
- Connect version selection to that installer and its progress/errors.
- Vanilla installation as a separate provider.
- Fabric installation; then Forge and NeoForge installer support as further split work.
- Safe stopped-instance activation and interrupted-switch recovery.
- Version-switch preflight backed by the backup/restore milestones.

A working update button is not a safe rollback system. Backup-dependent switching waits for
recovery support rather than promising arbitrary world downgrades.

### E. Configuration, Minecraft formats and instance files

**PDF:** §3.4 file/configuration APIs; §5.1; Files/Settings UI in §6.1.

Includes:
- Lossless Java properties parsing/writing, comments/order/encoding/escapes/continuations.
- Server properties, MOTD, resource-pack settings and resource-pack hash calculation.
- JVM settings and unsafe-code-execution policy, with appropriate permissions.
- Bounded NBT/Modified UTF-8 and `level.dat` handling where world features need them.
- Jar metadata for mods/plugins and supported manifest formats.
- Instance-scoped browse/read/edit/new/rename/copy/move/delete/upload/download/zip/unzip.
- Streaming, archive limits, symlink/path traversal defenses and editor save conflicts.

Candidate sections:
- A tested lossless properties-document primitive.
- Basic server-properties API and a small working settings panel.
- Resource-pack configuration and explicit remote hash job.
- Scoped path resolver and directory listing API.
- Read/download UI, then atomic text editing as a separate slice.
- Streamed file uploads with overwrite/conflict rules.
- Safe filesystem mutations, split into small groups.
- Archive inspection/limits before extraction UI.
- Bounded NBT parser and world-metadata editing as separate sections.
- Jar metadata readers split by metadata format.

Do not add an arbitrary global filesystem browser merely to match desktop implementation
shape. Any global-file capability needs explicit scope and authorization review.

### F. Console, players, performance and diagnostics

**PDF:** §3.2, §3.4–3.5; console/monitoring requirements in §6.1; relevant diagnostics in §5.3.

Includes:
- Anchored ready/join/leave/chat parsing that cannot be spoofed by player chat.
- Console buffering, replay/search, bounded rendering, command history, ANSI/Minecraft colors.
- Subscriber-driven CPU/RAM/disk/player monitoring and short bounded histories.
- Player lists/counts and explicit game administration actions supported by the upstream baseline.
- Helpful Java/out-of-memory/startup diagnostics; deeper mod crash analysis is later work.

Candidate sections:
- Pure system-line parser with spoofing regression fixtures.
- Readiness/player event integration, without inferring readiness from a live process.
- Console search and bounded history UI.
- Safe color rendering, accessibility/contrast tests and plain-text fallback.
- A subscriber-driven monitoring seam and one real metric at a time.
- Player list and controls backed by instance-scoped permissions.
- Basic startup failure classification, separately from advanced ModFinder automation.

### G. Backups, schedules, retention and recovery

**PDF:** §4.3; backend routes in §3.4; Host backup additions in §6.2.

Includes:
- Manual full/data backups and separate world ZIP backups.
- Live-save coordination (`save-off`, `save-all`, completion detection, guaranteed `save-on`
  cleanup and startup recovery); stopped-instance locking.
- Backup policies, scheduling, activity conditions, retry and pinned/manual retention rules.
- Labels/list/download/delete/export and backup progress/cancellation.
- Restore scopes, restore-as-new, disk-space preflight and before-restore safety copies.
- Journaled stage/swap/rollback with interruption/restart recovery.

Candidate sections:
- Backup record/storage/locking model and tests.
- Manual **stopped-instance** world backup job.
- World-backup list/download UI.
- Live-save coordination as its own carefully tested slice.
- Crash recovery for a server left with saving disabled.
- Retention rules as a pure tested policy.
- Scheduler and activity/retry handling.
- Restore plan/preflight and safety-copy creation.
- Staged restore transaction and restart recovery, split further if necessary.
- Restore-as-new and UI confirmation flows.

Backups are not one 30-minute feature. A ZIP file is not evidence of a consistent live-world
backup or a crash-safe restore.

### H. Instance images, deduplication, history and portability

**PDF:** §4.1–4.3, including the shared `lodestone-image` design in §1.

Includes:
- Schema-2 content/data/full manifests, canonical identities and bounded parsing.
- Cross-platform canonical paths/case collisions and Minecraft world/dimension layout mapping.
- Client/server projections, content-environment precedence and delta validation.
- Object/chunk/list stores, FastCDC, encodings, durability, stat cache, collection locking and GC.
- Content lineage, manual-edit recording and backup/image reference retention.
- `.lodeimg` import/export, credential scrubbing and streamed object/range downloads.

Candidate sections:
- Manifest data model and fixtures; canonical serialization/identity in a separate batch.
- Path/layout validation and dimension-mapping tests.
- Basic object storage and integrity validation.
- Chunk-list streaming validation; chunking and deduplication are further slices.
- Collection/reference retention policy before garbage collection.
- Client/server views and environment precedence.
- Deltas and receive-side validation.
- Portable container inspection, then bounded staged import/export.
- Secret-scrubbing rules/fixtures before sharing exports.
- Range/stream concurrency limits and cancellation.

These are compatibility/engineering features, not Git. We should use existing safe codecs or
an explicitly reviewed native component where the SDK-only implementation would otherwise
require inventing a compression/transport library. No dependency-policy exception is automatic.

### I. Mods, plugins, Modrinth and client packs

**PDF:** §3.6; jar metadata in §5.1; Content UI in §6.1.

Includes:
- Bounded cached Modrinth client, URL resolution, batching, rate limits and retry policy.
- Installed-content scanning/cache, metadata/icons/version identification and disabled state.
- Search/project/version UI, trusted verified downloads and dependency/conflict checks.
- Upload/install/enable/disable/remove/update/update-all, race-safe activation and restart-required state.
- Client requirement calculation, owner marks and Fabric client `.mrpack` export.

Candidate sections:
- Modrinth client/response validation and cache policy.
- Read-only installed mod/plugin scan.
- Search and project/version browsing UI.
- Dependency planner and incompatible-content tests.
- One verified install transaction.
- Enable/disable/remove and restart-required state.
- Single update, then batch update/reporting.
- Client requirement graph/marks, then client-pack export.

### J. Modpacks and content version history

**PDF:** §3.6; relevant content-image/history portions of §4 and §5.3.

Includes:
- `.mrpack` inspect/upload/create with archive/path/root-file protections.
- Bounded parallel download, file verification and cancellation.
- Update plans/diffs/conflicts while preserving user configuration and disabled mods.
- Transaction journal/recovery, duplicate-content detection, history and rollback.
- Opt-in background update checks.

Candidate sections:
- `.mrpack` schema/path validation fixtures.
- Pack inspection API and preview UI.
- Staged pack installation.
- Pure update-diff/conflict planner.
- Transactional apply/recovery, split across additional sections.
- History/rollback UI after backend recovery is proven.
- Explicit update checking; optional background watcher last.

“Version control” is split across C (available versions), D (installation/switching),
G (world/data recovery), H (content images/lineage), and J (modpack history). None automatically
means Git or makes every old Minecraft world compatible with an older game version.

### K. Accounts, permissions, API keys and access safety

**PDF:** §3.1–3.4; access/secret requirements throughout §2, §4 and §6.

Includes:
- Ownership/admin/per-instance roles and permission enforcement across every route.
- Safe mode and separate code-execution/resource-write capability.
- Password/session/token management, expiry, revocation, rate limiting and audit events.
- Restricted launcher/client access and public-listing scope.
- Local owner/bootstrap flow adapted to Android; Android Keystore/OS-protected secrets.
- Remote-access/TLS policy and restrictions on impersonating a local request through proxies.

Candidate sections:
- Pure game permission model and route/action matrix.
- Enforcement for one route family at a time, including negative tests.
- Scoped game API keys and revocation.
- Account/role editing UI with escalation defenses.
- Code-execution and unsafe-file capability switches.
- Remote/local trust and owner bootstrap review.
- Public-listing projection tests before any anonymous endpoint is enabled.

Use established password/TLS/cryptographic implementations. The goal is secure functional
integration, not handwritten cryptographic primitives or weaker compatibility fallbacks.
Existing Homedroid admin-only access remains the boundary until scoped permissions are complete.

### L. Networking, invites, friends and host/player sharing

**PDF:** §2.1–2.5; Connect/Friends/link/listing routes in §3.4; sharing UI in §6.

Includes:
- LAN/IPv4/IPv6 addresses, candidate bounds and address filtering.
- Explicit opt-in STUN, UPnP/NAT-PMP mappings, renewal/removal and CGNAT handling.
- Invite creation/lifetime/renewal/revocation and links/deep links/landing pages/previews.
- Compatible rendezvous/signaling, bounded connection management and QUIC transport.
- Friends identity, OS-secured keys, pairing, presence, replay/expiry/sequence checks and meetings.
- Restricted information/game channels, public views, client-pack/image serving and Minecraft links.
- LAN sharing/Magic Localhost features and their separate launcher/client dependencies.

Candidate sections:
- Android networking capability/dependency audit and interoperability fixtures first.
- Address/candidate validation with offline tests.
- One discovery/mapping adapter at a time; opt-in UI and cleanup separately.
- Invite/link data model, lifecycle and safe rendering.
- Signaling adapter with fake-service tests.
- Transport-library selection and a bounded phone-to-test-host prototype.
- Transport authorization/limits and interoperability tests in further slices.
- Friends identity/storage, pairing, state sync, replay checks and presence as distinct slices.
- Game access/listing/client-content authorization before full sharing UI.

This is the least predictable area for a 30-minute budget. A complete secure, interoperable
Connect/Friends implementation is **not** promised in one or two sessions. Prefer vetted
transport/crypto libraries, with explicit approval if a new native dependency is necessary.
Never enable public sharing or router changes silently, and never advertise universal CGNAT success.

### M. APIs, events, observability, automation and delivery

**PDF:** §3.2–3.4; §6.3; Host update/distribution behavior in §6.2.

Includes:
- Complete endpoint/permission inventory and protocol/version compatibility decisions.
- Bounded event persistence/replay/search, backpressure, reconnect and retention.
- CLI/script access, semantic errors and local IPC adapted to Android where required.
- Redacted debug traces, rotated logs, crash/recovery banners and secret-safe exports.
- Verified updates, checksums/provenance, CI, test APKs and regression coverage.
- Real-device lifecycle/world-persistence tests, capacity/PSS/CPU measurements and documentation.
- Existing Homedroid Paper import/migration with a recovery copy and no dual-manager access.

Candidate sections:
- Route/feature/permission coverage ledger.
- Event model and bounded persistence, then replay/search UI.
- Redaction fixtures and log/trace integration.
- Crash diagnostics and recovery notification.
- Compatibility adapter for one tested CLI/API command family.
- Existing-server import inspection, followed by staged migration and recovery checks.
- CI/API/browser regression coverage for the latest feature slices.
- APK build/report; physical-device test sessions as separate validation work.

A push is a source checkpoint. It is not by itself a passing CI run, new APK or tested installation.
Windows/macOS installers and Docker packaging are not substitutes for the Android deliverable.

### N. Launcher-derived features integrated into Homedroid and platform adaptations

**PDF:** §5.2–5.3; launcher-specific §2.5 and §6.2–6.3.

Keep these tracked explicitly; they are **not silently discarded**:
- Microsoft/Xbox/Minecraft game-client login/entitlements, skins/capes and 3D wardrobe.
- Client assets/libraries/natives installation, Play/auto-join, client rendering/platform compatibility.
- Client world/screenshots management, video/control options and hardware auto-configuration.
- Advanced mod crash scorer/ModFinder and external client-launcher importers.
- Client share codes, addon packs and CurseForge download workflows.
- GPUI/Tauri framework details, skin-pack editor/materials/fonts, desktop system integration,
  desktop IPC command suite, Windows installers and macOS notarization.

**User clarification:** no separate launcher product is wanted. Review the launcher's full feature
set and integrate its functions into Homedroid, alongside hosting, in bounded development sections.
Do not silently drop launcher features merely because they originated in another app.

Before each relevant section, map the checklist item to actual source and specify the Android-native
behavior. Client execution/rendering, Microsoft account/entitlement integration and native libraries
still require compatibility, licensing, dependency, security and device-testing investigation;
they are desired backlog, not working capabilities or a promise of desktop implementation parity.
Desktop framework/installer/notarization details need equivalent Android behavior where applicable,
not literal ports of GPUI/Tauri or Windows/macOS packaging. Report unsupported or impractical
items explicitly with a proposed in-app alternative for the user's decision. Section 1 stays
limited to hosting state/action safety; it does not install or run a Minecraft game client.

### Removed/legacy checklist items

The PDF identifies Deno macros/tasks/extensions, generic Atom instances, Minecraft Bedrock,
Docker container management and Playit.gg tunnels as removed from the referenced active codebase.
Keep a legacy note; do not promise them as active Lodestone parity. Independently existing
Homedroid features are not to be removed on that basis.

## Section 1 — terminal instance state and safe actions

**Area:** A, with the small UI changes needed to reflect the backend truth.

**Why first:** installation, jar replacement, editing and later backup/restore operations all
need a dependable answer to “is this instance really stopped?”. The original foundation required
pressing Stop after an instance exited on its own to clear requested state. Section 1 addresses
that defect before adding more state-changing operations.

### Exact scope

1. Reconcile an instance's requested state with a genuinely terminal Supervisor state.
   - A clean exit or a non-restarting failed exit must not leave it permanently requested/running.
   - A server in restart backoff must **not** be treated as safely stopped.
   - A queued/in-progress start or restart must **not** be cleared as an old stopped state.
2. Make settings/jar controls follow that authoritative state.
   - Editing an actually stopped instance must not cause an unrelated reconcile to restart it.
   - Prevent conflicting actions during an active instance operation.
3. Keep the UI honest: process running is not Minecraft-ready. Actual readiness detection belongs
   to a following section; do not add a misleading “ready” badge here.
4. Add focused regression tests, run available checks and update the tracker with results/limits.

### Acceptance cases

- Start -> clean console exit -> stopped; settings/upload become available without an extra Stop.
- Failed exit with crash restart **off** -> stopped, not continuously requested.
- Failed exit with crash restart **on** -> backoff/restarting; unsafe editing/upload remain blocked.
- A queued start/restart survives status polling without being accidentally cancelled.
- Editing a terminal instance followed by an unrelated service reconcile does not start it.
- Another Minecraft instance and unrelated services keep their process identities.

### Section 1 implementation checkpoint — 2026-12-27

Implemented: terminal intent cleanup shared by status/guards/desired-spec generation; queued
lifecycle-target protection; first-start and previous-service-session protection; authoritative
`canEdit` capability and fail-closed file/settings/removal controls. No Supervisor behavior change.

Validation: 596 Node tests, 57 focused JVM tests, all-production standalone Kotlin compile, updated
feature browser flow at 1440/390/360 plus PT-BR, and 94-check general browser smoke passed.
JVM subprocess tests cover actual clean/failed exits, crash backoff and sibling identities;
mock/browser tests do not host Minecraft. No Gradle/lint/APK or physical Android verification.
Pushed as `fdcd048` to the working branch; no `main` merge or release. See the tracker for validation details.

### Timebox guide

| Active-work target | Work |
| --- | --- |
| 0–5 min | Trace current state/job ordering and identify the smallest testable seam |
| 5–17 min | Implement the pure state decision plus narrow backend/UI integration |
| 17–25 min | Focused tests for exit, backoff, pending-job and edit/reconcile cases |
| 25–30 min | Review diff, update notes and run final available checks |

If shared-supervisor changes or a race investigation exceed that scope, report it and split
rather than claiming completion. Physical Minecraft/Android verification is reported separately.

**Not in Section 1:** provider downloads, a new setup wizard, loader installs, backups,
version switching, modpacks, user accounts, Connect or a general UI restyle.

## Section 2 — startup and server-reported readiness

**Authorized after the Section 2 proposal; implemented after pushing Section 1.**

**Area:** A with matching API/UI/mocks/localization. Goal: never confuse an alive Java process
with Minecraft reporting startup completion.

### Exact scope and acceptance

1. Observe new output for supported modern Paper/Vanilla log formats using bounded, anchored
   matching in an Android-free core; ignore chat/plugin prefixes, malformed and unknown output.
2. Scope observations to each process attempt. Prior log tails and late output/end/console-stop
   events from a previous attempt must not mark or stop a replacement attempt.
3. Reset readiness on launch failure, exit, backoff, explicit restart and replacement. Stops win
   over late completion output. Do not alter existing restart policy or infer terminal editability
   from readiness. Unchanged Minecraft instances and unrelated services keep their identities.
4. Expose additive readiness separately from process state. Show Starting, Ready (server-reported),
   Stopping, Restarting after a crash, Stopped, and a running/readiness-unconfirmed fallback.
5. Localize copy in all five dashboard catalogues; test API mocks, card status precedence, edit
   locks, subprocess transitions and desktop/mobile browser flow. Unknown logs are not failures.

Ready means a recognized current-attempt startup-completion message, not verified game joins,
network reachability, plugin health or trustworthy jar behavior. No timeout may guess success.
Live readiness/token values stay out of `Spec`; only the stable opt-in protocol belongs there.
Use a bounded, in-memory tracker with no network probes, historical log scanning or new timer.

### Validation checkpoint — 2026-12-27

599 Node tests, 69 focused JVM tests, all-production standalone Kotlin compile, updated feature
browser flow at 1440/390/360 plus PT-BR, and 94-check general browser smoke passed. Mobile
screenshot reviewed. Runtime mocks never execute jars; JVM process helpers are not Minecraft.
No Gradle/lint/APK or physical Android verification. Section 2 is a completed source checkpoint; see Git history for the pushed commit.

**Not included:** durable event history/streaming, broad crash diagnosis, server downloads,
loaders, backups, automatic repairs, readiness timeouts, connectivity checks, launcher features or
UI redesign. Unknown historical/modded/localized formats are explicitly unconfirmed.

**Timebox:** target ~30 minutes active work, plus regression/compiler/browser waiting. Split rather
than weakening attempt isolation if the observation hook requires a wider Supervisor rewrite.

## Section 3 — bounded operation results and queued cancellation

Implemented lifecycle/runtime operation identity, target, state and per-instance last result;
32-result in-memory bound and 2048-character error bound; localized status/cancel UI; a queued-only
cancel API. Cancellation retains admission until the shared queue acknowledges it, so cancelled
callbacks cannot accumulate indefinitely or run lifecycle work. Running work is explicitly not
cancellable. Upload byte progress, durable history and active cancellation are later slices, not
claimed complete. Existing global Jobs remains shared infrastructure, not per-instance truth.

Acceptance: one admitted operation; queued cancellation runs no work; claim/cancel race has only
one winner; running work rejects cancellation; stale callbacks cannot alter a newer operation;
instance A's failed result survives successful runtime/instance B work; retention/errors are bounded.

Validation: 603 Node and 75 focused JVM tests, standalone production Kotlin compile and feature
browser workflow at 1440/390/360 plus PT-BR passed. No phone/Gradle/lint/APK verification.

## Section 4 — session/autostart intent and stale queued-work recovery

Scoped this section to the automated portion of area A's session work; phone resource/lifecycle
measurements remain pending for the user's five-section test cycle, not counted as verified.

Extracted a pure session-intent model and tests for opted-in startup, manual start/stop reset,
old-Supervisor isolation, absent/restarting/live-cleanup states, queued-target protection and
snapshot ownership. New service sessions fail discarded queued jobs without freeing admission
for already-running work. Operation-ID guard prevents stale callbacks unlocking new work.
Admitting-service identity is checked before lifecycle intent changes and on the reconcile worker.

Acceptance: old/manual intent cannot leak into a new session; stopping autostart is respected
within the current session; cancelled/discarded queue callbacks do not run or unlock replacements;
old callbacks cannot reconcile a replacement service. Runtime side effects are not transactional.

Validation: 604 Node, 84 focused JVM tests and standalone Kotlin compilation; no Android Service,
phone screen-off/background behavior, real packages/Minecraft, resource metrics or APK validation.

## Section 5 — per-instance overview/console navigation and safe drafts

Area B's first functional navigation slice: validated bookmarkable instance/panel links, real
read-only Overview plus existing Console, selected-phone isolation and missing-instance recovery.
No placeholder panels or unrelated UI restyle. Same-instance polling must preserve console/settings
input, and late fetch/submit responses must not modify another route's draft.

Acceptance: open details for the chosen instance; navigate overview/console; reload a deep link;
clear selection on phone change; retain same-instance drafts on polling; clear them on instance
change; reject stale log/command completions; show a recovery state after selected-instance removal.

Validation: final cumulative 610 Node, 85 focused JVM tests, all-production standalone Kotlin
compile, updated 1440/390/360 + PT-BR browser flow and 94-check general browser smoke passed.
Includes a 50-race concurrent operation admission/cancel test. Android/Gradle/lint/APK/device
checks remain pending. User handoff: `docs/game-servers-test-batch-1.md`.

Next candidate slice: provider/version and Java compatibility metadata (area C), scoped before
coding; no automatic world-version downgrade or loader support is implied by the current batch.

## Per-section closeout and GitHub workflow

When a section is authorized for implementation:

1. State its narrow scope, expected visible result and exclusions.
2. Implement only that slice, with applicable API mocks, validation, localization and tests.
3. Record tests/limitations in the tracker. Failed/pending checks must remain visible.
4. Commit and push the approved, coherent change to **`arena/c73f4fdb-homedroid`** in
   **`Mr-Dyrus/homedroid`** when pushing that section is authorized. Never silently use `main`.
5. Confirm the commit link, changed behavior and remaining work. Report CI/APK status separately.
6. No merge, release, new branch or automatic deployment is implied by a push.

The user has authorized ongoing implementation and checkpoint pushes on the working branch.
Continue across sections and report progress after roughly 30 minutes rather than waiting for
approval after each section. Device testing is planned by the user after each five-section batch;
keep those checks pending until results are supplied. No main merge, PR or release is authorized.
