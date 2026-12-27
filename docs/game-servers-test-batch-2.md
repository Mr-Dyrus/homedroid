# Game Servers — Sections 6–10: device test handoff

**Device status: NOT RUN.** Source/automated checks are not real Android/proot/Minecraft validation.
The user removed the 30-minute rule and authorized this next five-section batch. Stop after
Section 10 for review; do not interpret the checklist as authorization for subsequent features.

## Implemented batch

6. On-demand Paper releases/newest stable build, bounded cache/transport and parser validation.
7. Vanilla v2 manifest/version/server metadata with published digest verification.
8. Java requirement resolver and installed minimum guards (native Java 17/21/25).
9. Bounded, verified **first** installation in a stopped empty instance, job/progress/provenance.
10. Guided software/resources/review setup and Lodestone-inspired library/instance workspace.

Full scopes/exclusions: [work plan](game-servers-work-plan.md), [tracker/API](game-servers.md).
This is not full Lodestone parity. No loader installs, automatic updates, backup/restore, safe
world-version switching, content/file/players/history features or sharing/Connect in this batch.

## Preparation

- Download the APK artifact from the successful GitHub Build for the batch checkpoint, not an
  older APK-only success. Record exact commit/build, phone model, Android, ABI and available RAM.
- Back up valuable worlds externally. **Use disposable instances.** Keep the original Paper module,
  world and other services untouched; select unused ports such as 25566/25567, not reserved 25565.
- If Android rejects installation due to a signing mismatch, stop. Do not uninstall valuable data
  to bypass the warning. CI test signing is not a guarantee of upgrade compatibility.
- Server jars run with Homedroid's access; proot is not a security boundary. Only run trusted code.
  Native Java availability depends on the ABI and Alpine repository. Heap is not total process RAM.
- Browser previews and fixtures simulate downloads/Java/Minecraft. Their success does not prove
  current upstream availability, actual download speed, package install, client join or world saves.

## Cases (all NOT RUN until results are supplied)

| # | Device test | Expected result | Status |
| --- | --- | --- | --- |
| 1 | Open creation, leave manual source selected; name/resources/review; cancel/back/next | No provider request until explicitly loading releases; forms survive polls; no automatic EULA consent | NOT RUN |
| 2 | Select Paper download, load/refresh releases, choose a release | Numeric releases, newest stable build identity, Java minimum and SHA-256 shown; no snapshot/alpha fallback | NOT RUN |
| 3 | Repeat with Vanilla | Declared Java, exact release, published SHA-1/size/source; no inferred checksum or arbitrary mirror | NOT RUN |
| 4 | Disconnect network before loading/refreshing metadata, then reconnect/retry | Error stays in wizard, drafts retained; retry works; no false successful/empty installation | NOT RUN |
| 5 | Change provider/version while a request is pending; close/reopen or select another phone | Late results never overwrite another selection/modal/phone; no unintended installation | NOT RUN |
| 6 | Attempt download without EULA or with Java below the displayed requirement | Clear refusal; manual registration still possible without EULA; settings can be corrected | NOT RUN |
| 7 | Create empty stopped disposable Paper instance in download mode | Attributed queued/running install, real byte progress, checksum/manifest verification; installed release/build/source persist after app restart; process stays stopped | NOT RUN |
| 8 | Repeat for Vanilla, then install Java explicitly | Correct native package or explicit error; no CPU emulation; start only on explicit action | NOT RUN |
| 9 | Safely interrupt network during a download; if possible restart service before activation | Failed operation, no partial active jar; recognized abandoned staging is cleaned on retry; no world/unrelated file deleted | NOT RUN |
| 10 | Try automatic install on an instance already containing a jar/world/properties | Refused; original jar/world/files unchanged. Do not use valuable data to test this | NOT RUN |
| 11 | Cancel an install only while queued behind an unrelated job | Cancellation awaits acknowledgement; no download/activation, no interruption to the unrelated job. Running cancellation remains unavailable | NOT RUN |
| 12 | Change managed server to Java below its recorded minimum; change software with a jar present | API/UI refuse incompatible or misleading metadata changes | NOT RUN |
| 13 | Replace a disposable managed jar through explicit manual upload | Prior managed version/source claim disappears; new jar is unknown, not falsely labelled as the old managed version | NOT RUN |
| 14 | Library → instance Overview/Console → another instance → back/reload bookmark; type draft and allow polling | Correct phone/server selection, preserved same-instance drafts, no stale console write; explicit missing-server recovery | NOT RUN |
| 15 | Test at phone width, large text, PT-BR and Arabic, plus a light/high-contrast theme and keyboard where available | No page overflow, clear labels/focus/step state, usable local navigation and modal actions; technical/user data not translated | NOT RUN |
| 16 | Explicitly start, join via matching Java Edition client, save disposable world edits, stop/restart/rejoin | Real game connectivity and persistence verified independently of process/Ready/job labels; unrelated service identities unchanged | NOT RUN |
| 17 | Observe foreground/background/screen-off, memory/temperature/storage, then service restart | Record actual Android behavior and CPU/PSS, not assumed success; requested autostart policies respected | NOT RUN |

## Recovery semantics and limits

- Metadata is staged before final jar activation. Metadata without server.jar is ignored. A retry
  can remove only `.game-download-*.part` files recognized as our own stages in an otherwise empty
  directory. No arbitrary tree cleanup/import/restore UI is added.
- Creation and queuing are separate operations. If queuing fails after creation, the stopped
  registration is intentionally retained. Open it and retry **Install server** after resolving
  the error; do not repeatedly create duplicate instances.
- Automatic installation refuses any existing jar/world/configuration. There is no update button
  pretending to provide backup or rollback. Manual trusted uploads remain explicit administrator
  actions and may be dangerous when changing Minecraft versions; keep external backups.
- SHA-1 is the integrity metadata Mojang publishes, not a digital signature or SHA-256 guarantee.
  HTTPS/trusted hosts remain required. Homedroid does not certify third-party executable code.
- A Java minimum check is not a complete plugin/JVM compatibility matrix. Requirements outside
  17–25 or missing metadata fail rather than silently selecting a guessed runtime.

## Results template

- Commit / GitHub run / APK ABI:
- Phone / Android / RAM / available storage:
- Paper / Vanilla release and build / Java:
- Case numbers passed / failed / not run:
- Failure message, console tail and reproduction (redact tokens/addresses as appropriate):
- Actual join + world-save/restart result:
- Other service process identities before/after:
- Idle/load PSS/CPU, thermal/background observations and measurement interval:
