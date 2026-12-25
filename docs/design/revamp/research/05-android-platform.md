# 05. Android platform: what is possible, and how ready Stride is

Date: 2026-12-24. Scope: platform capabilities only (not visual direction, UX flows, training features, competitors, health features or code architecture).

Legend for evidence: **[V]** verified in the repo or on an official page fetched today; **[R]** recalled from platform knowledge, not re-checked today; **[I]** inferred.

---

## 1. Baseline (from the code)

### 1.1 SDK levels and toolchain [V]

| Item | Value | Where |
|---|---|---|
| compileSdk | 37 (minor 2, i.e. 37.2) | `android/build-logic/convention/src/main/kotlin/stride/StrideSdk.kt:7-10` |
| targetSdk | 36 (Android 16) | `StrideSdk.kt:11` |
| minSdk | 28 (Android 9) | `StrideSdk.kt:12` |
| AGP / Kotlin / KSP | 9.5.3 / 2.4.21 / 2.3.14 | `android/gradle/libs.versions.toml:4-6` |
| Compose BOM | 2026.12.00 | `libs.versions.toml:10` |
| Material 3 (resolved) | 1.5.0 (in the local Gradle cache; the BOM is not pinned per artifact) | `~/.gradle/caches/.../androidx.compose.material3/material3/1.5.0` |
| Navigation 3 | 1.2.1 | `libs.versions.toml:17` |
| Health Connect client | 1.1.0 | `libs.versions.toml:14` |
| WorkManager | 2.12.0 | `libs.versions.toml:24` |
| androidx.core | 1.19.1 | `libs.versions.toml:11` |
| MapLibre | maplibre-compose 0.21.0 + maplibre-native-ffi OpenGL runtime 0.202611.0 | `libs.versions.toml:36-37`, `feature/activities/build.gradle.kts:8-10` |
| Charts | Vico 3.4.0 (compose artifact) | `libs.versions.toml:44`, `core/designsystem/.../chart/VicoSupport.kt` |

The toolchain is current to the month. Nothing here blocks any opportunity below except MapLibre 0.22 (needs Kotlin 2.5.0, see 2.9).

### 1.2 What the app uses today [V]

| Capability | State | Evidence |
|---|---|---|
| Edge-to-edge | Yes | `app/.../MainActivity.kt:47`, `core/ui/.../Insets.kt` |
| Predictive back | Opted in; default NavDisplay behaviour, no custom transitions | `app/src/main/AndroidManifest.xml:30` (`enableOnBackInvokedCallback`), `StrideApp.kt:100`; no `transitionSpec`/`popTransitionSpec` anywhere in `app/src/main` |
| Splash screen API | Yes | `MainActivity.kt:45` |
| Themed (monochrome) launcher icon | Yes | `app/src/main/res/mipmap-anydpi/ic_launcher.xml:6` |
| Navigation 3 | Yes, `NavDisplay`, per-tab back stacks, one hand-written list-detail `SceneStrategy` (Progress only) | `app/.../ui/StrideApp.kt:135-138`, `app/.../navigation/ProgressListDetail.kt:70` |
| Adaptive navigation | `NavigationSuiteScaffold` (bar / rail by window size); own `WidthClass` helper | `StrideApp.kt:108`, `core/ui/.../WindowSize.kt` |
| Dynamic colour | Supported, off by default (brand palette wins) | `core/designsystem/.../theme/Theme.kt:124-131` |
| Reduce motion | Reads system animator scale | `core/designsystem/.../theme/Motion.kt:22-28` |
| Deep links | `stride://` scheme | `AndroidManifest.xml:47-52` |
| Notifications | One channel, one `BigTextStyle` morning report, `IMPORTANCE_DEFAULT`, no actions | `app/.../MorningReportNotifications.kt:43-68` |
| WorkManager | Daily Garmin sync, expedited on-demand sync, daily Health Connect sync, morning report | `core/data/.../sync/SyncManager.kt:53-65`, `healthconnect/HealthConnectWorker.kt:67`, `sync/MorningReportScheduler.kt` |
| Health Connect | Read-only: exercise sessions, distance, heart rate, speed, resting HR, HRV (RMSSD), sleep; history and background read; changes-token sync | `AndroidManifest.xml:11-19`, `core/data/.../healthconnect/HealthConnectGateway.kt:35-41,70-74`, `HealthConnectReader.kt:47-96` |
| Maps | MapLibre + keyless OpenFreeMap styles (dark / positron); offline Canvas fallback; pan/zoom/rotate, pitch disabled | `feature/activities/.../RouteCard.kt:82-83,113-123`, `RouteMapScreen.kt:110-122` |
| Share / files | FileProvider share of FIT workouts ("Send to watch") and `.ics` plan export | `core/ui/.../watch/SendToWatch.kt`, `feature/plan/.../PlanCalendarExporter.kt` |
| Material components in use | `ModalBottomSheet` (8), `SegmentedButton` (6), `PullToRefreshBox` (2), 3 gradient brushes | grep over `app core feature` |

