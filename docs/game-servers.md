# Game Servers — Minecraft implementation tracker

## Scope and source reference

Implement Minecraft hosting inside Homedroid's Android/Kotlin architecture, using Lodestone
Host as a feature/behavior reference, **not** by launching Lodestone Core or embedding its
React dashboard. Other games can later have providers under the same section.

Reference baseline: Lodestone-Team/lodestone commit
`405f68c7451c1e875ed0ad5c9efe0dd437e32c38` (2026-11-21).
https://github.com/Lodestone-Team/lodestone/tree/405f68c7451c1e875ed0ad5c9efe0dd437e32c38

This is an **in-progress implementation, not Lodestone feature parity**. The first milestone
is a usable independently supervised instance flow. No Lodestone source, assets, binaries or
runtime dependencies are vendored in this change. The upstream project is AGPL-3.0; preserve
notices and review compatibility/source-distribution obligations before copying/adapting any
upstream implementation. Do not silently change Homedroid's license.

## Milestone 1: implemented paths

- Native Overview shortcut, dashboard Game Servers menu, `/game-servers` direct link and
  selected-cluster-phone API routing. The native shortcut opens the existing authenticated
  in-app control panel, not a new bespoke native instance editor.
- Multiple named Paper/Vanilla/Fabric instances, server-generated IDs, private independent directories,
  explicit Java 17/21/25 and heap limit, game-port allocation, EULA consent (off by default).
- Create, edit while stopped, and remove from the registry **without deleting world files**.
- Per-instance bounded streamed upload of a runnable jar (256 MB), bounded ZIP manifest check,
  atomic file replacement. No uploaded filename is used as a storage path; no extraction.
- On-demand Java runtime installation on ServerService's existing installer queue. It provisions
  Alpine only when requested. No background version/provider calls or new runtime framework.
- Start/stop/restart jobs use the existing Supervisor and serialized reconcile worker. Ordinary
  unrelated Specs stay unchanged; no full-server restart to manage an instance.
- Separate bounded console/log tail and one-line command submission per instance. Console stdin
  uses a 32-command bounded queue and one writer only for interactive processes; an unread pipe
  cannot block an HTTP worker. A queued command is not proof that Minecraft executed it.
- Graceful `stop` command takes priority over pending console commands. Up to 30 seconds to
  save before existing process-group force cleanup. The normal timeout for other daemons remains
  unchanged when no game is being stopped. A forced timeout or Android process death can still
  lose world data: this is not a transactional world-save guarantee.
- Optional autostart on a new foreground-service session and crash-only restart policy. A clean
  console-triggered exit is not automatically restarted. Once a terminal daemon has completed
  cleanup, status/settings/jar checks and desired-spec reconciliation clear stale requested intent;
  no extra Stop is needed. Queued lifecycle jobs, first-start intent and crash backoff are preserved.
- The API's `canEdit` capability gates settings/jar/removal controls. An absent process alone is
  not proof of safe editing: supervision must be terminal and its thread/process no longer alive.
  Conflicting settings/file/lifecycle mutations remain blocked while a game operation is pending.
  `pending` independently disables these UI actions; `canEdit` describes instance ownership.
  Process running is not game-ready.
- Opt-in, attempt-scoped readiness observations for the uploaded Paper/Vanilla instances: new output
  can report startup, readiness and shutdown independently of Supervisor's process state. Old log
  tails are never parsed for readiness. Crashes, replacements and stops invalidate ready state.
  Unrecognized output remains unconfirmed, not ready and not an invented startup failure.
- Dashboard copy uses the existing EN/PT-BR/AR/RU/DE catalogue; native shortcut strings are in
  all ten Android catalogues. No unrelated visual redesign.

### Current user flow (through Sections 11–12)

1. Start Homedroid and open **Game servers → Create Minecraft server**.
2. Choose Paper, Vanilla or Fabric. For automatic first installation, select **Download a verified release**,
   explicitly load releases and review the resolved stable build/Java requirement. For your own
   trusted runnable jar, leave **Upload a trusted jar later** selected; no provider is contacted.
