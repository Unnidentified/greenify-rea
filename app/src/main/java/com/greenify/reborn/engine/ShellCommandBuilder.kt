package com.greenify.reborn.engine

import com.greenify.reborn.model.AppOpRestriction
import com.greenify.reborn.model.DevicePresets
import com.greenify.reborn.model.HardenedNapMode
import com.greenify.reborn.model.HibernationStrategy
import com.greenify.reborn.model.PerAppPolicy
import com.greenify.reborn.model.RecentsProtection
import com.greenify.reborn.model.StandbyBlocker
import com.greenify.reborn.model.StandbyBucket

data class ProtectionFilterResult(
    val eligiblePackages: List<String>,
    val skippedReasons: Map<String, String>,
)

data class PackageBucketInspection(
    val backgroundLocationGranted: Boolean = false,
    val useExactAlarmGranted: Boolean = false,
    val isSystemPackage: Boolean = false,
    val targetSdk: Int = 34,
)

/**
 * Builds deduplicated, single-pass shell commands for app hibernation,
 * standby buckets, AppOps wake-up cutoffs, component disabling, and parses
 * system dumpsys signals for Recents & Audio protection.
 */
object ShellCommandBuilder {

    private val SAFE_PACKAGE_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")
    private val SAFE_COMPONENT_REGEX = Regex("^[a-zA-Z0-9_.$]+$")

