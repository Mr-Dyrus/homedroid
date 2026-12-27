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
- Multiple named Paper/Vanilla instances, server-generated IDs, private independent directories,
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
- Dashboard copy uses the existing EN/PT-BR/AR/RU/DE catalogue; native shortcut strings are in
  all ten Android catalogues. No unrelated visual redesign.

### Current user flow

1. Start Homedroid, open **Game servers**, then **Create Minecraft server**.
2. Name the instance and choose an unused TCP port (25566 is suggested so the existing Paper
   module can retain 25565), Java version and heap limit. Read the Minecraft EULA and accept it
   only if you agree. Consent is never inferred from another instance.
3. Click **Install Java** if needed. Choose Java appropriate to the exact Minecraft jar you
   intend to run. Availability depends on the device architecture and Alpine package branch;
   installation failures are shown as failed jobs.
4. Upload a trusted runnable Paper or Vanilla server `.jar`. It is executable code, not a
   harmless data file. A runnable manifest does not establish authenticity or compatibility.
5. Start the instance, inspect its console, then join its LAN IPv4 address and chosen port with
   a matching Minecraft Java Edition client. `running` means the process is alive, **not** that
   the server finished loading. Console output remains the readiness/error authority for now.
6. Stop before changing settings or replacing its jar. Back up worlds separately before changing
   Minecraft versions; no automatic backups or downgrade safety exists in this milestone.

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
| `GET /` | Local instance metadata, process states, requested intent, `canEdit`, LAN address, pending operation and job status; no provider I/O |
| `POST /` | Create a stopped, unprovisioned instance |
| `PUT /<id>` | Patch stopped instance settings; reject unknown keys, invalid types and duplicate/reserved ports |
| `DELETE /<id>?confirm=<id>` | Remove stopped instance's registration, retain data |
| `POST /runtime` | Queue Java installation, body `{ "java": 17 | 21 | 25 }` |
| `POST /<id>/jar` | Raw, bounded runnable-jar upload; stopped instances only |
| `POST /<id>/{start,stop,restart}` | Queue independent lifecycle job; follow `pending` and job results |
| `GET /<id>/console` | Last 200 lines from that instance |
| `POST /<id>/console` | Queue one game-console line, body `{ "command": "list" }` |

Creation settings: `name`, `software` (`paper`/`vanilla`), `port`, `memoryMb`, `java`,
`acceptEula`, `autoStart`, `restartOnCrash`. IDs are assigned by the server. No arbitrary shell
command, host path, external download URL or JVM argument input is accepted here.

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
| Console/events (`handlers/events.rs`, `monitor.rs`) | Bounded polled logs/commands implemented; event-stream replay, readiness parsing and richer console controls pending |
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
- `tests/game-servers.test.cjs`: renderer/action/form contracts, escaping and integration guards.
- `tests/dashboard-mock.test.cjs`: independent instances, provision/start/stop/console/edit/remove,
  invalid input and authentication. Mock hosting never runs Minecraft or downloaded code.
- Optional browser flow: `tests/dashboard-mock/game-servers-check.cjs` (Playwright/Chromium), on a
  **fresh** mock. Exercises two instances, runtime/jar flow, console-triggered clean exit unlocking
  settings/jar without an extra Stop, edit/remove and PT-BR at desktop/mobile sizes. Mock jar recognition is deliberately not the real ZIP validator.

Before marking this milestone device-verified: test on ARM64 Android with real Paper and Vanilla
jars, two simultaneous instances, client join, chunk/world saves across stop/restart, app restart,
crash policy, real package installation failures, large fonts, disk pressure, background/screen-off
behavior and unchanged unrelated module PIDs. Measure idle/load CPU and PSS and record hardware,
Minecraft versions and workload. Standalone Kotlin compilation/mock browser QA is not an APK build
or a physical-device test. Complete parity remains blocked on the remaining checklist, not just
these initial device checks.

### Section 1 checkpoint — 2026-12-27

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
