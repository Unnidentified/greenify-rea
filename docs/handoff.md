# Developer & Agent Handoff (`greenify-rea`)

This document captures the current architecture, toolchain, recent implementation decisions, known platform constraints, and verification workflow for picking up development on **Greenify (`greenify-rea`)**.

---

## 1. Current Baseline (`v0.2.2`)

- **Latest release / tag:** `v0.2.2` (`versionCode = 7`, `versionName = "0.2.2"` in [app/build.gradle.kts](../app/build.gradle.kts))
- **Primary branch:** `main`
- **Target platform:** Android 12+ (`minSdk = 31`, `targetSdk = 36`, `compileSdk = 37`, `compileSdkMinor = 1`)
- **UI & build stack:**
  - Kotlin `2.4.21` (built into AGP `9.3.1` — `kotlin-android` plugin is intentionally omitted)
  - Gradle Wrapper `9.5.0` ([gradle-wrapper.properties](../gradle/wrapper/gradle-wrapper.properties))
  - Compose BOM `2026.06.01` with `androidx.compose.ui` & `androidx.compose.foundation` pinned to `1.13.0-alpha03` for `BlurRadiusSpec.verticalGradient`
  - Required local SDK packages: **JDK 21**, Android `platforms;android-37.1`, `build-tools;37.0.0`

---

## 2. Build, Test & Release Commands

Always run with JDK 21:

```bash
# Full local verification (unit tests + Android Lint + debug & unsigned release APKs)
./gradlew testDebugUnitTest --rerun-tasks lintDebug assembleDebug assembleRelease
```

If multiple Android targets (e.g. emulator + physical device) are attached via ADB, pin `ANDROID_SERIAL` before installing:

```bash
adb devices -l
ANDROID_SERIAL=<device-serial> ./gradlew installDebug
```

`assembleRelease` emits `app/build/outputs/apk/release/app-release-unsigned.apk` (with R8 + resource shrinking enabled). Local release artifacts are aligned and signed using Android Build Tools `37.0.0`:

```bash
BT="/opt/homebrew/share/android-commandlinetools/build-tools/37.0.0"
"$BT/zipalign" -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk /tmp/aligned.apk
"$BT/apksigner" sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android --out /tmp/greenify-rea-v0.2.2.apk /tmp/aligned.apk
"$BT/apksigner" verify --print-certs /tmp/greenify-rea-v0.2.2.apk
```

GitHub Actions CI ([android-ci.yml](../.github/workflows/android-ci.yml)) runs `testDebugUnitTest`, `lintDebug`, and `assembleDebug` on pushes/PRs to `main` and uploads `greenify-rea-debug-apk`.

---

## 3. Architecture & Code Map

Source root: [app/src/main/java/com/greenify/reborn/](../app/src/main/java/com/greenify/reborn/)