### 1.3 What is not there at all [V: zero matches in `android/` outside build output]

- Home-screen widgets / Glance (`glance`, `AppWidget`)
- App shortcuts (`ShortcutManager`, `shortcuts.xml`)
- Quick Settings tile (`TileService`)
- Live Updates / `ProgressStyle` / any ongoing notification
- Shared element transitions (`SharedTransitionLayout`, `sharedElement`, `sharedBounds`)
- Haptics (`LocalHapticFeedback`, `performHapticFeedback`)
- AGSL / `RuntimeShader`
- Material 3 Expressive APIs (`MotionScheme`, `MaterialShapes`, `LoadingIndicator`, `ButtonGroup`, ...)
- Any Compose animation API (`animate*AsState`, `AnimatedVisibility`, `AnimatedContent`, `Crossfade`, `updateTransition`, `graphicsLayer`): none found; the only motion is Vico's and Material's built-in
- Foreground service, location permission, any location code
- Wear OS module, App Functions, on-device AI (ML Kit / AICore)
- Per-app language config (`locales_config`)
- Health Connect writes of any kind; `PlannedExerciseSessionRecord`; `ExerciseRoute`

None of these has a backlog issue either: `tools/factory/src/backlog/*.ts` has no Android widget, shortcut, tile, Live Update, Wear, haptics or shared-element issue (grep). The iOS backlog does have a Today widget, Siri answer and Apple Watch send (IOS-091/092), so Android is behind iOS on system surfaces.

Useful head start: the widget's data already exists in shared Kotlin, `android/core/shared/src/commonMain/kotlin/org/stride/core/shared/widget/TodayWidget.kt`, with a golden (`today-widget.json`). An Android widget needs UI only, no new engine work.

### 1.4 Decisions already made

- **ADR 0007** (`docs/adr/0007-android-architecture.md`): Kotlin + Compose + Material 3; "Expressive components are used only where they are stable"; Navigation 3; Vico; Health Connect client; compileSdk 37 / targetSdk 36 / minSdk 28; edge-to-edge, predictive back, adaptive layouts; built to Play policy though shipped as a signed APK.
- **ANDF-002** (`tools/factory/src/backlog/andf.ts:91`): "No experimental Material 3 Expressive API is used outside `@Preview` or debug code."
- **ADR 0010**: local-only, no server, no telemetry; Garmin Personal API key on device; AI coach optional, off by default, bring-your-own Anthropic key; notes Garmin's terms reportedly bar using Garmin data to "create or maintain any AI model, AI system or AI generated knowledge base" (not read first-hand).
- **ADR 0011**: Room DB unencrypted at rest, excluded from backup and device transfer.
- **MAP backlog** (`map.ts:11-25`): MapLibre + keyless OpenFreeMap on web and Android; every app keeps an offline no-tiles drawing; tilt off (`map.ts:275`).
- **GOAL.md §2** (line 55): "No real-time / in-run coaching. Stride reasons over completed activities only."
- `docs/android/best-practices.md:13` still says "Material 3 1.4 stable. Expressive APIs may still be `@Experimental…`". That line is now out of date (see 2.1).

---

## 2. Current platform state (December 2026)

All versions below were read today from the official release pages unless marked [R].