3. Set name, unused port (25566 is suggested), heap and native Java major. Leave memory for Android.
   Review the settings and EULA. Consent is never inferred from another instance. Downloading
   requires explicit EULA acceptance; manual registration can remain unprovisioned without it.
4. Create the instance. Download mode queues an independent verified **first** installation; it
   never starts the server. If queue submission fails, the stopped registration remains for retry.
   Existing jars/worlds/files cannot be automatically replaced. Manual mode keeps the previous
   trusted-jar upload under **Manual jar and removal**. Jar uploads have unknown version provenance.
5. Install the selected Java separately if needed, then explicitly Start. Package/ABI availability
   depends on the phone and Alpine branch. Failures appear in the scoped operation result.
6. Open details/console and join the LAN address with a matching Minecraft Java Edition client.
   **Ready (server-reported)** is not proof of joins/network/plugin health; a live Java process alone
   is not ready. Stop before editing. No automatic world upgrades/downgrades or backup/restore yet.

7. For Paper/Fabric, open **Content** in the instance workspace. Upload only trusted compatible
   server jars. New files end in `.jar.disabled`; inspect declared metadata/dependencies, then enable
   explicitly while stopped. Disable/remove while stopped; removal keeps configuration/data.

Registry: `<filesDir>/game-servers/instances.json`, schema 1. Per-instance data:
`<filesDir>/game-servers/mc-<32 hex digits>/`. Shared runtime binaries remain in the existing
Alpine root. Logs follow Homedroid's existing on-disk/in-memory-only policy.

Deleting a registry entry keeps the directory. There is **no recovery/import UI for those retained
files yet**; the removal confirmation explicitly discloses this. Never automatically move or
modify the existing `/srv/minecraft` Paper module/world. No public tunnel, router change or
Connect service is enabled. No runtime resource measurements or ARM32 support are claimed.

proot is **not a security sandbox**. Game jars have Homedroid's effective access. The first
milestone is admin-only; do not expose game endpoints to viewer/read tokens or claim multi-user
isolation. Java's `-Xmx` limits heap, not total native/process memory. Hosting multiple configured
instances is supported in the model; actual concurrent capacity must be measured on a phone.

## API implemented in this milestone

All paths are authenticated `/api/game-servers`, including `/api/nodes/<id>/game-servers` through
the existing cluster proxy. Mutations retain the dashboard's same-origin/CSRF defenses.

| Method/path | Behavior |
| --- | --- |
| `GET /` | Local instance metadata, process states, `readiness`, requested intent, `canEdit`, scoped operations, LAN address, pending operation and job status; no provider I/O |
| `POST /` | Create a stopped, unprovisioned instance |
| `PUT /<id>` | Patch stopped instance settings; reject unknown keys, invalid types and duplicate/reserved ports |
| `DELETE /<id>?confirm=<id>` | Remove stopped instance's registration, retain data |
| `POST /runtime` | Queue Java installation, body `{ "java": 17 | 21 | 25 }` |
| `GET /catalog/{paper,vanilla,fabric}` | Explicit cached release list; `?refresh=1` forces refresh; provider errors return 502 |
| `GET /catalog/{paper,vanilla,fabric}/<version>` | Resolve newest stable Paper build, exact Vanilla release, or stable Fabric recipe and declared Java |
| `POST /<id>/install` | Queue empty-instance installation, body `{ "version": "1.21.4", "checksum": "<reviewed provider digest>" }`; Fabric also requires `"build":"<loader>/<installer>"`; actual bytes in scoped operation |
| `GET /<id>/content` | Explicit bounded plugin/mod inventory and declared metadata; not part of periodic status |
| `POST /<id>/content?name=<simple.jar>` | Raw trusted Paper plugin/Fabric mod, <=64 MiB, disabled on upload; installed stopped instance only |
| `PUT /<id>/content` | `{ "file": "Example.jar.disabled", "sha256": "<inventory revision>", "action": "enable" }`; actions `enable`, `disable`, `delete`; stopped instance only |
| `POST /<id>/jar` | Raw, bounded runnable-jar upload; stopped instances only |
| `POST /<id>/{start,stop,restart}` | Queue independent lifecycle job; returns an attributed operation ID; follow `pending` and operation results |
| `POST /operations/<operation-id>/cancel` | Request cancellation only while queued; 409 for running, completed, unknown or already-cancelling jobs |
| `GET /<id>/console` | Last 200 lines from that instance |
| `POST /<id>/console` | Queue one game-console line, body `{ "command": "list" }` |