| Module | Key Files | Responsibilities |
|---|---|---|
| **Models** | [model/Models.kt](../app/src/main/java/com/greenify/reborn/model/Models.kt) | Domain enums and `@Immutable` / `@Serializable` models: `WorkingMode`, `ResolvedBackend`, `ThemeMode` (8 themes; default `FOREST_MUTED`), `StandbyBucket`, `AppFilterChip` (`COLLECTED` first), `AppSortOrder`, `HibernationStrategy`, `HardenedNapMode`, `RecentsProtection`, `SwipeCloseMode`, `PerAppPolicy` (includes `isCollected`, `targetBucket`), `DevicePresets` |
| **Data & Persistence** | [data/AppPreferences.kt](../app/src/main/java/com/greenify/reborn/data/AppPreferences.kt)<br>[data/DeviceAppRepository.kt](../app/src/main/java/com/greenify/reborn/data/DeviceAppRepository.kt)<br>[data/AppLogStore.kt](../app/src/main/java/com/greenify/reborn/data/AppLogStore.kt) | `SharedPreferences` + JSON backup export/import (`activeFilters`, `sortOrder`, `perAppPolicies`), package/bucket inspection, single-pass `FLAG_STOPPED` polling (`queryStoppedStates`), active audio/playback probes, and off-thread diagnostic logging (`Raw Engine Logs`) |
| **Command Builder** | [engine/ShellCommandBuilder.kt](../app/src/main/java/com/greenify/reborn/engine/ShellCommandBuilder.kt) | Pure, side-effect-free `O(N)` command batching (`am force-stop --user`, `cmd activity make-uid-idle`, `am set-standby-bucket --user`, `cmd app_hibernation set-state`, `cmd appops`, `pm disable-user` / `pm enable`, component disabling), Recents/audio `dumpsys` parsers, `parseStandbyBucketOutput`, package/component regex sanitization, Play Store & OnePlus Camera presets |
| **Execution Engine** | [engine/HibernationEngine.kt](../app/src/main/java/com/greenify/reborn/engine/HibernationEngine.kt)<br>[engine/ShizukuUserService.kt](../app/src/main/java/com/greenify/reborn/engine/ShizukuUserService.kt) | Privileged batch execution via Shizuku AIDL binder (`IShellService`) or persistent `su` root shell (`ShellExecLine`), `setStandbyBucket` quiesce+apply+verify+140ms-retry returning `StandbyBucketApplyResult`, and live runtime signal queries |
| **Background & System** | [engine/HibernationWorker.kt](../app/src/main/java/com/greenify/reborn/engine/HibernationWorker.kt)<br>[engine/BootReceiver.kt](../app/src/main/java/com/greenify/reborn/engine/BootReceiver.kt)<br>[engine/RecentsSwipeMonitorService.kt](../app/src/main/java/com/greenify/reborn/engine/RecentsSwipeMonitorService.kt)<br>[engine/HibernateTileService.kt](../app/src/main/java/com/greenify/reborn/engine/HibernateTileService.kt)<br>[engine/AutomationReceiver.kt](../app/src/main/java/com/greenify/reborn/engine/AutomationReceiver.kt)<br>[engine/WakeupTracker.kt](../app/src/main/java/com/greenify/reborn/engine/WakeupTracker.kt) | WorkManager scheduled naps (`HibernationWorker`), ~15s post-boot rule & preset application (`BootApplyWorker` queued by `BootReceiver` on `ACTION_BOOT_COMPLETED`), foreground `specialUse` Recents-swipe auto-close service (`shouldMonitor` honors both global switch and per-app `ALWAYS_CLOSE` rules), QS tile, headless automation broadcast, and `UsageStatsManager` + `ApplicationExitInfo` wake-up correlation |
| **ViewModel** | [ui/GreenifyViewModel.kt](../app/src/main/java/com/greenify/reborn/ui/GreenifyViewModel.kt) | Exposes `uiState: StateFlow<MainUiState>` and isolated `appDetailsState` (preventing sheet loads from recomposing the `Apps` list), filter/sort computation (`MainUiState.filterApps`, `MainUiState.computeFilterCounts`), persisted `Collected` + `targetBucket` mutations, `applyStandbyBucket` instant chip sync, and `refreshAwakeIndicators` |
| **Shell & Navigation** | [MainActivity.kt](../app/src/main/java/com/greenify/reborn/MainActivity.kt)<br>[ui/droidspaces/DroidSpacesShell.kt](../app/src/main/java/com/greenify/reborn/ui/droidspaces/DroidSpacesShell.kt) | Single-activity edge-to-edge host; `DroidSpacesShell` always provides the 3-tab navigation (**Home**, **Apps**, **Panel**) with **Settings** behind the top-left gear icon and **Batch Select + Moon Nap (`24.dp`) + Refresh** on **Apps**. Toggling **DroidSpaces UI** swaps the bottom bar between floating `LiquidBottomTabs` and docked `DroidSpacesSlidingBottomBar` |
| **Apps & Sheets** | [ui/home/HibernationScreen.kt](../app/src/main/java/com/greenify/reborn/ui/home/HibernationScreen.kt)<br>[ui/home/AppAdjustmentsSheets.kt](../app/src/main/java/com/greenify/reborn/ui/home/AppAdjustmentsSheets.kt)<br>[ui/home/BatchAdjustmentsSheet.kt](../app/src/main/java/com/greenify/reborn/ui/home/BatchAdjustmentsSheet.kt) | Search bar, **Sort** dropdown, horizontally scrolling edge-faded filter pills with inline counts (`Collected` first), pinned `BatchHeaderBar` with top scrim, lightweight `AppListRow`, 3-tab `AppDetailSheet` (with bookmark toggle + OS bucket floor read-back notice), and `BatchAdjustmentsSheet` |
| **Effects & Components** | [ui/components/ProgressiveAcrylicStatusBar.kt](../app/src/main/java/com/greenify/reborn/ui/components/ProgressiveAcrylicStatusBar.kt)<br>[ui/components/LiquidBottomBar.kt](../app/src/main/java/com/greenify/reborn/ui/components/LiquidBottomBar.kt)<br>[ui/components/FlowyBottomSheet.kt](../app/src/main/java/com/greenify/reborn/ui/components/FlowyBottomSheet.kt)<br>[ui/components/Components.kt](../app/src/main/java/com/greenify/reborn/ui/components/Components.kt)<br>[ui/components/SplashOverlay.kt](../app/src/main/java/com/greenify/reborn/ui/components/SplashOverlay.kt)<br>[ui/components/ScrollEffects.kt](../app/src/main/java/com/greenify/reborn/ui/components/ScrollEffects.kt) | Native Compose `1.13` `Modifier.progressiveEdgeBlur` (`BlurRadiusSpec.verticalGradient` + API 33+ AGSL TPDF-dithered organic film grain + curved `52.dp` 10-step bottom edge fade), `LiquidBottomTabs`, in-window spring `FlowyBottomSheet`, `AppIconCache` (`12 MiB` byte-budgeted LRU + `onTrimMemory`), `GreenifySwitch`, `PathMeasure` outline-draw splash overlay |
| **Settings & Themes** | [ui/settings/SettingsScreen.kt](../app/src/main/java/com/greenify/reborn/ui/settings/SettingsScreen.kt)<br>[ui/settings/RawLogsSheet.kt](../app/src/main/java/com/greenify/reborn/ui/settings/RawLogsSheet.kt)<br>[ui/theme/Theme.kt](../app/src/main/java/com/greenify/reborn/ui/theme/Theme.kt) | Privilege authorization & dual `Shizuku`/`su` probing, engine presets, automation schedules, 8 Material 3 themes, appearance toggles, JSON backup buttons, and raw command log inspector |