    private val PROTECTED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.greenify.reborn",
        "com.greenify.reborn.debug",
        "moe.shizuku.privileged.api",
    )

    private val RECENTS_TASK_AFFINITY_REGEX = Regex("""Task\{[^}]*type=standard[^}]*\sA=\d+:([a-zA-Z0-9_.]+)""")
    private val RECENTS_REAL_ACTIVITY_REGEX = Regex("""realActivity=\{([a-zA-Z0-9_.]+)/""")
    private val RECENTS_BASE_ACTIVITY_REGEX = Regex("""baseActivity=\{([a-zA-Z0-9_.]+)/""")
    private val RECENTS_BASE_CMP_REGEX = Regex("""cmp=([a-zA-Z0-9_.]+)/""")
    private val MEDIA_PACKAGE_REGEX = Regex("""package=([a-zA-Z0-9_.]+)""")
    private val MEDIA_STATE_REGEX = Regex("""state=PlaybackState\s*\{state=(\d+)""")
    private val AUDIO_PKG_REGEX = Regex("""(?:pkg|package)[=:]\s*([a-zA-Z0-9_.]+)""")
    private val APPOP_LINE_REGEX = Regex("""^\s*([A-Z0-9_]+):\s*(allow|ignore|deny|default|foreground)\b""")
    private val TARGET_SDK_REGEX = Regex("""\btargetSdk=(\d+)\b""")
    private val WIDGET_PROVIDER_CMP_REGEX = Regex("""cmp:ComponentInfo\{([a-zA-Z0-9_.]+)/""")

    fun sanitizePackages(packages: Iterable<String>): List<String> =
        packages.asSequence()
            .map { it.trim() }
            .filter { SAFE_PACKAGE_REGEX.matches(it) }
            .filterNot { it in PROTECTED_PACKAGES }
            .distinct()
            .toList()

    fun isSafeComponent(packageName: String, className: String): Boolean {
        val pkg = packageName.trim()
        val cls = className.trim()
        return SAFE_PACKAGE_REGEX.matches(pkg) &&
            pkg !in PROTECTED_PACKAGES &&
            SAFE_COMPONENT_REGEX.matches(cls)
    }

    fun filterProtectedPackages(
        requestedPackages: Iterable<String>,
        recentsPackages: Set<String>,
        activeAudioPackages: Set<String>,
        foregroundPackage: String?,
        perAppPolicies: Map<String, PerAppPolicy>,
        excludeRecentsApps: Boolean,
        protectActiveAudioApps: Boolean,
        excludeForegroundApp: Boolean,
        audioPackageHintSet: Set<String> = emptySet(),
    ): ProtectionFilterResult {
        val eligible = mutableListOf<String>()
        val skipped = linkedMapOf<String, String>()

        for (pkg in sanitizePackages(requestedPackages)) {
            val policy = perAppPolicies[pkg] ?: PerAppPolicy()
            if (policy.strategy == HibernationStrategy.EXEMPT) {
                skipped[pkg] = "Exempt by per-app rule"
                continue
            }
            if (excludeForegroundApp && pkg == foregroundPackage) {
                skipped[pkg] = "Currently in foreground"
                continue
            }
            val isPlayingAudio = pkg in activeAudioPackages ||
                (pkg in recentsPackages && pkg in audioPackageHintSet)
            if (protectActiveAudioApps && isPlayingAudio &&
                policy.recentsProtection != RecentsProtection.ALLOW_HIBERNATION
            ) {
                skipped[pkg] = "Active audio / media player"
                continue
            }
            val shouldProtectRecents = when (policy.recentsProtection) {
                RecentsProtection.ALWAYS_PROTECT -> true
                RecentsProtection.ALLOW_HIBERNATION -> false
                RecentsProtection.INHERIT -> excludeRecentsApps
            }
            if (shouldProtectRecents && pkg in recentsPackages) {
                skipped[pkg] = "Open in Recents"
                continue
            }
            eligible += pkg
        }
        return ProtectionFilterResult(eligiblePackages = eligible, skippedReasons = skipped)
    }

    fun buildHibernationCommands(
        packages: Iterable<String>,
        shallowMode: Boolean,
        userId: Int = 0,
    ): List<String> = buildHibernationCommands(
        packages = packages,
        globalShallowMode = shallowMode,
        targetBucket = StandbyBucket.RESTRICTED,
        perAppPolicies = emptyMap(),
        userId = userId,
    )

    val HARDENED_NAP_APPOPS: List<String> = listOf(
        "RUN_ANY_IN_BACKGROUND",
        "RUN_IN_BACKGROUND",
        "START_FOREGROUND",
        "RUN_USER_INITIATED_JOBS",
        "SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS",
    )

    val OPLUS_CAMERA_PRESET_APPOPS: List<String> = listOf(
        "WAKE_LOCK",
        "RUN_ANY_IN_BACKGROUND",
        "RUN_IN_BACKGROUND",
        "START_FOREGROUND",
        "RUN_USER_INITIATED_JOBS",
    )

    fun buildHibernationCommands(
        packages: Iterable<String>,
        globalShallowMode: Boolean,
        targetBucket: StandbyBucket,
        perAppPolicies: Map<String, PerAppPolicy>,
        userId: Int = 0,
        globalHardenedNap: Boolean = false,
        playStoreFreezePreset: Boolean = false,
    ): List<String> {
        val sanitized = sanitizePackages(packages)
        if (sanitized.isEmpty()) return emptyList()
        val bucketArg = targetBucket.shellArg ?: "restricted"

        return sanitized.flatMap { pkg ->
            val policy = perAppPolicies[pkg] ?: PerAppPolicy()
            val strategy = policy.strategy
            if (strategy == HibernationStrategy.EXEMPT) return@flatMap emptyList()

            if (playStoreFreezePreset && pkg == DevicePresets.PLAY_STORE_PACKAGE) {
                return@flatMap buildPlayStorePresetCommands(freeze = true, userId = userId)
            }

            val pkgBucketArg = policy.targetBucket?.shellArg ?: bucketArg
            val useHardened = when (policy.hardenedNap) {
                HardenedNapMode.ENABLED -> true
                HardenedNapMode.DISABLED -> false
                HardenedNapMode.INHERIT -> globalHardenedNap
            }

            val cmds = mutableListOf<String>()
            when (strategy) {
                HibernationStrategy.SHALLOW_STANDBY -> {
                    cmds += "am set-standby-bucket --user $userId $pkg $pkgBucketArg"
                }
                HibernationStrategy.DEEP_FREEZE -> {
                    cmds += "am force-stop --user $userId $pkg"
                    cmds += "cmd app_hibernation set-state --user $userId $pkg true"
                    cmds += "am set-standby-bucket --user $userId $pkg $pkgBucketArg"
                }
                HibernationStrategy.DEEP_FORCE_STOP -> {
                    cmds += "am force-stop --user $userId $pkg"
                    cmds += "cmd activity make-uid-idle --user $userId $pkg"
                    cmds += "am set-standby-bucket --user $userId $pkg $pkgBucketArg"
                }
                HibernationStrategy.GLOBAL_DEFAULT -> {
                    if (globalShallowMode) {
                        cmds += "am set-standby-bucket --user $userId $pkg $pkgBucketArg"
                    } else {
                        cmds += "am force-stop --user $userId $pkg"
                        cmds += "cmd activity make-uid-idle --user $userId $pkg"
                        cmds += "am set-standby-bucket --user $userId $pkg $pkgBucketArg"
                    }
                }
                HibernationStrategy.EXEMPT -> Unit
            }
            if (useHardened && strategy != HibernationStrategy.SHALLOW_STANDBY) {
                HARDENED_NAP_APPOPS.forEach { op ->
                    cmds += "cmd appops set --user $userId $pkg $op ignore"
                }
            }
            cmds
        }
    }

    fun buildPlayStorePresetCommands(freeze: Boolean, userId: Int = 0): List<String> {
        val pkg = DevicePresets.PLAY_STORE_PACKAGE
        return if (freeze) {
            listOf(
                "am force-stop --user $userId $pkg",
                "pm disable-user --user $userId $pkg",
            )
        } else {
            listOf("pm enable --user $userId $pkg")
        }
    }

    fun buildOnePlusCameraPresetCommands(enable: Boolean, userId: Int = 0): List<String> {
        val pkg = DevicePresets.OPLUS_CAMERA_PACKAGE
        val mode = if (enable) "ignore" else "default"
        val cmds = OPLUS_CAMERA_PRESET_APPOPS.map { op ->
            "cmd appops set --user $userId $pkg $op $mode"
        }.toMutableList()
        if (enable) {
            cmds += "am force-stop --user $userId $pkg"
        }
        return cmds
    }

    fun buildStandbyBucketCommands(
        packages: Iterable<String>,
        bucket: StandbyBucket,
        userId: Int = 0,
        forceIdleBeforeRestrict: Boolean = false,
    ): List<String> {
        val arg = bucket.shellArg ?: return emptyList()
        val shouldQuiesce = forceIdleBeforeRestrict &&
            (bucket == StandbyBucket.RESTRICTED || bucket == StandbyBucket.RARE)
        return sanitizePackages(packages).flatMap { pkg ->
            if (shouldQuiesce) {
                listOf(
                    "am force-stop --user $userId $pkg",
                    "cmd activity make-uid-idle --user $userId $pkg",
                    "am set-standby-bucket --user $userId $pkg $arg",
                )
            } else {
                listOf("am set-standby-bucket --user $userId $pkg $arg")
            }
        }
    }

    fun parseStandbyBucketOutput(output: String): StandbyBucket =
        when (output.trim().toIntOrNull()) {
            5 -> StandbyBucket.EXEMPTED
            10 -> StandbyBucket.ACTIVE
            20 -> StandbyBucket.WORKING_SET
            30 -> StandbyBucket.FREQUENT
            40 -> StandbyBucket.RARE
            45, 50 -> StandbyBucket.RESTRICTED
            else -> StandbyBucket.UNKNOWN
        }

    fun buildAppOpCommands(
        packages: Iterable<String>,
        restriction: AppOpRestriction,
        blocked: Boolean,
        userId: Int = 0,
    ): List<String> {
        val mode = if (blocked) "ignore" else "allow"
        return sanitizePackages(packages).map { pkg ->
            "cmd appops set --user $userId $pkg ${restriction.opName} $mode"
        }
    }

    fun buildComponentStateCommand(
        packageName: String,
        className: String,
        enable: Boolean,
        userId: Int = 0,
    ): String? {
        if (!isSafeComponent(packageName, className)) return null
        val pkg = packageName.trim()
        val cls = className.trim()
        return if (enable) {
            "pm enable --user $userId $pkg/$cls"
        } else {
            "pm disable-user --user $userId $pkg/$cls"
        }
    }

    fun parseRecentsPackages(dumpsysRecentsOutput: String): Set<String> {
        if (dumpsysRecentsOutput.isBlank()) return emptySet()

        // Prefer Android's authoritative "Visible recent tasks" section, which excludes
        // stale persisted tasks (Activities=[], mHasBeenVisible=false), mHiddenTasks,
        // and excluded system/trampoline tasks.
        val visibleHeaderIdx = dumpsysRecentsOutput.indexOf("Visible recent tasks")
        if (visibleHeaderIdx >= 0) {
            return parseVisibleRecentTasks(dumpsysRecentsOutput.substring(visibleHeaderIdx))
        }

        // Fallback for minimal dumps or older formats without "Visible recent tasks"
        val result = linkedSetOf<String>()
        var currentPkg: String? = null
        var insideStandardTask = false
        var hasEmptyActivities = false
        var hasBeenVisibleFalse = false
        var forceExcluded = false

        fun flushFallbackTask() {
            val pkg = currentPkg
            if (insideStandardTask &&
                pkg != null &&
                SAFE_PACKAGE_REGEX.matches(pkg) &&
                !hasEmptyActivities &&
                !hasBeenVisibleFalse &&
                !forceExcluded
            ) {
                result += pkg
            }
            currentPkg = null
            insideStandardTask = false
            hasEmptyActivities = false
            hasBeenVisibleFalse = false
            forceExcluded = false
        }

        for (line in dumpsysRecentsOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("* Recent #")) {
                flushFallbackTask()
                insideStandardTask = trimmed.contains("type=standard") && !trimmed.contains("type=home")
                currentPkg = RECENTS_TASK_AFFINITY_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                continue
            }
            if (!insideStandardTask) continue
            if (trimmed == "Activities=[]") hasEmptyActivities = true
            if (trimmed.contains("mHasBeenVisible=false")) hasBeenVisibleFalse = true
            if (trimmed.contains("isForceExcludedFromRecents=true") || trimmed.contains("isForceHidden=true")) {
                forceExcluded = true
            }
            RECENTS_REAL_ACTIVITY_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                if (SAFE_PACKAGE_REGEX.matches(pkg)) currentPkg = pkg
            }
            if (currentPkg == null) {
                RECENTS_BASE_CMP_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                    if (SAFE_PACKAGE_REGEX.matches(pkg)) currentPkg = pkg
                }
            }
        }
        flushFallbackTask()
        return result - PROTECTED_PACKAGES
    }

    private fun parseVisibleRecentTasks(section: String): Set<String> {
        val result = linkedSetOf<String>()
        var inEntry = false
        var hasTask = true
        var isExcluded = false
        var isStandard = true
        var entryPkg: String? = null

        fun flushEntry() {
            val pkg = entryPkg
            if (inEntry && hasTask && !isExcluded && isStandard && pkg != null && SAFE_PACKAGE_REGEX.matches(pkg)) {
                result += pkg
            }
            inEntry = false
            hasTask = true
            isExcluded = false
            isStandard = true
            entryPkg = null
        }

        for (line in section.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("* RecentTaskInfo #")) {
                flushEntry()
                inEntry = true
                continue
            }
            if (!inEntry) continue
            if (trimmed.contains("hasTask=false")) hasTask = false
            if (trimmed.contains("isExcluded=true")) isExcluded = true
            if (trimmed.contains("activityType=") && !trimmed.contains("activityType=standard")) {
                isStandard = false
            }
            RECENTS_REAL_ACTIVITY_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                if (SAFE_PACKAGE_REGEX.matches(pkg)) entryPkg = pkg
            }
            if (entryPkg == null) {
                RECENTS_BASE_ACTIVITY_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                    if (SAFE_PACKAGE_REGEX.matches(pkg)) entryPkg = pkg
                }
            }
            if (entryPkg == null) {
                RECENTS_BASE_CMP_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                    if (SAFE_PACKAGE_REGEX.matches(pkg)) entryPkg = pkg
                }
            }
        }
        flushEntry()
        return result - PROTECTED_PACKAGES
    }

    /**
     * Computes packages that were in [previousRecents] and have been removed from
     * [currentRecents] (e.g. swiped away on the Recents screen), excluding protected
     * packages, the active foreground app, and any launcher/IME packages in [excludedPackages].
     */
    fun findSwipedAwayPackages(
        previousRecents: Set<String>,
        currentRecents: Set<String>,
        foregroundPackage: String?,
        excludedPackages: Set<String> = emptySet(),
    ): List<String> {
        if (previousRecents.isEmpty()) return emptyList()
        return sanitizePackages(previousRecents - currentRecents)
            .filter { pkg ->
                pkg != foregroundPackage && pkg !in excludedPackages
            }
    }

    fun parseActiveMediaPackages(
        mediaSessionOutput: String,
        audioOutput: String,
        finerPlaybackDetection: Boolean = true,
    ): Set<String> {
        val active = linkedSetOf<String>()
        var currentMediaPkg: String? = null
        var inSessionsStack = false
        for (line in mediaSessionOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Sessions Stack")) {
                inSessionsStack = true
                currentMediaPkg = null
                continue
            }
            if (!inSessionsStack) continue
            MEDIA_PACKAGE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                if (SAFE_PACKAGE_REGEX.matches(pkg)) {
                    currentMediaPkg = pkg
                    if (!finerPlaybackDetection) {
                        active += pkg
                    }
                }
            }
            if (finerPlaybackDetection && currentMediaPkg != null) {
                val stateMatch = MEDIA_STATE_REGEX.find(trimmed)
                if (stateMatch != null) {
                    val stateCode = stateMatch.groupValues[1].toIntOrNull()
                    // PlaybackState.STATE_PLAYING = 3, STATE_BUFFERING = 6, STATE_FAST_FORWARDING = 4, STATE_REWINDING = 5
                    if (stateCode == 3 || stateCode == 4 || stateCode == 5 || stateCode == 6) {
                        active += currentMediaPkg
                    }
                }
            }
        }

        // Also parse active AudioPlaybackConfiguration lines from `dumpsys audio`
        var currentAudioStarted = false
        var currentAudioPkg: String? = null
        for (line in audioOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.contains("AudioPlaybackConfiguration")) {
                if (currentAudioStarted && currentAudioPkg != null) {
                    active += currentAudioPkg
                }
                currentAudioStarted = trimmed.contains("state:started", ignoreCase = true) ||
                    trimmed.contains("PLAYER_STATE_STARTED", ignoreCase = true)
                currentAudioPkg = AUDIO_PKG_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                    ?.takeIf { SAFE_PACKAGE_REGEX.matches(it) }
            } else {
                if (trimmed.contains("state:started", ignoreCase = true) ||
                    trimmed.contains("PLAYER_STATE_STARTED", ignoreCase = true)
                ) {
                    currentAudioStarted = true
                }
                if (currentAudioPkg == null) {
                    currentAudioPkg = AUDIO_PKG_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                        ?.takeIf { SAFE_PACKAGE_REGEX.matches(it) }
                }
            }
        }
        if (currentAudioStarted && currentAudioPkg != null) {
            active += currentAudioPkg
        }
        return active - PROTECTED_PACKAGES
    }

    fun parseAppOpsModes(appOpsOutput: String): Map<String, String> {
        if (appOpsOutput.isBlank()) return emptyMap()
        val modes = linkedMapOf<String, String>()
        for (line in appOpsOutput.lineSequence()) {
            val match = APPOP_LINE_REGEX.find(line) ?: continue
            val op = match.groupValues[1]
            val mode = match.groupValues[2]
            modes[op] = mode
        }
        return modes
    }

    fun parseUserDozeWhitelistedPackages(whitelistOutput: String): Set<String> =
        parseWhitelistLines(whitelistOutput, setOf("user", "user-excidle"))

    fun parseSystemDozeWhitelistedPackages(whitelistOutput: String): Set<String> =
        parseWhitelistLines(whitelistOutput, setOf("system", "system-excidle"))

    private fun parseWhitelistLines(output: String, prefixes: Set<String>): Set<String> {
        if (output.isBlank()) return emptySet()
        val pkgs = linkedSetOf<String>()
        for (line in output.lineSequence()) {
            val parts = line.trim().split(',')
            if (parts.size < 2) continue
            if (parts[0] !in prefixes) continue
            val pkg = parts[1].trim()
            if (SAFE_PACKAGE_REGEX.matches(pkg)) pkgs += pkg
        }
        return pkgs
    }

    /**
     * Parses actively bound widget provider packages from `dumpsys appwidget`'s `Widgets:` section
     * (ignoring declared-but-unbound entries in `Providers:`).
     */
    fun parseBoundWidgetPackages(dumpsysAppWidgetOutput: String): Set<String> {
        if (dumpsysAppWidgetOutput.isBlank()) return emptySet()
        val pkgs = linkedSetOf<String>()
        var inWidgetsSection = false
        for (line in dumpsysAppWidgetOutput.lineSequence()) {
            val trimmed = line.trim()
            when {
                trimmed == "Widgets:" -> inWidgetsSection = true
                inWidgetsSection && (trimmed == "Hosts:" || trimmed == "Grants:" || trimmed == "Providers:") -> break
                inWidgetsSection && trimmed.contains("provider=ProviderId{") -> {
                    WIDGET_PROVIDER_CMP_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                        if (SAFE_PACKAGE_REGEX.matches(pkg)) pkgs += pkg
                    }
                }
            }
        }
        return pkgs
    }

    fun parsePackageBucketInspection(dumpsysPackageOutput: String): PackageBucketInspection {
        if (dumpsysPackageOutput.isBlank()) return PackageBucketInspection()
        var bgLocationGranted = false
        var useExactAlarmGranted = false
        var isSystem = false
        var targetSdk = 34
        for (line in dumpsysPackageOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.contains("android.permission.ACCESS_BACKGROUND_LOCATION: granted=true")) {
                bgLocationGranted = true
            }
            if (trimmed.contains("android.permission.USE_EXACT_ALARM: granted=true")) {
                useExactAlarmGranted = true
            }
            if ((trimmed.startsWith("flags=[") || trimmed.startsWith("pkgFlags=[")) &&
                (trimmed.contains(" SYSTEM") || trimmed.contains(" UPDATED_SYSTEM_APP"))
            ) {
                isSystem = true
            }
            TARGET_SDK_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { parsed ->
                targetSdk = parsed
            }
        }
        return PackageBucketInspection(
            backgroundLocationGranted = bgLocationGranted,
            useExactAlarmGranted = useExactAlarmGranted,
            isSystemPackage = isSystem,
            targetSdk = targetSdk,
        )
    }

    fun detectStandbyBlockers(
        inspection: PackageBucketInspection,
        appOpsModes: Map<String, String>,
        inUserDozeWhitelist: Boolean,
        inSystemDozeWhitelist: Boolean,
        inBoundWidgets: Boolean,
        reportedBucket: StandbyBucket,
    ): List<StandbyBlocker> {
        val blockers = mutableListOf<StandbyBlocker>()
        if (inspection.backgroundLocationGranted) {
            blockers += StandbyBlocker.BACKGROUND_LOCATION
        }
        if (appOpsModes["SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS"] == "allow") {
            blockers += StandbyBlocker.SYSTEM_POWER_EXEMPTION
        }
        val exactAlarmMode = appOpsModes["SCHEDULE_EXACT_ALARM"]
        val legacyExactAlarmActive = (inspection.targetSdk < 34 || reportedBucket == StandbyBucket.WORKING_SET) &&
            (exactAlarmMode == "allow" || exactAlarmMode == "default")
        if (legacyExactAlarmActive && !inspection.useExactAlarmGranted) {
            blockers += StandbyBlocker.EXACT_ALARM_APPOP
        }
        if (inUserDozeWhitelist) {
            blockers += StandbyBlocker.USER_DOZE_WHITELIST
        }
        if (inspection.useExactAlarmGranted) {
            blockers += StandbyBlocker.USE_EXACT_ALARM_PERMISSION
        }
        if (inSystemDozeWhitelist) {
            blockers += StandbyBlocker.SYSTEM_DOZE_WHITELIST
        }
        if (inBoundWidgets) {
            blockers += StandbyBlocker.BOUND_WIDGET
        }
        if (inspection.isSystemPackage &&
            (reportedBucket == StandbyBucket.EXEMPTED || reportedBucket == StandbyBucket.ACTIVE)
        ) {
            blockers += StandbyBlocker.SYSTEM_APP_FLOOR
        }
        return blockers
    }

    fun buildStandbyBlockerClearCommands(
        packageName: String,
        blockers: Iterable<StandbyBlocker>,
        targetBucket: StandbyBucket,
        userId: Int = 0,
    ): List<String> {
        if (targetBucket != StandbyBucket.RESTRICTED && targetBucket != StandbyBucket.RARE) {
            return emptyList()
        }
        val pkg = sanitizePackages(listOf(packageName)).firstOrNull() ?: return emptyList()
        return blockers.mapNotNull { blocker ->
            when (blocker) {
                StandbyBlocker.BACKGROUND_LOCATION ->
                    "pm revoke --user $userId $pkg android.permission.ACCESS_BACKGROUND_LOCATION"
                StandbyBlocker.SYSTEM_POWER_EXEMPTION ->
                    "cmd appops set --user $userId $pkg SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS ignore"
                StandbyBlocker.EXACT_ALARM_APPOP ->
                    "cmd appops set --user $userId $pkg SCHEDULE_EXACT_ALARM ignore"
                StandbyBlocker.USER_DOZE_WHITELIST ->
                    "cmd deviceidle whitelist -$pkg"
                else -> null
            }
        }.distinct()
    }
}
