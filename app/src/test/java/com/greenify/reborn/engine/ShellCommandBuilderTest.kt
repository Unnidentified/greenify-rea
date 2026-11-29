package com.greenify.reborn.engine

import com.greenify.reborn.data.DeviceAppRepository
import com.greenify.reborn.data.UserSettingsState
import com.greenify.reborn.model.AppEntry
import com.greenify.reborn.model.AppFilterChip
import com.greenify.reborn.model.AppOpRestriction
import com.greenify.reborn.model.AppSortOrder
import com.greenify.reborn.model.AppWakeupSummary
import com.greenify.reborn.model.DevicePresets
import com.greenify.reborn.model.EnvironmentStatus
import com.greenify.reborn.model.HardenedNapMode
import com.greenify.reborn.model.HibernationStrategy
import com.greenify.reborn.model.PerAppPolicy
import com.greenify.reborn.model.RecentsProtection
import com.greenify.reborn.model.ResolvedBackend
import com.greenify.reborn.model.StandbyBlocker
import com.greenify.reborn.model.StandbyBucket
import com.greenify.reborn.model.SwipeCloseMode
import com.greenify.reborn.model.ThemeMode
import com.greenify.reborn.model.WorkingMode
import com.greenify.reborn.ui.MainUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellCommandBuilderTest {

    @Test
    fun `sanitizePackages removes duplicates protected and malformed names`() {
        val input = listOf(
            "com.example.alpha",
            "com.example.alpha",
            "android",
            "com.android.systemui",
            "com.greenify.reborn",
            "bad;rm -rf /",
            "com.example.beta ",
        )
        assertEquals(
            listOf("com.example.alpha", "com.example.beta"),
            ShellCommandBuilder.sanitizePackages(input),
        )
    }

    @Test
    fun `buildHibernationCommands emits linear O(N) commands respecting per-app strategies`() {
        val packages = listOf("com.example.one", "com.example.two", "com.example.three")
        val policies = mapOf(
            "com.example.two" to PerAppPolicy(strategy = HibernationStrategy.SHALLOW_STANDBY),
            "com.example.three" to PerAppPolicy(strategy = HibernationStrategy.EXEMPT),
        )
        val commands = ShellCommandBuilder.buildHibernationCommands(
            packages = packages,
            globalShallowMode = false,
            targetBucket = StandbyBucket.RARE,
            perAppPolicies = policies,
            userId = 0,
        )
        assertEquals(
            listOf(
                "am force-stop --user 0 com.example.one",
                "cmd activity make-uid-idle --user 0 com.example.one",
                "am set-standby-bucket --user 0 com.example.one rare",
                "am set-standby-bucket --user 0 com.example.two rare",
            ),
            commands,
        )
    }

    @Test
    fun `hardened nap, deep freeze, and device presets emit expected one-shot commands`() {
        val hardened = ShellCommandBuilder.buildHibernationCommands(
            packages = listOf("com.example.alpha", DevicePresets.PLAY_STORE_PACKAGE),
            globalShallowMode = false,
            targetBucket = StandbyBucket.RESTRICTED,
            perAppPolicies = mapOf(
                "com.example.alpha" to PerAppPolicy(hardenedNap = HardenedNapMode.ENABLED),
            ),
            userId = 0,
            globalHardenedNap = false,
            playStoreFreezePreset = true,
        )
        assertTrue(hardened.contains("cmd activity make-uid-idle --user 0 com.example.alpha"))
        assertTrue(hardened.contains("cmd appops set --user 0 com.example.alpha RUN_ANY_IN_BACKGROUND ignore"))
        assertTrue(hardened.contains("cmd appops set --user 0 com.example.alpha RUN_USER_INITIATED_JOBS ignore"))
        assertTrue(hardened.contains("pm disable-user --user 0 com.android.vending"))

        val deepFreeze = ShellCommandBuilder.buildHibernationCommands(
            packages = listOf("com.example.beta"),
            globalShallowMode = false,
            targetBucket = StandbyBucket.RESTRICTED,
            perAppPolicies = mapOf("com.example.beta" to PerAppPolicy(strategy = HibernationStrategy.DEEP_FREEZE)),
            userId = 0,
        )
        assertTrue(deepFreeze.contains("cmd app_hibernation set-state --user 0 com.example.beta true"))

        val camEnable = ShellCommandBuilder.buildOnePlusCameraPresetCommands(enable = true, userId = 0)
        assertTrue(camEnable.contains("cmd appops set --user 0 com.oplus.camera WAKE_LOCK ignore"))
        assertTrue(camEnable.contains("am force-stop --user 0 com.oplus.camera"))

        val camDisable = ShellCommandBuilder.buildOnePlusCameraPresetCommands(enable = false, userId = 0)
        assertTrue(camDisable.contains("cmd appops set --user 0 com.oplus.camera WAKE_LOCK default"))
        assertFalse(camDisable.any { it.startsWith("am force-stop") })
    }

    @Test
    fun `shallow hibernation emits only standby bucket command`() {
        val commands = ShellCommandBuilder.buildHibernationCommands(
            packages = listOf("com.example.one"),
            shallowMode = true,
            userId = 10,
        )
        assertEquals(
            listOf("am set-standby-bucket --user 10 com.example.one restricted"),
            commands,
        )
    }

    @Test
    fun `standby bucket quiescing and output parsing handle restricted and rare transitions`() {
        val cmds = ShellCommandBuilder.buildStandbyBucketCommands(
            packages = listOf("com.example.app"),
            bucket = StandbyBucket.RESTRICTED,
            userId = 0,
            forceIdleBeforeRestrict = true,
        )
        assertEquals(
            listOf(
                "am force-stop --user 0 com.example.app",
                "cmd activity make-uid-idle --user 0 com.example.app",
                "am set-standby-bucket --user 0 com.example.app restricted",
            ),
            cmds,
        )
        val activeCmds = ShellCommandBuilder.buildStandbyBucketCommands(
            packages = listOf("com.example.app"),
            bucket = StandbyBucket.ACTIVE,
            userId = 0,
            forceIdleBeforeRestrict = true,
        )
        assertEquals(
            listOf("am set-standby-bucket --user 0 com.example.app active"),
            activeCmds,
        )
        assertEquals(StandbyBucket.RESTRICTED, ShellCommandBuilder.parseStandbyBucketOutput("45\n"))
        assertEquals(StandbyBucket.FREQUENT, ShellCommandBuilder.parseStandbyBucketOutput("30"))
        assertEquals(StandbyBucket.WORKING_SET, ShellCommandBuilder.parseStandbyBucketOutput("20"))
        assertEquals(StandbyBucket.UNKNOWN, ShellCommandBuilder.parseStandbyBucketOutput("error"))

        val perAppBucketCmds = ShellCommandBuilder.buildHibernationCommands(
            packages = listOf("com.example.app"),
            globalShallowMode = false,
            targetBucket = StandbyBucket.RESTRICTED,
            perAppPolicies = mapOf("com.example.app" to PerAppPolicy(targetBucket = StandbyBucket.RARE)),
            userId = 0,
        )
        assertTrue(perAppBucketCmds.contains("am set-standby-bucket --user 0 com.example.app rare"))
    }

    @Test
    fun `parseRecentsPackages extracts standard tasks and ignores launcher and protected packages`() {
        val sample = """
            * Recent #0: Task{3248488 #934 type=standard A=10490:com.greenify.reborn.debug}
            * Recent #1: Task{ae984b5 #2 type=home I=com.android.launcher/.Launcher}
              realActivity={com.android.launcher/com.android.launcher.Launcher}
            * Recent #2: Task{6462eab #926 type=standard A=10382:com.spotify.music}
              realActivity={com.spotify.music/com.spotify.music.MainActivity}
            * Recent #3: Task{e848155 #910 type=standard A=10385:com.example.notes}
              baseIntent=Intent { cmp=com.example.notes/.MainActivity }
        """.trimIndent()

        assertEquals(
            setOf("com.spotify.music", "com.example.notes"),
            ShellCommandBuilder.parseRecentsPackages(sample),
        )
    }

    @Test
    fun `parseRecentsPackages prefers Visible recent tasks and ignores stale or excluded tasks`() {
        val sample = """
            mHiddenTasks=[Task{2153469 #624 type=standard A=10422:com.github.android}]
              Recent tasks:
              * Recent #0: Task{2b127bd #667 type=standard A=10490:com.greenify.reborn.debug}
                Activities=[ActivityRecord{231332663 u0 com.greenify.reborn.debug/.MainActivity t667}]
                mHasBeenVisible=true
              * Recent #1: Task{37decdd #116 type=standard A=10236:com.google.android.youtube}
                Activities=[]
                mHasBeenVisible=false

              Visible recent tasks (most recent first):
              * RecentTaskInfo #0:
                id=667 userId=0 hasTask=true lastActiveTime=472771825
                realActivity={com.greenify.reborn.debug/com.greenify.reborn.MainActivity}
                isExcluded=false activityType=standard
              * RecentTaskInfo #1:
                id=668 userId=0 hasTask=true lastActiveTime=472771800
                realActivity={com.brave.browser/com.google.android.apps.chrome.Main}
                isExcluded=false activityType=standard
              * RecentTaskInfo #2:
                id=669 userId=0 hasTask=true lastActiveTime=472771700
                realActivity={com.oplus.systemhelper/.Trampoline}
                isExcluded=true activityType=standard
              * RecentTaskInfo #3:
                id=670 userId=0 hasTask=false lastActiveTime=472771600
                realActivity={com.google.android.youtube/.MainActivity}
                isExcluded=false activityType=standard
        """.trimIndent()

        assertEquals(
            setOf("com.brave.browser"),
            ShellCommandBuilder.parseRecentsPackages(sample),
        )
    }

    @Test
    fun `parseActiveMediaPackages detects playing sessions and ignores paused when finer detection enabled`() {
        val mediaDump = """
            Sessions Stack - have 2 sessions:
            package=com.spotify.music
              state=PlaybackState {state=3, position=1200}
            package=com.google.android.youtube
              state=PlaybackState {state=2, position=5000}
        """.trimIndent()

        assertEquals(
            setOf("com.spotify.music"),
            ShellCommandBuilder.parseActiveMediaPackages(mediaDump, "", finerPlaybackDetection = true),
        )
        assertEquals(
            setOf("com.spotify.music", "com.google.android.youtube"),
            ShellCommandBuilder.parseActiveMediaPackages(mediaDump, "", finerPlaybackDetection = false),
        )
    }

    @Test
    fun `filterProtectedPackages shields recents, audio players, foreground and respects overrides`() {
        val requested = listOf(
            "com.spotify.music",
            "com.example.recent",
            "com.example.override",
            "com.example.fg",
            "com.example.idle",
        )
        val policies = mapOf(
            "com.example.override" to PerAppPolicy(recentsProtection = RecentsProtection.ALLOW_HIBERNATION),
        )

        val result = ShellCommandBuilder.filterProtectedPackages(
            requestedPackages = requested,
            recentsPackages = setOf("com.example.recent", "com.example.override"),
            activeAudioPackages = setOf("com.spotify.music"),
            foregroundPackage = "com.example.fg",
            perAppPolicies = policies,
            excludeRecentsApps = true,
            protectActiveAudioApps = true,
            excludeForegroundApp = true,
        )

        assertEquals(listOf("com.example.override", "com.example.idle"), result.eligiblePackages)
        assertTrue(result.skippedReasons.containsKey("com.spotify.music"))
        assertTrue(result.skippedReasons.containsKey("com.example.recent"))
        assertTrue(result.skippedReasons.containsKey("com.example.fg"))
    }

    @Test
    fun `component and appops command builders validate inputs safely`() {
        assertEquals(
            listOf("cmd appops set --user 0 com.example.app WAKE_LOCK ignore"),
            ShellCommandBuilder.buildAppOpCommands(listOf("com.example.app"), AppOpRestriction.WAKE_LOCK, true, 0),
        )
        assertEquals(
            "pm disable-user --user 0 com.example.app/com.example.app.BootReceiver",
            ShellCommandBuilder.buildComponentStateCommand("com.example.app", "com.example.app.BootReceiver", false, 0),
        )
        assertNull(
            ShellCommandBuilder.buildComponentStateCommand("com.example.app", "bad;rm -rf /", false, 0),
        )
    }

    @Test
    fun `composable filterApps layers filters on top of each other`() {
        val apps = listOf(
            AppEntry(
                packageName = "com.user.awake",
                label = "User Awake",
                versionName = "1.0",
                isSystemApp = false,
                isStopped = false,
                inRecents = true,
                standbyBucket = StandbyBucket.ACTIVE,
            ),
            AppEntry(
                packageName = "com.user.nap",
                label = "User Napping",
                versionName = "1.0",
                isSystemApp = false,
                isStopped = true,
                standbyBucket = StandbyBucket.RESTRICTED,
                wakeupSummary = AppWakeupSummary(totalCount = 2),
            ),
            AppEntry(
                packageName = "com.sys.awake",
                label = "System Awake",
                versionName = "1.0",
                isSystemApp = true,
                isStopped = false,
                standbyBucket = StandbyBucket.WORKING_SET,
            ),
        )

        val userAndAwake = MainUiState.filterApps(apps, setOf(AppFilterChip.USER, AppFilterChip.AWAKE), "")
        assertEquals(listOf("com.user.awake"), userAndAwake.map { it.packageName })

        val sysAndAwake = MainUiState.filterApps(apps, setOf(AppFilterChip.SYSTEM, AppFilterChip.AWAKE), "")
        assertEquals(listOf("com.sys.awake"), sysAndAwake.map { it.packageName })

        val wakeupsOnly = MainUiState.filterApps(apps, setOf(AppFilterChip.WAKEUPS), "")
        assertEquals(listOf("com.user.nap"), wakeupsOnly.map { it.packageName })

        // Collected filter must sit right after Sort (first chip before USER) and handle user + system apps
        assertEquals(listOf(AppFilterChip.COLLECTED, AppFilterChip.USER), AppFilterChip.entries.take(2))
        val mixedApps = listOf(
            apps[0].copy(policy = PerAppPolicy(isCollected = true)),
            apps[1],
            apps[2].copy(policy = PerAppPolicy(isCollected = true)),
        )
        assertEquals(
            listOf("com.user.awake", "com.sys.awake"),
            MainUiState.filterApps(mixedApps, setOf(AppFilterChip.COLLECTED), "").map { it.packageName },
        )
        assertEquals(
            listOf("com.user.awake"),
            MainUiState.filterApps(mixedApps, setOf(AppFilterChip.COLLECTED, AppFilterChip.USER), "").map { it.packageName },
        )
        val counts = MainUiState.computeFilterCounts(mixedApps, setOf(AppFilterChip.USER), "")
        assertEquals(2, counts[AppFilterChip.COLLECTED])
        assertEquals(2, counts[AppFilterChip.USER])
        assertEquals(1, counts[AppFilterChip.SYSTEM])
        assertEquals(1, counts[AppFilterChip.AWAKE])
        assertEquals(1, counts[AppFilterChip.NAPPING])
    }

    @Test
    fun `resolveBackend respects preferred mode and auto fallback order`() {
        assertEquals(
            ResolvedBackend.SHIZUKU,
            DeviceAppRepository.resolveBackend(WorkingMode.AUTO, shizukuReady = true, rootAvailable = true),
        )
        assertEquals(
            ResolvedBackend.ROOT,
            DeviceAppRepository.resolveBackend(WorkingMode.AUTO, shizukuReady = false, rootAvailable = true),
        )
        assertEquals(
            ResolvedBackend.ROOT,
            DeviceAppRepository.resolveBackend(WorkingMode.ROOT, shizukuReady = true, rootAvailable = true),
        )
        assertEquals(
            ResolvedBackend.SHIZUKU,
            DeviceAppRepository.resolveBackend(WorkingMode.SHIZUKU, shizukuReady = true, rootAvailable = true),
        )
        assertEquals(
            ResolvedBackend.NON_ROOT,
            DeviceAppRepository.resolveBackend(WorkingMode.SHIZUKU, shizukuReady = false, rootAvailable = true),
        )
    }

    @Test
    fun `default filters are user and awake, and default theme is forest muted without monet override`() {
        assertEquals(setOf(AppFilterChip.USER, AppFilterChip.AWAKE), MainUiState().activeFilters)
        assertEquals(ThemeMode.FOREST_MUTED, UserSettingsState().themeMode)
        assertFalse(UserSettingsState().dynamicColor)
        assertFalse(UserSettingsState().menuBarTint)
        assertFalse(UserSettingsState().droidSpacesUi)
        assertFalse(UserSettingsState().hardenedNapEnabled)
        assertFalse(UserSettingsState().playStoreFreezePreset)
        assertFalse(UserSettingsState().onePlusCameraPreset)
        assertTrue(UserSettingsState().forceMaxRefreshRate)
        assertTrue(UserSettingsState().disableScrollBounce)
        assertEquals(SwipeCloseMode.INHERIT, PerAppPolicy().autoCloseOnSwipe)
        assertTrue(PerAppPolicy().trackWakeups)
        assertTrue(PerAppPolicy().isDefault)
        assertFalse(PerAppPolicy(trackWakeups = false).isDefault)
        assertFalse(PerAppPolicy(hardenedNap = HardenedNapMode.ENABLED).isDefault)
        assertFalse(PerAppPolicy(autoCloseOnSwipe = SwipeCloseMode.ALWAYS_CLOSE).isDefault)
        assertTrue(UserSettingsState().excludeRecentsApps)
        assertTrue(UserSettingsState().protectActiveAudioApps)
        assertTrue(ThemeMode.SYSTEM.resolveDarkTheme(systemDark = true))
        assertFalse(ThemeMode.SYSTEM.resolveDarkTheme(systemDark = false))
        assertTrue(ThemeMode.FOREST_MUTED.resolveDarkTheme(systemDark = false))
        assertTrue(ThemeMode.FOREST_DARK.resolveDarkTheme(systemDark = false))
        assertTrue(ThemeMode.MIDNIGHT_DARK.resolveDarkTheme(systemDark = false))
        assertFalse(ThemeMode.SAGE_LIGHT.resolveDarkTheme(systemDark = true))
        assertFalse(ThemeMode.MIST_LIGHT.resolveDarkTheme(systemDark = true))
    }

    @Test
    fun `degraded status clears once preferred backend is granted`() {
        val shizukuGranted = EnvironmentStatus(
            shizukuInstalled = true,
            shizukuRunning = true,
            shizukuPermissionGranted = true,
            rootAvailable = false,
            usageAccessGranted = false,
            notificationsGranted = false,
            resolvedBackend = ResolvedBackend.SHIZUKU,
        )
        assertFalse(shizukuGranted.isBackendDegraded(WorkingMode.AUTO))
        assertFalse(shizukuGranted.isBackendDegraded(WorkingMode.SHIZUKU))
        assertTrue(shizukuGranted.isBackendDegraded(WorkingMode.ROOT))
    }

    @Test
    fun `swiped away detector returns removed non-protected non-foreground packages`() {
        val skipped = ShellCommandBuilder.findSwipedAwayPackages(
            previousRecents = setOf("com.app.a", "com.app.b", "com.android.systemui"),
            currentRecents = setOf("com.app.b"),
            foregroundPackage = "com.launcher.app",
            excludedPackages = setOf("com.launcher.app"),
        )
        assertEquals(listOf("com.app.a"), skipped)
    }

    @Test
    fun `per-app swipe close mode overrides global setting and only-marked flag`() {
        val alwaysPolicy = PerAppPolicy(autoCloseOnSwipe = SwipeCloseMode.ALWAYS_CLOSE)
        val neverPolicy = PerAppPolicy(autoCloseOnSwipe = SwipeCloseMode.NEVER_CLOSE)
        val exemptAlwaysPolicy = PerAppPolicy(
            strategy = HibernationStrategy.EXEMPT,
            autoCloseOnSwipe = SwipeCloseMode.ALWAYS_CLOSE,
        )
        val inheritOff = UserSettingsState(
            autoCloseSwipedRecents = false,
            perAppPolicies = mapOf("com.app.always" to alwaysPolicy),
        )
        assertTrue(RecentsSwipeMonitorService.shouldMonitor(inheritOff))
        assertTrue(
            RecentsSwipeMonitorService.isEligibleForSwipeClose(
                policy = alwaysPolicy,
                globalEnabled = false,
                onlyMarked = false,
                includeSystem = false,
            ),
        )
        assertFalse(
            RecentsSwipeMonitorService.isEligibleForSwipeClose(
                policy = PerAppPolicy(),
                globalEnabled = false,
                onlyMarked = false,
                includeSystem = false,
            ),
        )
        assertFalse(
            RecentsSwipeMonitorService.isEligibleForSwipeClose(
                policy = neverPolicy,
                globalEnabled = true,
                onlyMarked = false,
                includeSystem = true,
            ),
        )
        assertFalse(
            RecentsSwipeMonitorService.isEligibleForSwipeClose(
                policy = exemptAlwaysPolicy,
                globalEnabled = true,
                onlyMarked = false,
                includeSystem = true,
            ),
        )
        assertTrue(
            RecentsSwipeMonitorService.isEligibleForSwipeClose(
                policy = PerAppPolicy(),
                globalEnabled = true,
                onlyMarked = false,
                includeSystem = false,
            ),
        )
    }

    @Test
    fun `swiped away detector skips current foreground and launcher packages`() {
        val removed = ShellCommandBuilder.findSwipedAwayPackages(
            previousRecents = setOf("com.app.a", "com.app.b", "com.launcher.home", "com.greenify.reborn"),
            currentRecents = setOf("com.app.b"),
            foregroundPackage = "com.app.a",
            excludedPackages = setOf("com.launcher.home"),
        )
        assertTrue(removed.isEmpty())
    }

    @Test
    fun `standby blocker parsers detect background location, exact alarms, whitelist, and bound widgets accurately`() {
        val whitelistDump = """
            system,com.google.android.gms,10365
            user,com.whatsapp,10455
            user-excidle,com.example.chat,10500
        """.trimIndent()
        assertEquals(
            setOf("com.whatsapp", "com.example.chat"),
            ShellCommandBuilder.parseUserDozeWhitelistedPackages(whitelistDump),
        )
        assertEquals(
            setOf("com.google.android.gms"),
            ShellCommandBuilder.parseSystemDozeWhitelistedPackages(whitelistDump),
        )

        val appWidgetDump = """
            Providers:
              [0] provider ProviderId{uid:10435, app:10435, cmp:ComponentInfo{com.minar.birday/com.minar.birday.widgets.EventWidgetProvider}, profile:UserHandle{0}}
            Widgets:
              [0] id=2
                host=HostId{user:0, app:10196, hostId:1025, pkg:com.google.android.apps.nexuslauncher}
                provider=ProviderId{uid:10163, app:10163, cmp:ComponentInfo{com.example.boundwidget/com.example.boundwidget.Widget}, profile:UserHandle{0}}
            Hosts:
              [0] hostId=HostId{user:0}
        """.trimIndent()
        assertEquals(
            setOf("com.example.boundwidget"),
            ShellCommandBuilder.parseBoundWidgetPackages(appWidgetDump),
        )

        val moovitPkgDump = """
            versionCode=1815 minSdk=32 targetSdk=36
            flags=[ HAS_CODE ALLOW_CLEAR_USER_DATA LARGE_HEAP ]
            pkgFlags=[ HAS_CODE ALLOW_CLEAR_USER_DATA LARGE_HEAP ]
              android.permission.ACCESS_FINE_LOCATION: granted=true
              android.permission.ACCESS_BACKGROUND_LOCATION: granted=true
        """.trimIndent()
        val moovitInspection = ShellCommandBuilder.parsePackageBucketInspection(moovitPkgDump)
        assertTrue(moovitInspection.backgroundLocationGranted)
        assertFalse(moovitInspection.useExactAlarmGranted)
        assertFalse(moovitInspection.isSystemPackage)
        assertEquals(36, moovitInspection.targetSdk)

        val moovitBlockers = ShellCommandBuilder.detectStandbyBlockers(
            inspection = moovitInspection,
            appOpsModes = emptyMap(),
            inUserDozeWhitelist = false,
            inSystemDozeWhitelist = false,
            inBoundWidgets = false,
            reportedBucket = StandbyBucket.FREQUENT,
        )
        assertEquals(listOf(StandbyBlocker.BACKGROUND_LOCATION), moovitBlockers)

        val birdayPkgDump = """
            versionCode=40 minSdk=32 targetSdk=37
            flags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]
              android.permission.USE_EXACT_ALARM: granted=true
        """.trimIndent()
        val birdayBlockers = ShellCommandBuilder.detectStandbyBlockers(
            inspection = ShellCommandBuilder.parsePackageBucketInspection(birdayPkgDump),
            appOpsModes = mapOf("SCHEDULE_EXACT_ALARM" to "ignore"),
            inUserDozeWhitelist = false,
            inSystemDozeWhitelist = false,
            inBoundWidgets = false,
            reportedBucket = StandbyBucket.WORKING_SET,
        )
        assertEquals(listOf(StandbyBlocker.USE_EXACT_ALARM_PERMISSION), birdayBlockers)
    }

    @Test
    fun `buildStandbyBlockerClearCommands emits targeted remediation only for Restricted and Rare`() {
        val blockers = listOf(
            StandbyBlocker.BACKGROUND_LOCATION,
            StandbyBlocker.SYSTEM_POWER_EXEMPTION,
            StandbyBlocker.EXACT_ALARM_APPOP,
            StandbyBlocker.USER_DOZE_WHITELIST,
            StandbyBlocker.USE_EXACT_ALARM_PERMISSION,
        )
        val cmds = ShellCommandBuilder.buildStandbyBlockerClearCommands(
            packageName = "com.tranzmate",
            blockers = blockers,
            targetBucket = StandbyBucket.RESTRICTED,
            userId = 0,
        )
        assertEquals(
            listOf(
                "pm revoke --user 0 com.tranzmate android.permission.ACCESS_BACKGROUND_LOCATION",
                "cmd appops set --user 0 com.tranzmate SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS ignore",
                "cmd appops set --user 0 com.tranzmate SCHEDULE_EXACT_ALARM ignore",
                "cmd deviceidle whitelist -com.tranzmate",
            ),
            cmds,
        )
        assertTrue(
            ShellCommandBuilder.buildStandbyBlockerClearCommands(
                packageName = "com.tranzmate",
                blockers = blockers,
                targetBucket = StandbyBucket.WORKING_SET,
                userId = 0,
            ).isEmpty(),
        )
    }
}