---

## 4. Key Implementation Decisions & Invariants

1. **Standby Bucket Application, Verification & OS Floors:**
   - Android / OEM ROMs (verified on OnePlus OxygenOS CPH2747) sometimes ignore `am set-standby-bucket` while processes are active or clamp an app (e.g. transit/alarm/foreground-exempted apps like Moovit) to a floor such as `Frequent` or `Working Set`, and Android resets standby buckets when the user launches an app.
   - `HibernationEngine.setStandbyBucket` optionally quiesces the app (`am force-stop` + `cmd activity make-uid-idle` when targeting `Rare`/`Restricted`), runs `am set-standby-bucket`, immediately queries `am get-standby-bucket`, retries once after `140ms` if needed, and returns `StandbyBucketApplyResult(requested, verifiedActual, ...)` so the UI shows the true OS-committed bucket while storing `PerAppPolicy.targetBucket` as the desired target. Never silently report an unverified requested bucket as active.
   - `ShellCommandBuilder.buildHibernationCommands` honors `policy.targetBucket ?: globalTargetBucket`, and `BootApplyWorker` re-applies presets and configured per-app policies `15s` after `BOOT_COMPLETED`.

2. **UI & Scroll Performance Invariants (120–165Hz):**
   - `AppListRow` must remain lightweight (no nested `Surface`/`FlowRow` chips per row; uses `SinglePassBadgeWrap` and `@Immutable` models).
   - Keep `appDetailsState` separate from `MainUiState` so opening a sheet never triggers recomposition across the entire `LazyColumn`.
   - `HibernationScreen` pauses periodic `3.5s` `refreshAwakeIndicators()` updates while `listState.isScrollInProgress` is true so background polling never causes frame hitches during a fling.