Creation settings: `name`, `software` (`paper`/`vanilla`/`fabric`), `port`, `memoryMb`, `java`,
`acceptEula`, `autoStart`, `restartOnCrash`. IDs are assigned by the server. No arbitrary shell
command, host path, external download URL or JVM argument input is accepted here.

### Readiness contract (Section 2)

`readiness` is an additive, in-memory observation, not a replacement for process `state`, `requested`,
`pending` or `canEdit`. Values: `inactive`, `unconfirmed`, `starting`, `ready`, `stopping`.
No readiness value permits file changes while a process/supervision attempt still owns its files.

- Each process launch gets a private monotonically increasing token within its daemon; a new
  daemon has a new tracker. Late output, completion and console-stop observations carry that token.
- Only newly read output is observed. On-disk/in-memory historical console lines remain viewable
  but never seed the tracker. Failed launches and completed attempts become inactive before backoff.
- Supported prefixes are modern Vanilla `[HH:mm:ss] [Server thread/INFO]: ` and Paper
  `[HH:mm:ss INFO]: `. The entire message must match a known startup/version, stopping or
  `Done (<numeric seconds>s)! For help, type "help"` format (optional `or "?"` suffix).
- Parser input is limited to 2048 characters per line. Bounded ANSI SGR color codes are stripped;
  other control characters, chat/plugin prefixes, wrong levels/threads and malformed lines do not
  establish readiness. Unknown, legacy, translated, modded or changed upstream formats may stay
  unconfirmed. No timeout or network probe guesses ready or declares a startup failure.
- Stop requests and accepted console `stop` commands invalidate readiness immediately; a late
  completion message cannot undo stopping. Ending an attempt clears readiness even on exceptions.
- Observation is not a trust boundary: executable jars/plugins can emit misleading logs. The badge
  deliberately says **server-reported**, not externally verified or safe. No RCON authentication,
  player join or network reachability checks are performed by this section.
- Existing Supervisor restart policy, command queue bounds, process-group cleanup and Section 1's
  editability rules remain authoritative. Only a stable opt-in mode is added to `Spec`; live
  readiness and attempt tokens never participate in spec equality or trigger reconciles.

Reference review: pinned Lodestone `implementations/minecraft/line_parser.rs` and `server.rs`
readiness/stop ordering. Homedroid uses an independently implemented, deliberately narrower
anchored parser; no upstream parser code, assets or dependencies are copied.

## Parity checklist and implementation order

“Implemented” below means there is production code and automated coverage; it does not claim
physical Android Minecraft execution. Everything else remains explicit backlog.

