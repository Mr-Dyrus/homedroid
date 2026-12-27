# Smoked graphite UI

The default product appearance is smoked graphite with a warm orange accent. This is a
lightweight material treatment, not a live optical simulation of Apple's Liquid Glass.
Readability and server-phone resources take priority over literal transparency.

## Material contract

- Canvas `#0c0c0d`; content surface `#181819`; raised surface `#202021`.
- Foreground `#f5f4f2`; secondary `#c2c0bd`; muted `#a5a3a0`.
- Accent `#ffa45b`, paired with dark `#241307` foreground, never white on orange.
- Content stays opaque. Static hairline rims provide a smoked appearance without backdrop
  sampling. Status indicators retain distinct success, warning and failure colors plus text.
- Rounded panels, smaller rounded-rectangle buttons, quiet active navigation and visible focus
  indicators. Color is concentrated on actions, selected controls and meaningful states.
- No decorative moving light, refraction, particles, lensing, shader canvas or runtime CDN.
- Existing explicit themes, wallpaper-color opt-in, user MacroPad looks and OLED protections
  remain supported. This does not introduce the separately planned bare-bones mode.

## Implementation map

| Surface | Source of appearance |
| --- | --- |
| Dashboard: every route, dialogs, login, command palette and utility controls | Tokens, shared component rules and the `Smoked material system` section in `app/src/main/assets/dashboard.html` |
| Android Overview, Apps, Settings, lock, editors and permission disclosures | `UiTokens.kt`, `MobileUi.kt`, `UiWidgets.kt`, `SmokeDrawable.kt`; individual screens retain their actions and copy |
| Android server Overview hero | `MainActivity.kt`: neutral surface; state conveyed by pill/control instead of a large colored block |
| Native MacroPads | `MacroLookCore.kt`, `MacroPadActivity.kt`: flat keys by default; explicit per-key/look styling wins |
| Dock/screensaver and its editor | `DockFaces.kt`, `DockScreen.kt`, `DockSettings.kt`; Ember default, fading rims follow existing chrome/OLED policy |
| Home-screen widgets | Static `widget.xml` colors and resource drawables, including Android 12+ overrides |
| Desktop companion | `desktop/src/ui.html`, shared responsive CSS across pairing/camera/presets/permissions/activity |
| Direct Share | `app/src/main/assets/direct-share.html`; behavior and translations stay in its existing script |
| App authentication gate | Self-contained CSS in `AppGate.kt`; no outside assets or scripts |
| App identity | Existing vector launcher/favicon artwork recolored, not replaced with raster assets |

No new user-facing text is necessary for this treatment. Existing localized strings,
accessibility semantics, API routes, warnings and test extraction boundaries are retained.
The public marketing website is outside this app redesign.

## Defaults and upgrades

Android's missing `appearance` preference now resolves to `dark`; missing `dynamic_color`
resolves to `false`. Explicit stored values are not overwritten. Missing Dock palette resolves
to `ember`; saved palettes remain intact. The manifest's startup window matches the new dark
first-run palette; explicitly selected light mode is still applied by the activity.

Dashboard defaults use fixed `homedroid-dark`. The early paint script and hydrated preference
schema agree, including on light-system browsers. Stored system/light/fixed choices and legacy
`theme=auto|light|dark` remain supported. The existing schema/version and server preference
storage are unchanged; there is no blanket preference reset on upgrade.

## Resource and lifecycle rules

- Android continues to use only framework Views/Drawables and Kotlin. No Compose migration,
  third-party Android library, RenderScript, live blur or offscreen screenshot buffer.
- `SmokeDrawable` caches Paint/Path/RectF objects; geometry changes only when its bounds do.
  `draw()` neither allocates geometry nor schedules work. Drawables are view-owned, not a
  global Activity-retaining cache. Normal Android invalidation controls rendering.
- Grouped-list measurement compares row identities before allocating/restyling. Repeated
  unchanged measurements do not construct lists/signature strings and new drawables.
- Motion is short and interaction-driven; system-disabled animations are honored for press
  feedback and Dock settings. Status dots do not pulse in the new dashboard material.
- Dashboard/companion/share use static CSS and existing behavior. Default smoke has **no
  backdrop-filter**, not even on the sidebar or header. Existing alternative skins remain
  opt-in. There are no new polling loops, animation-frame loops, service threads or network
  resources for this redesign.
- Preserve font-size preferences, keyboard focus, mobile target sizes, RTL, reduced motion,
  forced colors and high-contrast fallbacks. Large content tables scroll inside their existing
  containers; long mobile controls/resource labels wrap instead of expanding the page.

## Validation

Unit/regression tests:

```sh
node tools/test.mjs --suite node --strict --no-install
source tools/dev.sh
./gradlew testDebugUnitTest compileDebugKotlin lintDebug
```

`tests/smoked-ui.test.cjs` checks first paint/default migration, explicit appearance preservation,
curated Android palette contrast, and guards against adding expensive effects to the new
material. Existing dashboard tests continue to cover all theme contrast pairs and behavior.
`MacroLookCoreTest` checks the flat-key default and explicit look cascade.

Optional real-browser QA (use a locally installed Playwright and Chromium):

```sh
HOST=0.0.0.0 node tests/dashboard-mock/server.cjs
PLAYWRIGHT_MODULE=/path/to/playwright-core CHROME_PATH=/path/to/chrome \
  node tests/dashboard-mock/smoke-check.cjs
```

The mock preview uses synthetic data and password `demo`, not a real server/device.
The browser check covers all dashboard routes at 1440/390/360px, layout variants, saved
light/high-contrast/OLED modes, navigation/command dismissal and large-text RTL. Screens and a
JSON report go to ignored `.tools/ui-qa/screens/` by default. It asserts zero default backdrop
filters and no document-level overflow; this is not a device-RAM or GPU benchmark.

Before a release, verify on a low-memory Android device: initial navigation, large fonts,
keyboard/insets, TalkBack, rotation, lock, widgets, Dock/OLED fading, camera preview and a long
module list. Compare Android Studio/Perfetto heap, frame timings and background process state
against the prior version under the same workload. Browser checks and source compilation do
not substitute for Android runtime, native desktop or cross-browser validation.