| Area | Latest stable | Pre-release | Min API | Source |
|---|---|---|---|---|
| Compose Material 3 | **1.5.0** (18 Nov 2026) | 1.6.0-alpha03 (16 Dec 2026) | 23 [R] | https://developer.android.com/jetpack/androidx/releases/compose-material3 |
| Navigation 3 | **1.2.2** (18 Nov 2026) | 1.3.0-alpha07 (16 Dec 2026) | 23 [R] | https://developer.android.com/jetpack/androidx/releases/navigation3 |
| Material 3 Adaptive (+ adaptive-navigation3) | **1.3.0** (12 Aug 2026) | 1.4.0-alpha03 | 23 [R] | https://developer.android.com/jetpack/androidx/releases/compose-material3-adaptive |
| Glance (app widgets) | **1.2.0** (26 Aug 2026) | 1.3.0-alpha02 (1 Jul 2026) | 23 | https://developer.android.com/jetpack/androidx/releases/glance |
| Health Connect client | **1.1.0** (8 Oct 2025) | 1.2.0-alpha06 (26 Aug 2026) | 24 from 1.2 alpha05; HC itself needs Android 9+ (APK) or 14+ (built in) | https://developer.android.com/jetpack/androidx/releases/health-connect |
| Live Updates | Platform, Android 16 (API 36); `MetricStyle` and semantic colours in Android 17 (API 37) | n/a | 36 for promotion; plain ongoing notification below | https://developer.android.com/develop/ui/views/notifications/live-update , https://developer.android.com/develop/ui/views/notifications/metric-style |
| Compose for Wear OS | **1.7.2** (18 Nov 2026) | 1.8.0-beta01 (16 Dec 2026) | Wear OS 3+ [R] | https://developer.android.com/jetpack/androidx/releases/wear-compose |
| Wear tiles / protolayout | Tiles 1.6, ProtoLayout 1.4 stable (May 2026) | Wear Widgets (Glance + RemoteCompose), no stable label | | https://android-developers.googleblog.com/2026/05/whats-new-wear-os-7.html |
| Watch Face Push | **1.0.0** (8 Apr 2026) | | 33 (Wear OS 6) | https://developer.android.com/jetpack/androidx/releases/wear-watchfacepush |
| App Functions | **1.0.0** (18 Nov 2026) | 1.1.0-alpha02 (16 Dec 2026) | Android 16 at runtime | https://developer.android.com/jetpack/androidx/releases/appfunctions , https://developer.android.com/ai/appfunctions |
| ML Kit GenAI / Gemini Nano | Prompt API, summarise, rewrite, proofread, image description, speech, embeddings; "Decisions" is alpha | Function calling, structured output, caching are experimental | Supported flagship devices only; min API not stated on the pages read | https://developers.google.com/ml-kit/genai , https://developer.android.com/ai/gemini-nano |
| maplibre-compose | **0.22.0** (17 Dec 2026), pre-1.0 | | 24 (since 0.15) | https://github.com/maplibre/maplibre-compose/releases |
| Android 17 | Stable 16 Jun 2026 (API 37), per Android Authority; minor SDKs 37.1 / 37.2 exist (the repo compiles against 37.2) | | | https://developer.android.com/about/versions/17/features |

### 2.1 Material 3 and M3 Expressive: stable now

Material 3 1.5.0 states: "All components and APIs listed under New Material Design 3 Components are stable in 1.5.0, except those listed under Remaining experimental APIs." Stable: `ButtonGroup`, `FloatingToolbar`, `SplitButton`, wavy linear/circular progress indicators, flexible top app bars, the Expressive theming entry points, `MaterialTheme.motionScheme`. Still experimental: `LoadingIndicator`, `MaterialShapes` (`toShape`/`toPath`), and others on that list.

Consequence: ADR 0007's condition ("only where they are stable") and ANDF-002's ban on experimental Expressive APIs are now mostly satisfied by 1.5.0, which the build already resolves. No dependency change is needed to start using stable Expressive components and spring-based motion schemes. The shape-morphing API (`MaterialShapes`) is the one striking piece still behind an opt-in.

Not checked: the exact annotation on each individual API in 1.5.0. Confirm in the API reference before relying on any one.

### 2.2 Navigation 3

- 1.1.0 (8 Apr 2026): shared elements between scenes (pass a `SharedTransitionScope` to `NavDisplay`), `SceneDecoratorStrategy`, typed metadata DSL, overlay scene animations.
- 1.2.0 (23 Sep 2026): result API, KMP deep-link API (`DeepLinkRequest`, `DeepLinkMatcher`, synthetic back stacks), `NavigationBackHandler`, better predictive back (including gestures started mid-transition).
- 1.2.2 fixes a shared-entry rendering bug on interrupted pops. The repo is on 1.2.1; a patch bump.
- 1.3.0 alpha adds `predictivePopTransformSpec` and deferred shared-element seeking during the back gesture. Alpha; wait.

### 2.3 Adaptive

Material 3 Adaptive 1.3.0 ships `adaptive-navigation3` with ready-made `ListDetailSceneStrategy` and `SupportingPaneSceneStrategy`, margins and edge-to-edge for the pane scaffolds, and (from 1.2) levitated and reflow pane strategies plus large / extra-large width classes. The repo hand-rolls one list-detail strategy and does not depend on these artifacts (catalog has only `material3-adaptive-navigation-suite` and `material3-window-size-class`).

[R] Android 16 (target 36) ignores orientation and resizability restrictions on displays of 600dp and wider, with a temporary opt-out; Android 17 (target 37) removes the opt-out. Stride is already resizable, so this is a quality bar, not a blocker.

### 2.4 Glance widgets

Glance 1.2.0 is stable (minSdk 23). Since 1.2 alpha: generated previews (`providePreview`, shown in the widget picker on Android 15+), `requestPinGlanceAppWidget` with a preview size, lambdas as actions without opt-in, a unit-test library (`runGlanceAppWidgetUnitTest`) that needs no device. 1.3 alpha moves towards RemoteCompose rendering (snap scrolling, Wear widgets); not needed.

Limits to plan for: Glance has its own small set of composables; no Canvas, so a sparkline or ring must be rendered to a bitmap; custom fonts are limited; updates are battery-budgeted (push an update from the sync workers rather than poll).