| Lodestone area / upstream source | Homedroid status / next work |
| --- | --- |
| Instance CRUD (`handlers/instance.rs`, `instance_config.rs`) | Foundation implemented; richer metadata, import/export and deletion/recovery flows pending |
| Server lifecycle and EULA (`handlers/instance_server.rs`) | Start/stop/restart, explicit EULA, autostart and crash policy implemented; explicit force-kill UX pending |
| Java / software selection (`implementations/minecraft/`) | Manual runnable Paper/Vanilla jar and Java selection implemented; metadata-driven Java resolution pending |
| Minecraft versions (`instance_config.rs`, Minecraft software providers) | Automatic version/build listing, checksum-verified installation, staged switch and downgrade protections pending |
| Fabric / Forge / NeoForge | Provider/installer work pending; do not expose nonfunctional choices |
| Modrinth mods (`handlers/instance_mods.rs`, `modrinth.rs`) | Search, dependency handling, install/upload/enable/disable/remove and client-mark controls pending |
| Modpacks (`handlers/modpack.rs`, `modpack_update.rs`) | Inspect/create/import, update plans/conflicts/checks/history pending |
| Console/events (`handlers/events.rs`, `monitor.rs`) | Bounded polled logs/commands and attempt-scoped modern Paper/Vanilla readiness observations implemented; event-stream replay and richer console controls pending |
| Performance / players (`handlers/monitor.rs`, `instance_players.rs`) | CPU/RAM sampling, player parsing/lists/counts and dedicated controls pending |
| Configuration (`instance_config.rs`, `configurable.rs`) | Basic stopped instance settings implemented; server.properties/editor and version-aware advanced settings pending |
| Files (`handlers/instance_fs.rs`, `global_fs.rs`) | Only instance jar upload implemented; scoped browser/edit/upload/download/archive operations pending |
| Backups (`core/src/backups`, `handlers/backups.rs`) | Manual/scheduled/live backup, retention, restore/restore-as-new/export pending |
| World backups (`backups/world`, `handlers/world_backups.rs`) | All dedicated world backup operations pending |
| Images/content lineage (`core/src/images`, `docs/instance-images.md`) | Portable content/data images, lineage, import/export/restore pending |
| Existing Homedroid Paper migration (`handlers/instance_import.rs` as behavioral reference) | Pending; old module/data untouched |
| Users and permissions (`auth`, `handlers/users.rs`) | Admin-only through Homedroid auth now; dedicated users/per-instance capabilities pending |
| API keys / CLI compatibility (`handlers/api_keys.rs`) | Existing Homedroid admin tokens can call current routes; Lodestone API/CLI compatibility and scoped game tokens pending |
| Connect / sharing (`core/src/connect`, `services/connect`) | LAN join address only; external opt-in service, Android transport/client compatibility and friends/invites pending |
| Client pack / launcher-derived features (`handlers/server_content.rs`, `launcher_live.rs`, `minecraft_links.rs`, checklist §5) | Pending; user wants functions integrated into Homedroid, not a separate launcher. Android client execution/auth/rendering feasibility and platform adaptations require scoped investigation; see work plan area N |
| Full route-by-route source inventory | In progress; this feature map is not a claim that every upstream file has been audited |

Upstream currently advertises `macros=false` and `generic_instances=false` in
`core/src/capabilities.rs`. Do not promise removed Deno tasks/extensions/Atom instances as current
Host features. Check implementation as well as README/screenshots before expanding the checklist.
Future games are a later provider milestone, not claimed supported by the Minecraft skeleton.

## Validation and release gates

Automated:

```sh
node --test tests/*.test.cjs
# With the normal local Android SDK/JDK:
./gradlew testDebugUnitTest compileDebugKotlin lintDebug
```

- `GameServersCoreTest`: registry/types/ports/IDs, corruption/symlinks, EULA/file preservation,
  bounded runnable-jar validation, independent argv, terminal/live ownership, queued-intent protection
  and missing/first-start daemon behavior.
- `SupervisorTest`: live JVM subprocess tests include console save-before-stop, unaffected sibling
  process identity, nonblocking full console queue and no-restart policy. Section 1 additionally checks
  non-restarting failed exits, crash backoff locks, and terminal edit/reconcile without resurrecting
  the game or changing sibling Minecraft/unrelated service identities.
- `ReadinessCoreTest`: known/unsupported/colored/malformed log formats, chat/plugin false positives,
  attempt-token isolation, stale stop/end/output rejection and stop-over-ready ordering.
