# Game Servers — first five coding sections: device test handoff

Status: source checkpoints and automated checks completed; **device checks below are NOT RUN**.
Use a build of the current `arena/c73f4fdb-homedroid` branch, including Section 5—not the older
foundation APK. No APK was built or installed locally during this batch. Automatic push-triggered GitHub APK jobs
have produced artifacts. Earlier checks failed on a stale navigation expectation; the corrected
commit must pass its full checks before its APK is used as the validated handoff.
Build/resource/lint and
phone testing are separate gates from standalone Kotlin compilation and the simulated preview.

## What this batch includes

1. Terminal state and safe settings/JAR actions.
2. Current-attempt, server-reported readiness.
3. Scoped lifecycle/runtime operation results and queued cancellation.
4. Service-session/autostart intent and stale queued-job recovery (automated coverage only).
5. Instance Overview/Console navigation, bookmarkable links and input isolation.

Automatic server/version downloads, Fabric/Forge/NeoForge, mods/packs, backup/restore, migration,
permissions/sharing, network diagnosis and launcher-derived features are still backlog.

## Preparation

- Back up valuable worlds outside this feature. Use **disposable test instances/data** first.
- Record phone model, Android version, ABI, RAM and exact Homedroid build/commit.
- Keep any existing Paper module/world untouched. Pick two unused ports such as 25566/25567;
  don't reuse 25565 if the original Paper module owns it. Other reservations may differ by device.
- Use trusted official Paper/Vanilla runnable jars with the Java version they require. Executable
  jars run with Homedroid's access; proot is not a sandbox. Start with conservative heap settings;
  heap is not total process memory. The app does not fetch jars automatically yet.
- Two configured instances do not prove the phone can safely host two active servers. Watch
  memory/temperature and stop if Android or existing services become unstable.

## Test cases (all initially NOT RUN)

| # | Test | Expected result |
| --- | --- | --- |
| 1 | Create two instances with different names/ports, provision Java/JAR/EULA individually | Settings, files, console and consent are independent; unrelated modules remain available |
| 2 | Start A and inspect console/status | Starting/unconfirmed until a supported current completion log; Ready is explicitly server-reported, not a connectivity guarantee |
| 3 | While A runs, try its settings/JAR/removal controls; start/stop B if capacity permits | Unsafe controls remain disabled/rejected; A and unrelated services are not restarted |
| 4 | Submit console `stop` to A, wait for actual exit, then edit settings or replace its jar | Ready clears; edits/uploads unlock only after terminal cleanup, without an extra lifecycle Stop |
| 5 | Restart A; inspect previous console history | Historical Done lines cannot establish readiness for the new attempt; world persistence needs an actual game join/save check |
| 6 | If a safe disposable setup allows a controlled failed process exit, test crash restart off/on | Off: terminal and editable after cleanup. On: backoff/restart, still locked; new attempt has no inherited Ready state. Do not corrupt/kill a valuable world |
| 7 | Queue a game action behind an already-running **unrelated** install, then cancel it before it begins | Cancellation waits for queue acknowledgement; target action does not execute; other install is not interrupted. Cancellation is unavailable once game work starts |
| 8 | Test clean Homedroid service stop/start with A opted into autostart and B not opted in | New service session requests A only. A manually stopped within a session stays stopped until explicit start/new session. OS-kill recovery requires separate testing |
| 9 | Open Server details, switch Overview/Console, bookmark/reload its URL, type an unsent command and allow polls, edit settings without submitting and allow polls | Correct instance remains selected; same-instance drafts/forms survive polling. Switching instance/phone clears console draft/selection, not another instance's state |
| 10 | Remove a stopped disposable selected instance from the list | Explicit missing-instance recovery; no silent switch to another console. Data is retained; no recovery/import UI exists yet |
| 11 | Join using a matching Minecraft Java Edition client, create/save disposable world changes, stop/restart and rejoin | Verify actual connectivity and persistence independently of Ready/operation-completed labels |
| 12 | Test screen-off/background, fresh app/service restart, locale/large-text/RTL and device resource use | Record results and hardware. No CPU/PSS, Android background survival or networking result is presumed passed |

Don't deliberately interrupt package writes or world saving just to test cancellation: running work
is intentionally non-cancellable. Management-operation success means the management action finished;
a later Java/server crash is reported through process state/console, not retroactive job failure.
Unsupported/legacy/localized log formats may remain unconfirmed; this alone does not mean failure.

Operation results are bounded (32 completed results, errors up to 2048 characters) and in-memory,
not a durable audit log. Active-operation cancellation, byte-level transfer progress, full cross-
service installer shutdown coordination and transactional runtime rollback remain future work.

## Report template

- Build commit / APK source:
- Device / Android / ABI / RAM:
- Java / server software / Minecraft version / heap / ports:
- Existing modules that stayed online:
- Cases passed / failed / not run:
- Reproduction steps and console excerpt (remove credentials, tokens and private addresses):
- Client join/world-save result:
- Screen-off/resource observations (include duration and measurement method):

Attach screenshots/logs to your report rather than committing runtime data, tokens or worlds.

## GitHub CI diagnosis and correction

The diagnostic run `52112344577` identified a stale assertion in
`DirectLinksCoreTest.everyDashboardMenuHasAPath`: its expected navigation set omitted the new
`game-servers` entry. The fixture is corrected and an explicit Game Servers direct-link/client-
side detail-route regression is added. The exact-set assertion and all existing test/lint gates
remain enabled. Historical failed runs remain historical; use the corrected commit's complete
Build workflow result, not an older APK-only success, as the validation checkpoint.

Automatic GitHub builds produce APK artifacts separately from the checks job. A successful APK
assembly alone is not a test/lint pass or proof of Android/proot/Minecraft runtime behavior.
Device checks in the handoff remain NOT RUN until tested on a phone. No later feature sections
are being implemented while this CI/APK handoff is in progress.