### 2.5 Live Updates and MetricStyle

Requirements (official page): standard, `BigTextStyle`, `CallStyle`, `ProgressStyle` or `MetricStyle`; manifest permission `POST_PROMOTED_NOTIFICATIONS`; `setRequestPromotedOngoing(true)`; ongoing; has a title; no custom `RemoteViews`; not colourised; channel not `IMPORTANCE_MIN`. `NotificationManagerCompat.canPostPromotedNotifications` exists from androidx.core 1.17 (repo has 1.19.1). Promotion happens on Android 16+; OEMs may add criteria. Live Updates bridge to some Wear OS watches.

The usage policy is the important part: a Live Update must be **ongoing, user-initiated and time-sensitive**. "Starting a workout" is named as appropriate. Ambient information, upcoming events and "quick access to app features" are named as inappropriate; the page says to use a widget or Quick Settings tile for those.

So for Stride as it is today (no recording) there is no legitimate Live Update: "today's session" and the morning report are ambient. Live Updates only become available if the maintainer adds something the user starts and watches: run recording, a treadmill or strength timer, or possibly a long first sync / history backfill.

`MetricStyle` (Android 17) shows up to three labelled values (label, value, optional unit) on the lock screen, always-on display and status chip, aimed at health and fitness apps. Android Authority reported it was unclear whether it shipped in the first Android 17 release or a later quarterly release; treat availability on a given device as uncertain.

### 2.6 Health Connect

- 1.1.0 stable has: training plans (`PlannedExerciseSessionRecord` with blocks, steps, performance targets, completion goals; `FEATURE_PLANNED_EXERCISE`), exercise routes (`ExerciseRoute`, `ExerciseRouteRequestContract`), skin temperature, background read, history read, mindfulness and personal health records (experimental), plus the long-standing types: VO2 max, weight, steps, respiratory rate, SpO2, sleep stages, laps and segments.
- 1.2.0 alpha adds activity intensity, a `getChanges` page-size limit, richer `ExerciseSessionRecord`/`ExerciseSegment` fields (incl. RPE), and "matchmaking" APIs that help the user find a data source for the types an app reads. Alpha since July 2025; no reason to leave 1.1.0.
- Training plans: a "training plan app" needs only `WRITE_PLANNED_EXERCISE` plus read of exercise, routes and heart rate; a "workout app" reads the plan and writes the session with `plannedExerciseSessionId`, and Health Connect then fills `completedExerciseSessionId` on the plan. Source: https://developer.android.com/health-and-fitness/guides/health-connect/develop/training-plans
- Device split [R]: Health Connect is a Play Store app on Android 9-13 and part of the system from Android 14. Newer features are gated by `HealthConnectFeatures`, which the repo already checks (`HealthConnectGateway.kt:70-74`).
- Could not verify: which apps actually read planned exercise. A search found no evidence that Garmin Connect, Samsung Health, Fitbit or Pixel Watch consume `PlannedExerciseSessionRecord`. `docs/android/best-practices.md:50-56` records that Garmin Connect only *writes* sessions, HR, distance, speed, elevation and cadence. For a Garmin user, writing plans to Health Connect probably reaches no watch. [I]

### 2.7 Wear OS

Compose for Wear OS 1.7.2 stable with Wear Material 3 (Expressive) and a Navigation 3 artifact; Tiles 1.6 / ProtoLayout 1.4 stable; Wear Widgets (Glance + RemoteCompose) announced as the successor to Tiles, no stability label; Watch Face Push 1.0.0 stable (API 33); Watch Face Format 5; Live Updates on Wear OS 7 replace Ongoing Activities; a standard "Wear Workout Tracker" experience for exercise apps was promised for later in 2026. Wear OS 7 is based on Android 17. Health Services version and status were not checked.

None of this runs on a Garmin watch. Garmin's own route for third-party code is Connect IQ (Monkey C), which is outside the Android platform; the app's existing FIT workout export (PLAN-068/069) is the working bridge to a Garmin.

### 2.8 On-device AI and App Functions

**Gemini Nano via ML Kit GenAI.** Runs in the AICore system service: no network, no key, no cost, prompts not stored. APIs: direct prompt (`GenerativeModel`, text and image in, streaming, system instructions), an `AgentRunner` tool-calling loop, summarisation, rewriting, proofreading, image description, speech recognition / translation / TTS, embeddings; "Decisions" is alpha; function calling, structured output and caching are experimental. Limits stated: only on a supported-device list (recent Pixel, Galaxy and other flagships; Nano 2, 3 or 4 depending on RAM, OS and AICore state); foreground-only (`BACKGROUND_USE_BLOCKED`), so no morning-report generation from a worker; per-app battery quota (`PER_APP_BATTERY_USE_QUOTA_EXCEEDED`, back off up to an hour); `BUSY` errors; token limits. The pages read give no minimum API level and the device table did not load; both unverified. Google's own guidance for reach is a hybrid with cloud Gemini through Firebase, which does not fit local-first.