- `tests/game-servers.test.cjs`: renderer/action/form contracts, escaping, readiness fallback/precedence,
  edit-lock independence, simulated attempt reset and integration guards.
- `tests/dashboard-mock.test.cjs`: independent instances, provision/start/stop/console/edit/remove,
  invalid input and authentication. Mock hosting never runs Minecraft or downloaded code.
- Optional browser flow: `tests/dashboard-mock/game-servers-check.cjs` (Playwright/Chromium), on a
  **fresh** mock. Exercises two instances, runtime/jar flow, console-triggered clean exit unlocking
  settings/jar without an extra Stop, server-reported readiness, edit/remove and PT-BR at desktop/mobile sizes. Mock jar recognition is deliberately not the real ZIP validator.

Before marking this milestone device-verified: test on ARM64 Android with real Paper and Vanilla
jars, two simultaneous instances, client join, chunk/world saves across stop/restart, app restart,
crash policy, real package installation failures, large fonts, disk pressure, background/screen-off
behavior and unchanged unrelated module PIDs. Measure idle/load CPU and PSS and record hardware,
Minecraft versions and workload. Standalone Kotlin compilation/mock browser QA is not an APK build
or a physical-device test. Complete parity remains blocked on the remaining checklist, not just
these initial device checks.

### Section 1 checkpoint — 2026-12-27

Pushed to the working branch as `fdcd048`; no merge into `main` or release.

- Full Node suite: **596 passed**, no failures/skips.
- Focused JVM suite: **57 passed**, including real helper subprocesses (not Minecraft).
- All-production standalone Kotlin compilation: passed against Android API 36; same generated R
  stub and local-only explicit-Unit workaround in unchanged DeployOps as foundation validation.
  This is **not** Gradle, resource/lint validation or an APK build.
- Updated browser workflow: passed at 1440/390/360 widths plus PT-BR on the simulated API;
  clean console exit unlocks Settings and jar upload. General browser smoke: **94 checks**, no issues.
- No new runtime dependencies, Supervisor restart-model changes or Minecraft data migration.
- Real Android/proot/Minecraft execution and on-device lifecycle/concurrency remain unverified.
  Launcher-derived functions are desired integrated-app backlog, not implemented by Section 1.

### Section 2 checkpoint — 2026-12-27

Completed source checkpoint; pushed separately after Section 1 under the user’s ongoing checkpoint authorization.

- Full Node suite: **599 passed**, no failures/skips.
- Focused JVM suite: **69 passed** (GameServersCoreTest, ReadinessCoreTest, SupervisorCoreTest,
  SupervisorTest). Real helper subprocesses cover persisted-log isolation, current-attempt ready,
  late ready after stop, crash/backoff/restart reset, daemon replacement, unknown output, launch
  failure, and unchanged Minecraft/unrelated sibling identities. They do not run Minecraft.
- All-production standalone Kotlin compilation passed with the same API36/generated-R/local-only
  DeployOps workaround as Section 1. Not a Gradle/resource/lint/APK validation.
- Updated feature browser flow passed at 1440/390/360 plus PT-BR on a fresh simulated API;
  current-attempt ready is displayed while files/settings remain locked. Mobile screenshot reviewed.
- General browser smoke: **94 checks**, no issues. New labels are in EN/PT-BR/AR/RU/DE catalogues.
- No new production dependencies, periodic work, network probes, database/history or server downloads.
  Status polling reads cached observations; existing Supervisor restart/backoff behavior is unchanged.
- Physical Android/proot, real Paper/Vanilla versions/log variants, game joins and plugin health
  remain unverified. Local validation did not build/install an APK; subsequent checkpoint pushes invoke GitHub CI, whose status is separate.

### Section 3 checkpoint — scoped operations and safe queued cancellation

- Lifecycle and Java runtime jobs return stable operation IDs with kind, instance/runtime target,
  queued/running/cancelling/succeeded/failed/cancelled state and bounded error details. These are
  separate from global `Jobs`, so an unrelated install cannot overwrite an instance's last failure.