3. **Curved Bottom Bar & Progressive Edge Blur Geometry:**
   - Do **not** downgrade `compileSdk 37.1`, `AGP 9.3.1`, or `Compose 1.13.0-alpha03` without replacing `BlurRadiusSpec.verticalGradient` in [ProgressiveAcrylicStatusBar.kt](../app/src/main/java/com/greenify/reborn/ui/components/ProgressiveAcrylicStatusBar.kt).
   - Keep AGSL TPDF dithering intact in both top and bottom shaders to prevent 8-bit horizontal banding.
   - In `DroidSpacesShell`, `DroidSpacesSlidingBottomBar` uses `bottomCornerSweepDp = 40.dp` and `bottomCornerDropDp = 24.dp` (`1 - (1 - u^2.2)^(1/2.2)` superellipse). Both `bottomEdgeBlurHeightPx` (`52.dp` curved multi-step fade + gradual grain) and `AdaptiveTabPillShape` (`30.dp × 22.dp` outer edge corners morphing smoothly to `18.dp` in the center tab) depend on matching these proportions.

4. **Strict Security & Platform Rules:**
   - All privileged shell inputs must pass `ShellCommandBuilder.sanitizePackages` / `isSafeComponent` (see [docs/security.md](security.md)).
   - Never add telemetry, crash SDKs, ad SDKs, or `BroadcastReceiver` Background Activity Launches (`AutomationReceiver` delegates headless work to `WorkManager`).
   - Keep non-root mode gracefully functional (inspect packages, filters, App Info launch) with zero crashes when neither Shizuku nor Root is available.

---

## 5. Verification Status & Open Follow-Ups

- **Verified cleanly on `v0.2.2`:**
  - `ShellCommandBuilderTest` (`19` tests) + `WakeupTrackerTest` (`3` tests): `22/22` passed, `0` skipped.
  - `./gradlew lintDebug`: `0` errors.
  - `./gradlew assembleDebug assembleRelease`: succeeded cleanly; release APK aligned & signed cleanly.
  - Visual & behavioral checks on physical OnePlus CPH2747 (Android 17) and emulator: `Collected` filter/persistence, Standby Bucket auto-remediation (`com.tranzmate` -> `Restricted 45`) + read-back & `USE_EXACT_ALARM` OS lock UI diagnostics (`com.minar.birday`), curved `DroidSpacesSlidingBottomBar` corners + `AdaptiveTabPillShape`, `52.dp` bottom blur fade + grain, top-bar `24.dp` Moon button alignment.
- **Suggested next areas to work on:**
  - **Live reboot test for `BootApplyWorker`:** Confirm end-to-end on a physical device across an actual reboot that `BOOT_APPLY` entries appear in **Settings → Raw Engine Logs** ~15 seconds after `ACTION_BOOT_COMPLETED` and re-apply `Play Store Hard Freeze`, `OnePlus Camera`, and per-app `targetBucket` rules (note: `BOOT_APPLY` was observed firing on package/session install, live cold-boot confirmation remains open).
  - **Expand unit test coverage:** Add unit tests covering `AppPreferences` JSON backup round-trip (especially `isCollected` and `targetBucket` preservation), `BootApplyWorker` target filtering logic, and `HibernationEngine.setStandbyBucket` retry edge cases.
  - **Optional release keystore wiring:** Add environment-variable-driven `signingConfigs` in [app/build.gradle.kts](../app/build.gradle.kts) (keeping secrets untracked) or GitHub Release workflow automation so signed release APKs don't require manual `zipalign`/`apksigner` steps.
