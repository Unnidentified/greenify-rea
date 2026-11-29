# <img src="assets/icon.svg" width="85" height="85" align="absmiddle" alt="greenify-rea icon" /> greenify-rea

[![Android CI](https://github.com/Unnidentified/greenify-rea/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Unnidentified/greenify-rea/actions/workflows/android-ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/Unnidentified/greenify-rea)](https://github.com/Unnidentified/greenify-rea/releases)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
![Android 12–17+](https://img.shields.io/badge/Android-12%E2%80%9317%2B-3DDC84)

Open-source Android app hibernation tool for Android 12+, built from scratch in Kotlin and Jetpack Compose. See [requirements](#requirements) first.

When you "nap" an app, Android stops its background processes and moves it into a stricter Standby Bucket so it stays quiet until you open it again. You can trigger a nap with one tap from the moon button in the Apps top bar, run scheduled passes with `WorkManager`, or let the Recents monitor force-stop apps right when you swipe them away.

Grab the signed APK from [Releases](https://github.com/Unnidentified/greenify-rea/releases/latest) or download a CI build from the [Actions](https://github.com/Unnidentified/greenify-rea/actions) tab.

---

## Why this exists

Old Android hibernation apps ran into two walls on modern Android versions:

- **Slow kill loops:** Legacy tools fired separate `am force-stop` and per-PID `kill -9` commands in nested `O(N^2)` loops over Shizuku, locking up on large app lists.
- **Modern API breakages:** Background `IntentService` calls, untyped foreground services, legacy `AlarmManager` wakeups, and Background Activity Launches all break on Android 12 through 17+.
- **Missing media guards:** Stopping every background package blindly kills music players or apps you left open in Recents on purpose.
- **Telemetry and dated UI:** Many older builds ship analytics SDKs and light-only preference screens.

`greenify-rea` (installed as **Greenify**) replaces that stack in Kotlin and Jetpack Compose with linear `O(N)` command batching, modern Android background APIs, and zero telemetry.

## How it works under the hood

| Part | What it does | Implementation notes |
|---|---|---|
| Command builder | Turns your app list and per-app rules into linear `O(N)` shell calls | `ShellCommandBuilder` emits `am force-stop --user`, `cmd activity make-uid-idle`, `cmd app_hibernation set-state` (Deep Freeze), and `am set-standby-bucket --user`, skipping protected system packages and `EXEMPT` apps |
| Privilege backends | Executes batched commands over one channel | Runs via Shizuku (`ShizukuUserService` AIDL) or a single Root (`su`) shell session without spawning a new shell per app |
| Recents & Audio guard | Keeps music and open Recents tasks alive during a nap | Reads `dumpsys activity recents`, `dumpsys media_session`, `dumpsys audio`, and `AudioManager` before building the stop list |
| Recents swipe monitor | Closes swiped-away apps automatically | `RecentsSwipeMonitorService` compares `dumpsys activity recents` snapshots (gated by `UsageStatsManager` transitions and a 650ms trampoline debounce) |
| AppOps, Hardened Nap & Presets | Cuts off background wakeups without uninstalling apps | Uses `cmd appops` (`RUN_ANY_IN_BACKGROUND`, `RUN_IN_BACKGROUND`, `WAKE_LOCK`, `START_FOREGROUND`, `RUN_USER_INITIATED_JOBS`, `SCHEDULE_EXACT_ALARM`), `pm disable-user` / `pm enable`, plus **Hardened Nap** and one-tap **Play Store Freeze** / **OnePlus Camera** presets |
| Wake-up tracker & live state | Shows awake status in real time and why an app woke back up | Polls `FLAG_STOPPED` and active playback cleanly while correlating `UsageStatsManager` events and `ApplicationExitInfo` inside the per-app sheet and batch wake logs |
| UI & graphics | Keeps scrolling responsive at 120–165Hz | Single-activity Compose `1.13` UI with a 3-tab shell (`Home`, `Apps`, `Panel`) + top-left `Settings`, floating Liquid Glass pill or optional docked `DroidSpaces UI` bar, native Compose `BlurRadiusSpec` progressive edge blur + AGSL TPDF-dithered grain, `@Immutable` state models, synchronous `12 MiB` `AppIconCache`, and `FlowyBottomSheet` overlays |

### Per-app rules and Recents swipe-close

By default, the **Apps** screen opens filtered to **User** + **Awake** sorted **Awake First** (with **Name A–Z**, **Most Wake-ups**, and **Recently Napped** sort options). Both selected filters and sort order persist across restarts, every filter pill displays its live app count inline, and the **Collected** pill sits right after **Sort** so you can pin any user or system app into a custom list. Tapping any app opens an in-window drawer (`FlowyBottomSheet`) with three tabs (`Adjustments`, `Wake Services`, `Wake Logs`). Inside Adjustments you can bookmark to **Collected**, pick a hibernation mode (`Global Default`, `Deep Force-Stop`, `Shallow Standby`, `Deep Freeze (Clears Cache)`, `Exempt`), toggle **Hardened Nap** (`Follow Global`, `Hardened Nap`, `Standard Nap`) and wake-up tracking, override Recents/Audio protection, set **Auto-Close on Recents Swipe** (`Follow Global`, `Auto-Close on Swipe`, `Never Auto-Close`), set and persist a target **Standby Bucket** (with OS read-back verification and ~15s post-boot re-application via `BootApplyWorker`), or toggle AppOps wake-up cut-offs.

Because `RecentsSwipeMonitorService.shouldMonitor` checks both the global switch and every per-app rule, setting even one app to **Auto-Close on Swipe** keeps the lightweight monitor active on boot and after app updates while ignoring everything else.

Long-pressing an app or tapping the checklist icon enters **Batch Selector** mode (pinned fixed at the top while scrolling) for multi-app hibernation, **Collected** list management, policy overrides, AppOps edits, and category component cut-offs. The Moon **Nap** action sits centered in the Apps top bar between Batch Select and Refresh, and in **Settings → Appearance** you can switch the bottom bar to the docked **DroidSpaces UI** (`DroidSpacesSlidingBottomBar`) featuring curved superelliptical top borders (`40.dp × 24.dp`), an adaptive sliding pill that hugs the container corners at either side, and a `52.dp` multi-step curved edge fade with gradual organic grain.

## Requirements

| Requirement | Why |
|---|---|
| Android 12 or newer (`minSdk 31`, `targetSdk 36`, `compileSdk 37.1`) | Required for modern `ApplicationExitInfo`, splash screen attributes, Standby Buckets, AGSL shaders (Android 13+), and Compose progressive edge blur |
| Shizuku **or** Root (`su`) | Non-root mode can inspect apps and open system App Info pages, while silent force-stop, Standby Buckets, Deep Freeze, AppOps, and component disabling require [Shizuku](https://shizuku.rikka.app/) or root (`su` via KernelSU, SukiSU-Nova, Magisk, or APatch) |
| Usage Access (optional) | Needed for wake-up history attribution and screen-awake usage gating inside `RecentsSwipeMonitorService` |
| Notifications (optional) | Lets the **Quick Action** notification and **Recents Swipe Auto-Close** foreground service post their status |

Both Shizuku and Root can be authorized at the same time. Switch between `Auto`, `Shizuku`, `Root (su)`, and `Non-Root` anytime in **Settings**.

## Building locally

You need **JDK 21** and Android SDK (`platforms;android-37.1`, `build-tools;37.0.0`) with Gradle `9.5.0` (included via wrapper).

```bash
git clone https://github.com/Unnidentified/greenify-rea.git
cd greenify-rea

# Run unit tests, Android Lint, and assemble the debug APK
./gradlew testDebugUnitTest lintDebug assembleDebug

# Install directly onto a connected device or emulator
./gradlew installDebug
```

## Project layout

```text
app/src/main/java/com/greenify/reborn/
├── data/            # Preferences, JSON backup/export, Raw Engine Log store, app repository
├── engine/          # Shizuku, Root, Recents/Audio detection, swipe monitor, WorkManager, Quick Tile
├── model/           # Domain models (AppEntry, AppFilterChip, AppSortOrder, PerAppPolicy, SwipeCloseMode)
└── ui/
    ├── components/  # Splash overlay, custom switches, Liquid Glass bottom bar, native progressive edge blur + grain, flowy sheets
    ├── droidspaces/ # 3-tab shell (Home dashboard, Apps top bar with Nap button, Panel, Liquid Glass or docked DroidSpaces bar)
    ├── home/        # Stackable filters, sort menu, pinned batch selector, per-app & batch adjustment sheets
    ├── settings/    # Dual privileges, Hardened Nap, device presets, Working Mode, theme & appearance toggles, Raw Engine Logs viewer
    └── theme/       # Eight themes (Forest Muted default, Follow System, Forest Dark, Sage Light, Mist Light, Midnight Dark, Light, Dark)
docs/                # Lowercase docs (changelog, contributing, handoff, notice, security)
```

## Documentation & License

- [Changelog](docs/changelog.md)
- [Contributing Guidelines](docs/contributing.md)
- [Developer & Agent Handoff](docs/handoff.md)
- [Security Policy](docs/security.md)
- [Attribution & Notice](docs/notice.md)
- Licensed under the [Apache License 2.0](LICENSE).