- One admitted game job; at most 32 completed results, in memory only, with errors limited to
  2048 characters. Each card receives its last retained operation; the header shows current/last work.
  There is no durable audit history or background operation polling beyond the existing page poll.
- Only queued work can be cancelled. Cancellation waits for the shared installer queue to acknowledge
  it before releasing the mutation guard; the callback then performs no work and does not alter
  global Jobs. This prevents accumulating an unbounded queue of cancelled no-op jobs.
- Running Java/package work, process reconciliation and world-saving stops cannot be cancelled by
  this endpoint. It never kills a process or interrupts an unrelated install. Uploads are still
  synchronous bounded HTTP transfers, not cancellable operation records. Byte-level upload/download
  progress and active-job cancellation remain future slices; running state is not a fake percentage.
- The game panel uses its scoped operation state, not another module's global job progress/error.
  Detailed byte progress remains a later slice. Raw diagnostic errors
  are escaped/untranslated; operation kinds/states and cancellation guidance use all five web locales.
- Validation: full Node **603 passed**, focused JVM **75 passed**, all-production standalone Kotlin
  compile, feature browser flow at 1440/390/360 plus PT-BR passed. No Gradle/lint/APK/device validation.

### Section 4 checkpoint — service-session intent and queued recovery

- Extracted Android-free `GameSessionCore`: saved autostart is sampled only at session begin;
  explicit start/stop belongs to that session. Stopping an autostart instance does not silently
  re-enable it until the next session. A new session discards previous manual-start intent.
- Previous Supervisor terminal states cannot cancel a replacement session's initial starts;
  absent daemons, backoff, incomplete cleanup and pending lifecycle targets retain intent.
  Snapshot callers cannot mutate the manager's requested set.
- A new service session attributes an interrupted queued operation as failed (or cancelled if
  cancellation was already requested). Discarded/stale callbacks cannot release a newer job's
  mutation guard. Running work retains admission until its actual completion/finally cleanup.
- Lifecycle work captures the admitting service owner. Owner checks before intent mutation and
  again on the reconcile worker prevent old callbacks from targeting a replacement service.
  A callback rejected before beginning cannot finish/overwrite another global job.
- This is not full transactional runtime-install rollback or Android lifecycle certification.
  An already-running package operation may have partial side effects during service shutdown;
  it remains non-cancellable and retains the game-operation guard until it returns. Broader
  cross-service installer overlap, Android process death, screen-off/phantom-process behavior
  and CPU/PSS measurements remain device/platform gates, not passed checks.
- Automated coverage: **604 Node** and **84 focused JVM** tests plus all-production standalone
  Kotlin compilation. New tests cover session reset/ownership/intent, stale queued recovery and
  retaining running work. No new API or mock Android-session endpoint was added; browser mocks
  do not simulate Android Service lifecycle. No Gradle/lint/APK/phone verification.

### Section 5 checkpoint — instance details, links and draft isolation

- Each card opens **Server details** with an actual read-only overview and a separate **Console**
  panel. Only implemented panels are exposed; no placeholder Files/Backups/Players tabs.
- Bookmark/reload routes: `#game-servers/<generated-instance-id>/overview` or `/console` on the
  dashboard URL. IDs are strictly validated; unknown panels fall back to overview. Links apply
  to the currently selected phone, not a cross-phone authorization or global instance locator.
- Changing phones clears the detail selection/link. A removed/missing instance shows an explicit
  recovery notice rather than silently choosing another server. Back-to-library links are provided.
- Same-instance polling preserves an unsent console draft and an open settings form. Switching
  instance/phone clears console input. Late console fetch/command completions cannot overwrite a
  different route or clear its draft. The overview is read-only and consumes existing authenticated
  instance metadata; no new backend route or separate launcher/UI framework was added.
