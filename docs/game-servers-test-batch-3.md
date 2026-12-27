# Game Servers — Sections 11–12 validation and device handoff

**Physical device / live Fabric provider status: NOT RUN.** This is a source checkpoint, not full
Lodestone parity or Android/client compatibility certification. All remaining original roadmap work
is authorized; its progress is tracked separately in [the work plan](game-servers-work-plan.md).

## Implemented slice

- Fabric stable release/loader/installer metadata, reviewed component pin, verified Maven template,
  bounded unattended-launcher recipe and distinct configured-jar provenance. First installation only.
- Per-instance Paper plugins / Fabric mods: inspect, upload disabled, enable, disable, remove jar.
  Real authenticated routes and Content panel, stopped-state/service-owner/revision safeguards.
- EN/PT-BR/AR/RU/DE; browser deep links, escaped metadata, responsive layout and Arabic RTL.

No other loaders, dependency resolver, modpack import, backup/version switching, accounts, skins,
capes or client execution is claimed here. Fabric's own first-start dependency downloads are outside
Homedroid's initial-template verification. Trust only software you are willing to execute with
Homedroid's access. proot is not a sandbox. Never test on a valuable world without an external backup.

## Automated evidence

- All-production standalone Kotlin compilation and focused JVM regression suite passed (123 tests).
- Full standalone JVM suite: 1,173 passed; expected malformed-XML negative fixtures print parser
  diagnostics. Existing standalone-only copied DeployOps/AppGate tooling workarounds remain local;
  actual Gradle/lint/APK results must be read from the pushed checkpoint's GitHub Build.
- Full Node regression suite: 622 passed, including authenticated HTTP content/revision checks.
  GitHub CI status is reported separately with the checkpoint. No skipped failures are accepted.
- New `tests/dashboard-mock/game-content-check.cjs` browser flow passed: Fabric setup/pinning,
  provenance/no autostart, upload-disabled, escaped metadata/dependencies, enable/disable/remove,
  running-server locks, reload/deep link, 1440/390/360 and Arabic RTL, zero page errors.
- Synthetic mock payloads **are not ZIP validation**. Real bounded ZIP/YAML-scalar/Fabric metadata,
  symlink protection, duplicate IDs/names, client-only rejection, revision rehashing, commit-owner
  rejection, safe removal and deterministic Fabric assembly are separately covered by JVM tests.
- Live Maven/Meta/Mojang endpoints are blocked by the workspace host allowlist. Their current
  responses, SHA-256 sidecar availability, template behavior and device execution remain untested.

## Phone checks — every row starts NOT RUN

Use a successful **checks + APK** build from this checkpoint. Record exact commit/build, phone,
Android, ABI, Java package and available RAM/disk. Do not uninstall an existing app/data store to
bypass a signing mismatch. Use disposable new instances and unused non-25565 ports. Keep the legacy
Paper module/world and unrelated daemons running unchanged.

| Case | Procedure / expected evidence | Status |
| --- | --- | --- |
| Fabric catalog | Explicitly load releases; record stable game/loader/installer and Java requirement. No provider request merely opening Game Servers. | NOT RUN |
| Provider errors | Block/disconnect upstream; malformed/missing digest refuses installation with no active jar. Retry is explicit. | NOT RUN |
| Template install | Accept EULA and review; download/assemble completes, metadata distinguishes source checksum, recipe and actual jar SHA-256. Does not start. | NOT RUN |
| Component change | Refresh before review/install. If build no longer matches, refuse activation and require new review even if template checksum is unchanged. | NOT RUN |
| First launch | Install matching native Java; explicitly start. Record actual upstream dependency requests/logs and successful game-ready line. No transitive-verification claim. | NOT RUN |
| Client join | Join with a compatible legally obtained Fabric Java client; test actual gameplay and save/stop/rejoin. Readiness alone is not this evidence. | NOT RUN |
| Fabric mod | Use a trusted compatible server mod and required dependencies. Upload disabled, inspect version/declared constraints, enable stopped, start and verify behavior in-game/logs. | NOT RUN |
| Common filename | Upload a trusted mod whose filename contains a version plus sign, e.g. a Fabric API jar. No path rewriting or dependency auto-install. | NOT RUN |
| Client-only / wrong type | Client-only Fabric, Forge jar and Paper plugin in Fabric refuse upload/enable. Invalid metadata fails without enabling code. | NOT RUN |
| Paper plugin | In an independent disposable Paper instance, upload a trusted plugin disabled, enable stopped, verify actual load/behavior. Fabric instance/world is unchanged. | NOT RUN |
| Running conflicts | During start/run/backoff/stop/cleanup, try upload/enable/disable/remove; reject until stopped and ownership released. Other instances/services remain unchanged. | NOT RUN |
| Duplicates / revision | Same filename case variant or content ID refuses upload. Alter the jar after listing; old revision cannot enable/delete it, even if size/mtime are preserved. | NOT RUN |
| Interrupted upload | Cut connection / stop Android service during transfer. No partial enabled jar; no stale owner commits into a new service session or auto-starts the mutation target. Retry cleans only recognized interrupted content stages; inspect disk and retained files. | NOT RUN |
| Disable/remove | Stop, disable, start: content no longer loads. Stop and remove jar: config/data/world retained; no claim that the mod's world can safely run without it. | NOT RUN |
| Isolation/auth | Unauthenticated/viewer requests cannot inspect/manage content. Correct cluster phone and instance only; switch phone/route during requests and check late-response isolation. | NOT RUN |
| Bounds/storage | Oversized files, too many entries, malformed ZIP/metadata, out-of-space and symlink destinations fail safely. Existing enabled jars/config/world remain unchanged. | NOT RUN |
| Android lifecycle/resources | Screen off/background/foreground/service restart, ARM64 (ARM32 only if native package supports it), PSS/CPU/thermal under load. Record evidence, do not infer capacity from heap settings. | NOT RUN |
| UI/locales | Phone webview + desktop/360px browser, long names, EN/PT-BR/AR/RU/DE, RTL, large text; all controls reachable and no horizontal overflow. | NOT RUN |

## Next dependent work

Instance files/settings, stopped backup/restore and recovery are prerequisites for safe managed
Minecraft/loader updates or switching. Content catalog/dependency management and the rest of areas
A–N, including integrated accounts/client/skins/capes, remain open. The implementation must keep
these limitations visible rather than offering disconnected controls.