**App Functions.** `androidx.appfunctions` 1.0.0 is stable; KSP-generated; the app exposes typed functions that an on-device agent can discover and call. Runtime needs Android 16+. As of a May 2026 docs snapshot, the Gemini integration was a private preview that developers apply to join; current status not verified. The shape matches the MCP tools Stride already defines (`get_next_workout_inputs`, `get_training_paces`, `get_plan_week`, ...), and the 1.0 beta notes say naming was aligned with MCP on purpose.

### 2.9 Maps

- The repo is on maplibre-compose 0.21.0 (3 Dec 2026). The library is pre-1.0 and says its API is being reshaped ahead of 1.0.
- **0.22.0 (17 Dec 2026) replaces MapLibre Native on every platform with "mln-rs", an experimental Rust rendering engine**, roughly 300k lines of new code; the maintainer says bugs are likely and to test before shipping. It adds globe, sky and atmosphere, 3D terrain with elevation queries, building roofs and shadows; makes Vulkan the Android default (OpenGL selectable); requires Kotlin 2.5.0 and compileSdk 37.2; removes the separate Android runtime artifacts the repo depends on (`feature/activities/build.gradle.kts:10`).
- Offline: `OfflineStorage` (renamed from `OfflineManager` in 0.20.0) exists for tile packs. Whether it survived the 0.22 engine swap, and PMTiles support, were not stated in the notes read. OpenFreeMap's terms for bulk offline download were not checked.
- 3D terrain also needs an elevation (raster-DEM) tile source; OpenFreeMap's hosted styles were not checked for one.
- Alternatives: Google Maps SDK (API key, Play services, usage billing), Mapbox (token, telemetry, pricing) both conflict with no-keys local-first. osmdroid and Mapsforge/VTM are keyless and offline-capable but dated and not Compose-native. MapLibre remains the right choice. [R]

### 2.10 Small platform APIs

- **App shortcuts** [R]: static `shortcuts.xml` from API 25, works on every supported device; can target the existing `stride://` links.
- **Quick Settings tile** [R]: `TileService` from API 24; a prompt to add the tile (`requestAddTileService`) from API 33.
- **AGSL** [R]: `RuntimeShader` from API 33; `RenderEffect` blur from API 31. Below that, fall back to gradient brushes.
- **Haptics** [R]: Compose `HapticFeedbackType` gained a richer set (confirm, reject, segment tick, toggle, gesture threshold) in Compose 1.8; rich primitives depend on device hardware.
- **Shared elements** [R]: `SharedTransitionLayout` lives in Compose Animation; Navigation 3 has scene-level support since 1.1.0 [V]. Whether every shared-element API has left experimental status in the Compose version the BOM resolves was not checked.
- **Per-app language** [R]: `locales_config` on Android 13+.

### 2.11 Foreground location for run recording [R unless noted]

- A foreground service of type `location` (and `health`) with `FOREGROUND_SERVICE_LOCATION` / `FOREGROUND_SERVICE_HEALTH`, declared types mandatory since Android 14 [V: https://developer.android.com/develop/background-work/services/fgs/service-types]; must be started while the app is visible; needs `ACCESS_FINE_LOCATION` at runtime and an ongoing notification (`POST_NOTIFICATIONS` on 13+).
- Android 16 moved body-sensor access for health services to the granular `android.permission.health.*` permissions.
- Android 17 adds a "location button" for one-time precise location, and Play requires it as the minimum scope for one-time precise location in apps targeting API 37 [V via search: https://android-developers.googleblog.com/2026/03/location-privacy.html]. Continuous run tracking is a different use and still uses the normal permission.
- Location source: Fused Location Provider is in Google Play services (a proprietary dependency the app does not have today); the platform `LocationManager` GPS provider works without it.
- The hard part is not the API: OEM battery managers killing the service, GPS drift and smoothing, auto-pause, crash recovery mid-run, and Play's foreground-service and background-location declarations if the app is ever published.

---

## 3. Opportunities

Device columns: **9-11** = API 28-30, **12-14** = API 31-34, **15+** = API 35 and up.

### 3.1 Home-screen widgets (Glance)

- **Runner gets:** today's session, target pace and readiness on the home screen without opening the app; a week strip; a race countdown; a form / load tile. The most-used surface a training app can have.
- **Local-first fit:** full. Reads Room; updated by the existing sync workers; works offline. Data model already in `core:shared` (`TodayWidget.kt`).
- **Dependency risk:** low. Glance 1.2.0 stable, Google-maintained.
- **Devices:** works on 9-11 (fixed colours, no rounded-corner system styling before 12); 12-14 adds system corner radius and optional Material You colours; 15+ adds generated previews in the picker.
- **Effort:** M for a Today widget in two sizes with tests; +S for each further widget. Charts need bitmap rendering.

### 3.2 Material 3 Expressive and motion

- **Runner gets:** an app that feels alive: springy motion, button groups for range and unit switches, a floating toolbar for workout actions, wavy progress for plan and week completion.
- **Local-first fit:** n/a (pure UI).
- **Dependency risk:** low for the stable set in Material 3 1.5.0 (already resolved). Medium for `MaterialShapes` and `LoadingIndicator` (still experimental; ANDF-002 bans them outside previews).
- **Devices:** all supported versions; nothing here is API-gated.
- **Effort:** M at theme and design-system level (`core/designsystem`), then per-screen adoption. Every Roborazzi baseline changes.
- **Housekeeping:** update `docs/android/best-practices.md:13` and decide whether ANDF-002's rule stays as "no experimental" (my reading: yes, it still works as written).

### 3.3 Shared element transitions and designed predictive back

- **Runner gets:** a run card that grows into the run detail, a metric tile that grows into its chart, the route thumbnail that becomes the map; the back gesture peels the screen back to where it came from. This is the cheapest route to "striking".
- **Local-first fit:** n/a.
- **Dependency risk:** low. Navigation 3 scene-level shared elements stable since 1.1.0; Compose Animation is first-party. Check the experimental status of the specific APIs used.
- **Devices:** shared elements on all versions. The predictive back *gesture preview* needs Android 13+ with gesture navigation, and is on by default for opted-in apps from Android 15 [R]; on 9-12 the transition simply plays on release.
- **Effort:** M. Needs a `SharedTransitionLayout` around `NavDisplay` and keys on three or four pairs of screens. Must honour `LocalReduceMotion`.

### 3.4 Haptics

- **Runner gets:** a tick when scrubbing a chart or the pace ladder, a confirm on "mark done", a threshold bump on pull-to-refresh.
- **Risk / devices:** none / all versions, quality varies by hardware; cheap phones give a plain buzz.
- **Effort:** S. A small wrapper in `core/designsystem` that respects the system touch-feedback setting.

### 3.5 App shortcuts (and richer notifications)

- **Runner gets:** long-press the icon for Today's session, Log check-in, Sync now, Plan. Notification actions on the morning report ("Send to watch", "Log resting HR").
- **Local-first fit:** full. Uses the `stride://` deep links that exist.
- **Risk / devices:** none / all versions.
- **Effort:** S.

### 3.6 AGSL shaders

- **Runner gets:** a signature look no stock component gives: an animated "night track" gradient behind the Today hero, a heat glow on the load chart, a grain or light sweep on the race-day card.
- **Local-first fit:** n/a. Zero dependencies.
- **Devices:** 33+ only (Android 13). On 9-12 it must fall back to a static gradient, so shaders can only ever be decoration. Screenshot tests under Robolectric will not render AGSL faithfully [I]; test the fallback and review the shader on a device.
- **Effort:** S per effect, plus discipline: pause when off-screen and under reduce-motion.

### 3.7 Adaptive layouts done properly

- **Runner gets:** on a foldable or tablet, list-detail for runs and plan weeks, a supporting pane (map beside splits, chart beside explanation).
- **Risk:** low; Material 3 Adaptive 1.3.0 with `adaptive-navigation3` is stable and would replace the hand-written `ProgressListDetailSceneStrategy`.
- **Devices:** all versions; matters only on large screens. Becomes a platform expectation when targeting API 37.
- **Effort:** M. Lower priority unless the maintainer uses a foldable or tablet.

### 3.8 Health Connect: more reads, and plan write-back

- **More reads** (VO2 max, weight, steps, respiratory rate, SpO2, skin temperature, cadence, elevation): each is one permission, one reader and one mapping; all stable in 1.1.0. What the runner gets from each belongs to the health researcher. Effort S each. Device: skin temperature and other newer types depend on `HealthConnectFeatures`; on 9-13 they depend on the installed Health Connect app version.
- **Write training plans** (`PlannedExerciseSessionRecord`): the plan's steps, pace targets and dates become visible to any Health Connect workout app, and completed sessions link back to the planned one. Local-first fit is full (device to device, no server). But it would be the app's **first write permission** (today it is strictly read-only, `AndroidManifest.xml:9`), and for a Garmin user it probably reaches nothing (2.6). Effort M. Device: needs `FEATURE_PLANNED_EXERCISE`; safest on 14+.
- **Exercise routes:** the app already gets GPS from Garmin FIT files (MAP-010). Reading another app's route needs per-route user consent. Only useful for non-Garmin sources. Effort S-M.

### 3.9 Maps: terrain, 3D and offline

- **Runner gets:** a tilted 3D fly-through of a long run or a race course with real relief; maps that work on a plane or a trail with no signal.
- **Local-first fit:** offline packs improve it; today tiles need the network (with a Canvas fallback).
- **Dependency risk: high right now.** Terrain and globe only exist in 0.22.0, on a brand-new experimental engine that needs Kotlin 2.5.0 and changes the API again. The repo's pitch gesture is deliberately off (`RouteMapScreen.kt:122`, `map.ts:275`).
- **Devices:** Vulkan default on 0.22; old or low-end GPUs (typical of 9-11 devices) are the likely trouble spots; OpenGL remains selectable.
- **Effort:** M-L, mostly risk. Offline packs alone on 0.21: M, but check OpenFreeMap's terms and whether `OfflineStorage` carries over to 0.22 first.

### 3.10 On-device AI coach (Gemini Nano)

- **Runner gets:** coach prose with no API key, no cost and no data leaving the phone. That fits local-first better than the current bring-your-own Anthropic key.
- **Fit with the rules:** good on paper. Compute-in-code is unaffected (the model only words facts; `core:shared` already has a number check). Garmin's AI clause (ADR 0010) is about building or maintaining AI models from Garmin data; on-device inference is not training, but nobody has read the clause first-hand and that judgement is the maintainer's.
- **Dependency risk:** medium-high. Proprietary Google system service, device list outside the app's control, model version differs per phone, quotas, foreground-only. Quality is well below a frontier model for nuanced coaching.
- **Devices:** flagship phones from roughly the last two years only; nothing on 9-11; nothing on most mid-range phones. Must be an optional tier with the existing path as fallback.
- **Effort:** M for a provider behind the existing coach interface, plus an evaluation pass on real devices (cannot be tested in CI).

### 3.11 App Functions

- **Runner gets:** "what's my run today?" or "what's my threshold pace?" answered by the phone's assistant from Stride's own computed facts.
- **Fit:** the functions run on device and return computed numbers, which matches compute-in-code. The caller is a cloud assistant, so facts derived from Garmin data leave the device when the user asks. That is a privacy and Garmin-terms decision.
- **Dependency risk:** library is 1.0.0 stable; the only real consumer (Gemini) was in private preview in May 2026.
- **Devices:** Android 16+ only.
- **Effort:** S-M (the fact tools exist in `core:shared`; this is annotation and mapping).

### 3.12 Quick Settings tile

- **Runner gets:** one-tap "Sync now" or "Log check-in" from the shade. Marginal next to a widget and shortcuts.
- **Effort:** S. Devices: all; the add-tile prompt only on 13+.

### 3.13 Live Updates

Only meaningful with a user-started ongoing activity (2.5). Without recording, the one honest use is a long first sync or history backfill progress (`ProgressStyle`), which is S effort on top of making that worker a foreground or user-initiated job. On 9-15 it is an ordinary progress notification; on 16+ a promoted chip; `MetricStyle` on 17 only.

---

## 4. Decisions for the maintainer: run recording and a Wear OS app

GOAL.md lists "no real-time / in-run coaching" as a non-goal, and the maintainer appears to train with a Garmin watch (ADR 0010, the Garmin-first data path, FIT workout export). Both items below are therefore presented as choices, not recommendations.

### 4.1 Phone run recording

For:
- Covers runs without the watch (treadmill with a manual distance, forgotten or flat watch) and friends who have no Garmin.
- Unlocks the most visible modern surfaces: Live Updates, `MetricStyle`, lock-screen pace and distance.
- Recording alone is not "coaching"; it can be done without lifting the non-goal if no advice is given during the run.

Against:
- Duplicates what the Garmin does better (GPS accuracy, heart rate, battery, buttons in the rain).
- Largest single piece of work in this report (L), and the kind that fails in the field, not in tests: OEM background kills, GPS noise, pause logic, recovery after process death. It cannot be covered by the offline gate.
- Adds the app's first sensitive runtime permission (precise location) and a foreground service; today the manifest asks for network, notifications and read-only health data only.
- Fused Location needs Google Play services; staying pure means the raw GPS provider and slower fixes.
- Creates duplicates to reconcile when the watch also recorded the run.
- If audio or haptic pace cues are added later, that is in-run coaching and does need the non-goal lifted.

Device split: works on 9+; service-type declarations from 14; Live Update chip from 16; MetricStyle from 17.

### 4.2 Wear OS app, tile or complication

For: the platform is in good shape (Compose for Wear 1.7.2 stable, Tiles stable, Live Updates bridging, a standard workout tracker arriving); a "today's session" tile is small on its own.

Against: it does nothing on a Garmin. It needs a second app module, a watch for testing, and its own release path. Wear Widgets, the stated successor to Tiles, has no stable label yet, so a tile built now may need redoing.

A Garmin user's equivalent is better FIT workout delivery (exists) or a Connect IQ data field, which is a separate non-Android project.

---

## 5. Recommendations

### Adopt now

| # | Item | Impact | Effort | Stability |
|---|---|---|---|---|
| 1 | Glance Today widget (then week strip, race countdown) | H | M | Stable (Glance 1.2.0) |
| 2 | M3 Expressive stable set + spring motion scheme in the design system | H | M | Stable (Material 3 1.5.0, already resolved) |
| 3 | Shared element transitions + designed predictive back in Navigation 3 | H | M | Stable (Nav3 1.2.x); confirm per-API status |
| 4 | Haptics wrapper | M | S | Stable |
| 5 | App shortcuts and notification actions on the morning report | M | S | Stable |
| 6 | AGSL hero effects with a gradient fallback (decoration only) | M | S | Stable platform API, 33+ only |
| 7 | Housekeeping: Navigation 3 1.2.1 → 1.2.2; correct `docs/android/best-practices.md:13`; stay on maplibre-compose 0.21 and Health Connect 1.1.0 | L | S | n/a |

### Adopt later

| # | Item | Impact | Effort | Stability | Waiting for |
|---|---|---|---|---|---|
| 8 | Adaptive list-detail / supporting panes via `adaptive-navigation3` | M (H on a foldable) | M | Stable (1.3.0) | Phone experience first; required in spirit when targeting API 37 |
| 9 | Extra Health Connect reads | M | S each | Stable (1.1.0) | The health researcher's priorities |
| 10 | Offline map packs | M | M | Pre-1.0 | Tile-provider terms check; 0.22 settling |
| 11 | 3D terrain / fly-through | H (visual) | M-L | Experimental engine | maplibre-compose ≥ 0.22.x proven, Kotlin 2.5, a DEM source |
| 12 | On-device coach tier (Gemini Nano) | M | M | APIs usable; device list narrow | Owner's read of Garmin terms; a supported test device |
| 13 | App Functions for the fact tools | L-M | S-M | Library stable; consumer in preview | Gemini integration open to all; privacy decision |
| 14 | Health Connect training-plan write | L for a Garmin user | M | Stable | Evidence that a watch app the maintainer or friends use reads it |
| 15 | `MaterialShapes` morphing, `LoadingIndicator` | M | S | Experimental | Graduation in Material 3 1.6 |
| 16 | Live Update for long sync / backfill | L | S | Stable (16+) | Only worth it if backfills are long |

### Not at all (unless a decision in section 4 changes)

- **Wear OS app, tiles, complications, Watch Face Push:** no benefit on a Garmin.
- **Live Updates for ambient content** (today's session, morning report): against the platform's stated usage rules; use the widget.
- **Quick Settings tile:** redundant once widgets and shortcuts exist.
- **Google Maps or Mapbox SDKs:** need keys and proprietary services; break the no-keys local-first rule.
- **Firebase hybrid AI fallback:** routes data to a cloud service the user did not configure.
- **Raising to Navigation 3 1.3 alpha, Glance 1.3 alpha, Health Connect 1.2 alpha, maplibre-compose 0.22.0 today:** nothing needed from them that justifies pre-release risk.

### A note on minSdk 28

Everything in "adopt now" works on Android 9 except AGSL (13+), dynamic colour and system widget styling (12+), and the predictive back preview (13+); each degrades cleanly. Android 9-11 gets the same features with plainer rendering. Raising minSdk would remove fallbacks but is not needed for any recommendation. If every friend's phone is on 12 or later, raising to 31 would simplify the design system; that is the maintainer's call and depends on devices I cannot see.

---

## 6. Uncertain or not checked

1. Per-API experimental status inside Material 3 1.5.0 and Compose Animation shared elements; the release notes give the summary, not every annotation.
2. Whether the BOM 2026.12.00 pins Material 3 1.5.0 exactly (the Gradle cache shows 1.5.0 resolved; no Gradle run was made).
3. Gemini Nano: the supported-device table and minimum API level did not load; taken as "recent flagships only".
4. App Functions: whether Gemini's integration has left private preview since May 2026.
5. Which apps read Health Connect planned exercise; no evidence found for Garmin, Samsung, Fitbit or Pixel Watch.
6. `MetricStyle`: whether it is in the first Android 17 release or a later quarterly release.
7. maplibre-compose 0.22: offline storage and PMTiles status after the engine swap; OpenFreeMap terms for bulk download and whether it serves elevation tiles.
8. Health Services (Wear) current version; Vico's latest release (catalog has 3.4.0).
9. Items marked [R] come from platform knowledge and were not re-read today: API levels for shortcuts, Quick Settings, AGSL, per-app language, large-screen rules, foreground-service permission details, minimum SDKs of the Jetpack libraries.
10. Android 17's stable date (16 June 2026) comes from Android Authority via search, not from an official page read directly.