- Operation completion is explicitly distinguished from game readiness: start/restart success means
  management/reconcile work completed. A later Java/Minecraft crash is shown by process state and
  console, not retroactively converted into a management-operation failure.
- Added a true concurrent claim-versus-cancel regression (50 races) to operation tests. New UI copy
  is in all five web catalogues; new instance names/IDs/addresses remain escaped and untranslated.
- Final first-five-section validation: **610 Node tests**, **85 focused JVM tests**, all-production
  standalone Kotlin compile, feature browser flow at 1440/390/360 plus PT-BR (details, bookmark
  reload, draft preservation, settings-poll preservation, missing-instance recovery), and **94**
  general browser smoke checks passed. Mobile screenshot reviewed. No Gradle/lint/APK/phone claim.
- Manual device handoff: [first-five-section test checklist](game-servers-test-batch-1.md).

## GitHub CI diagnosis and correction

The diagnostic run `52112344577` identified a stale assertion in
`DirectLinksCoreTest.everyDashboardMenuHasAPath`: its expected navigation set omitted the new
`game-servers` entry. The fixture is corrected and an explicit Game Servers direct-link/client-
side detail-route regression is added. The exact-set assertion and all existing test/lint gates
remain enabled. Historical failed runs remain historical; use the corrected commit's complete
Build workflow result, not an older APK-only success, as the validation checkpoint.

Automatic GitHub builds produce APK artifacts separately from the checks job. A successful APK
assembly alone is not a test/lint pass or proof of Android/proot/Minecraft runtime behavior.
Device checks in the handoff remain NOT RUN until tested on a phone. The corrected first-batch run `52113254580` passed both checks and APK assembly at `6cbde5e`.
The user subsequently authorized Sections 6–10; that batch is described below.

## Sections 6–10 checkpoint — provider setup and workspace

Implemented scopes and exclusions are recorded in
[the work plan](game-servers-work-plan.md#sections-6–10--provider-setup-and-focused-game-servers-ui).

- Paper: Fill v3 version array and newest stable build, authoritative Java, SHA-256/source validation.
- Vanilla: v2 manifest, version metadata SHA-1, exact release/server metadata and server SHA-1.
- Provider JSON <=2 MiB, <=5000 entries, 10-minute/16-entry monotonic cache; explicit refresh;
  connect/read/deadline bounds and no redirects. Never called from the periodic instance status API.
- Java 17/21/25 minimum resolver; malformed/unsupported requirements fail closed. Recommended major
  is selected in guided setup; package installation remains explicit. Minimum compatibility does
  not prove arbitrary plugin/runtime compatibility. Uploaded jars remain unknown.
- First installation only: empty/stopped guard, reviewed checksum match, disk preflight, bounded
  streamed transfer, exact published size/digest, runnable manifest check, synced staging, metadata
  then jar activation. `installed.json` is ignored without server.jar. Retry can clean recognized
  interrupted stages; arbitrary existing files/worlds/jars refuse automatic activation.
- Existing manual upload remains explicit and potentially version-changing; it clears managed
  provenance before replacement. It is not an automatic safe downgrade or rollback mechanism.
- `install` uses the existing one-admitted-job/queued-only cancellation model. Actual bytes/known
  total are reported, not invented percentages. An installation never requests a process start.
  Service owner is checked before activation. Running transfers are not actively cancellable.
- Guided software/resources/review creation, explicit provider error/empty/retry states, no automatic
  EULA consent; separate library/detail workspace with local instance navigation. No placeholder
  panels, global redesign or upstream assets/code/framework. All five dashboard locales updated.
- Automated validation: **616 Node**, **1156 standalone JVM**, all-production Kotlin compilation;
  both optional feature browser workflows, desktop/390/360, PT-BR/Arabic/large text, **94** general
  smoke checks, zero issues. Screenshots reviewed. GitHub checks/APK tracked separately at push.
- Local network allowlist prevents live Mojang/Paper downloads. Deterministic parsers/cache/stream
  tests do not prove live providers or Android/proot/Minecraft execution. Actual package installation,
  phone ABI/lifecycle/resources, real client joins and world persistence remain **NOT RUN**.
- New handoff: [Sections 6–10 device checklist](game-servers-test-batch-2.md). Fabric/Forge/NeoForge,
  content/files/players/history, backup/restore, updates/version switching, accounts/sharing and
  Connect remained backlog at that checkpoint. The later expanded authorization resumes unfinished
  work; it does not authorize a main merge, PR or release.


## Sections 11–12 checkpoint — Fabric and trusted manual content

### Fabric installation and trust boundary

Fabric is available in guided setup and the existing-instance first-install flow. The backend uses
`meta.fabricmc.net/v2/versions/game`, `/loader/<game>` and `/installer` to choose stable components
(loader >=0.12, installer >=0.8). Minecraft Java requirements still come from verified Vanilla
metadata. Component versions are bounded numeric labels, not user-supplied URLs or arguments.

It downloads the **server-classifier installer template** at
`https://maven.fabricmc.net/net/fabricmc/fabric-installer/<installer>/fabric-installer-<installer>-server.jar`,
requiring its `.sha256` sidecar. If unavailable/malformed, installation refuses to continue. Fabric
Meta's generated server endpoint is deliberately not used: its source handler does not publish the
expected digest needed for that different, dynamically configured artifact. Template source and
behavior were checked against FabricMC/fabric-meta `ServerBootstrap` and FabricMC/fabric-installer
`ServerLauncher`/`build.gradle` on their master branches; these are references, not vendored code.

A bounded local ZIP rewrite injects `game-version` and `fabric-loader-version` into install.properties.
No jar is executed by Homedroid's install operation. Metadata records the template checksum and
loader/installer, `recipe: fabric-unattended-v1`, and `jarSha256` for the actual configured launcher.
The install request pins both checksum **and** build because different game/loader choices can use
the same template. Existing first-install/no-world-replacement and explicit EULA/start rules remain.

**On first Start the Fabric launcher downloads Minecraft, loader and libraries.** Those downloads
are performed by upstream Fabric, not by Homedroid's template-verification pipeline. The UI says so;
no claim of fully pinned/verified transitive dependencies, offline startup, live provider availability
or successful phone execution is made. Forge/NeoForge/Quilt and version switching are not implemented.

### Content behavior and limits

Paper stores plugins in `plugins/`, Fabric stores mods in `mods/` within that instance only. Up to
128 simple-name `.jar[.disabled]` files, 64 MiB per jar, 1024 directory entries, 256 KiB per metadata
entry, <=50,000 ZIP entries. No extraction or YAML object construction. Fabric schema 1 is inspected;
client-only uploads/enable are refused. Paper top-level name/version scalars are a conservative
subset of YAML (unusual YAML syntax can be rejected rather than evaluated). Declared Fabric
dependencies are shown but **not solved**. No guarantee of Minecraft/loader/plugin compatibility.

Uploaded executable code stays disabled until explicit enable. Enabling/removing needs the current
SHA-256 revision and a stopped, unowned instance. File operations stream/hash outside the manager
status monitor, reserve one game mutation and recheck service owner/stopped state immediately before
commit. Session startup/specs exclude the file-mutation target. Enable/disable renames the jar;
remove deletes only that jar, never configuration/world/data. The UI offers explicit refresh; normal
status polling never inventories or hashes content. Inventory cache is a size/mtime optimization,
not an authenticity guarantee; mutations hash again. proot remains **not a security sandbox**.

Modrinth/browsing, dependency installation, content updates, modpack/resource-pack support,
content history/images and client-side mod execution remain unfinished roadmap work. No skin/cape
or launcher/account feature is claimed by this checkpoint.

Validation and remaining phone/provider gates: [Sections 11–12 handoff](game-servers-test-batch-3.md).
