package com.greenify.reborn.engine

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import com.greenify.reborn.BuildConfig
import com.greenify.reborn.IShellService
import com.greenify.reborn.data.AppLogStore
import com.greenify.reborn.data.AppPreferences
import com.greenify.reborn.data.DeviceAppRepository
import com.greenify.reborn.model.AppOpRestriction
import com.greenify.reborn.model.HibernationBatchResult
import com.greenify.reborn.model.HibernationEvent
import com.greenify.reborn.model.LiveRuntimeSignals
import com.greenify.reborn.model.ResolvedBackend
import com.greenify.reborn.model.StandbyBlocker
import com.greenify.reborn.model.StandbyBucket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

data class ShellExecLine(
    val command: String,
    val exitCode: Int,
    val output: String,
)

class HibernationEngine(
    private val context: Context,
    private val preferences: AppPreferences,
    private val repository: DeviceAppRepository,
) {

    private val logStore = AppLogStore.getInstance(context)

    suspend fun queryLiveRuntimeSignals(backendOverride: ResolvedBackend? = null): LiveRuntimeSignals =
        withContext(Dispatchers.IO) {
            val settings = preferences.state.value
            val backend = backendOverride ?: repository.inspectEnvironment(
                preferredMode = settings.workingMode,
                previousRootVerified = settings.rootVerifiedPreviously,
            ).resolvedBackend

            if (backend == ResolvedBackend.NON_ROOT) {
                return@withContext LiveRuntimeSignals()
            }

            val results = executeRaw(
                backend = backend,
                commands = listOf(
                    "dumpsys activity recents",
                    "dumpsys media_session",
                    "dumpsys audio",
                ),
            )
            if (results.size < 3) return@withContext LiveRuntimeSignals()

            val recents = ShellCommandBuilder.parseRecentsPackages(results[0].output)
            val audio = ShellCommandBuilder.parseActiveMediaPackages(
                mediaSessionOutput = results[1].output,
                audioOutput = results[2].output,
                finerPlaybackDetection = settings.finerMediaPlaybackDetection,
            )
            LiveRuntimeSignals(
                recentsPackages = recents,
                activeAudioPackages = audio,
            )
        }

    suspend fun hibernate(
        packages: List<String>,
        ignoreRecentsAndAudioProtection: Boolean = false,
        preloadedSignals: LiveRuntimeSignals? = null,
    ): HibernationBatchResult = withContext(Dispatchers.IO) {
        val sanitized = ShellCommandBuilder.sanitizePackages(packages)
        if (sanitized.isEmpty()) {
            return@withContext HibernationBatchResult(
                requested = 0,
                succeeded = emptyList(),
                failed = emptyList(),
                backend = ResolvedBackend.NON_ROOT,
                message = "No eligible apps selected for hibernation.",
            )
        }

        val settings = preferences.state.value
        val env = repository.inspectEnvironment(
            preferredMode = settings.workingMode,
            previousRootVerified = settings.rootVerifiedPreviously,
        )

        val runtimeSignals = preloadedSignals ?: if (env.resolvedBackend != ResolvedBackend.NON_ROOT) {
            queryLiveRuntimeSignals(env.resolvedBackend)
        } else {
            LiveRuntimeSignals()
        }
        val audioCategorySet = resolveAudioCategoryPackages(sanitized)

        val filterResult = if (ignoreRecentsAndAudioProtection) {
            ProtectionFilterResult(sanitized, emptyMap())
        } else {
            ShellCommandBuilder.filterProtectedPackages(
                requestedPackages = sanitized,
                recentsPackages = runtimeSignals.recentsPackages,
                activeAudioPackages = runtimeSignals.activeAudioPackages,
                foregroundPackage = runtimeSignals.foregroundPackage,
                perAppPolicies = settings.perAppPolicies,
                excludeRecentsApps = settings.excludeRecentsApps,
                protectActiveAudioApps = settings.protectActiveAudioApps,
                excludeForegroundApp = settings.excludeForegroundApp,
                audioPackageHintSet = audioCategorySet,
            )
        }

        if (filterResult.skippedReasons.isNotEmpty()) {
            val detail = filterResult.skippedReasons.entries.joinToString("\n") { (pkg, reason) ->
                "$pkg -> $reason"
            }
            logStore.info(
                tag = "RECENTS",
                message = "Protected ${filterResult.skippedReasons.size} active/recent app(s) from hibernation.",
                detail = detail,
            )
        }

        val eligible = filterResult.eligiblePackages
        val skippedList = filterResult.skippedReasons.keys.toList()
        if (eligible.isEmpty()) {
            val msg = if (skippedList.isNotEmpty()) {
                "Skipped ${skippedList.size} protected app(s) open in Recents or playing audio."
            } else {
                "No eligible apps to hibernate."
            }
            return@withContext HibernationBatchResult(
                requested = sanitized.size,
                succeeded = emptyList(),
                skippedProtected = skippedList,
                failed = emptyList(),
                backend = env.resolvedBackend,
                message = msg,
            )
        }

        if (env.resolvedBackend == ResolvedBackend.NON_ROOT) {
            logStore.warn(
                tag = "ENGINE",
                message = "Hibernation aborted: backend resolved to Non-Root.",
                detail = "WorkingMode=${settings.workingMode.name}, ShizukuGranted=${env.shizukuPermissionGranted}, RootAvailable=${env.rootAvailable}",
            )
            return@withContext HibernationBatchResult(
                requested = sanitized.size,
                succeeded = emptyList(),
                skippedProtected = skippedList,
                failed = eligible,
                backend = ResolvedBackend.NON_ROOT,
                message = "Shizuku or Root is needed to hibernate apps automatically.",
            )
        }

        val userId = Process.myUserHandle().hashCode()
        val commands = ShellCommandBuilder.buildHibernationCommands(
            packages = eligible,
            globalShallowMode = settings.shallowHibernation,
            targetBucket = settings.defaultTargetBucket,
            perAppPolicies = settings.perAppPolicies,
            userId = userId,
            globalHardenedNap = settings.hardenedNapEnabled,
            playStoreFreezePreset = settings.playStoreFreezePreset,
        )

        val execLines = executeRaw(env.resolvedBackend, commands)
        val failures = execLines.count { it.exitCode != 0 }
        val commandTrace = execLines.joinToString("\n") { line ->
            "[exit=${line.exitCode}] ${line.command}" +
                if (line.output.isNotBlank()) " => ${line.output.replace('\n', ' ')}" else ""
        }

        if (failures == 0 && execLines.isNotEmpty()) {
            logStore.exec(
                tag = env.resolvedBackend.displayName,
                message = "Hibernated ${eligible.size} app(s) (skipped ${skippedList.size} protected).",
                detail = commandTrace,
            )
            preferences.recordHibernation(
                packages = eligible,
                event = HibernationEvent(
                    timestampMillis = System.currentTimeMillis(),
                    packageCount = sanitized.size,
                    succeededCount = eligible.size,
                    backendUsed = env.resolvedBackend.displayName,
                    shallowMode = settings.shallowHibernation,
                ),
            )
            val skippedSuffix = if (skippedList.isNotEmpty()) {
                " (${skippedList.size} skipped: in Recents / playing audio)"
            } else {
                ""
            }
            HibernationBatchResult(
                requested = sanitized.size,
                succeeded = eligible,
                skippedProtected = skippedList,
                failed = emptyList(),
                backend = env.resolvedBackend,
                message = "Napped ${eligible.size} app(s) via ${env.resolvedBackend.displayName}$skippedSuffix.",
            )
        } else {
            logStore.error(
                tag = env.resolvedBackend.displayName,
                message = "Hibernation finished with $failures error(s).",
                detail = commandTrace,
            )
            HibernationBatchResult(
                requested = sanitized.size,
                succeeded = emptyList(),
                skippedProtected = skippedList,
                failed = eligible,
                backend = env.resolvedBackend,
                message = "${env.resolvedBackend.displayName} finished with $failures command error(s).",
            )
        }
    }

    data class StandbyBucketApplyResult(
        val requested: StandbyBucket,
        val verifiedBuckets: Map<String, StandbyBucket>,
        val clearedBlockers: Map<String, List<StandbyBlocker>> = emptyMap(),
        val remainingBlockers: Map<String, List<StandbyBlocker>> = emptyMap(),
    )

    suspend fun setStandbyBucket(
        packages: List<String>,
        bucket: StandbyBucket,
    ): Result<StandbyBucketApplyResult> = withContext(Dispatchers.IO) {
        val sanitized = ShellCommandBuilder.sanitizePackages(packages)
        if (sanitized.isEmpty() || bucket.shellArg == null) {
            return@withContext Result.success(StandbyBucketApplyResult(bucket, emptyMap()))
        }
        val settings = preferences.state.value
        val env = repository.inspectEnvironment(
            preferredMode = settings.workingMode,
            previousRootVerified = settings.rootVerifiedPreviously,
        )
        if (env.resolvedBackend == ResolvedBackend.NON_ROOT) {
            logStore.warn("CUTOFF", "Cannot set standby bucket '${bucket.label}': Shizuku or Root required.")
            return@withContext Result.failure(IllegalStateException("Shizuku or Root access is required."))
        }

        val userId = Process.myUserHandle().hashCode()
        val commands = ShellCommandBuilder.buildStandbyBucketCommands(
            packages = sanitized,
            bucket = bucket,
            userId = userId,
            forceIdleBeforeRestrict = true,
        )
        val execLines = executeRaw(env.resolvedBackend, commands)
        val failures = execLines.count { it.exitCode != 0 }
        if (failures > 0 || execLines.isEmpty()) {
            val trace = execLines.joinToString("\n") { "[exit=${it.exitCode}] ${it.command} ${it.output}".trim() }
            logStore.error(env.resolvedBackend.displayName, "Set standby bucket '${bucket.label}' failed", trace)
            return@withContext Result.failure(IllegalStateException("$failures command(s) failed"))
        }

        // Verify actual bucket committed by AppStandbyController.
        var verified = readStandbyBuckets(env.resolvedBackend, sanitized, userId)
        val initialMismatched = sanitized.filter { pkg -> verified[pkg] != bucket }
        val clearedByPkg = linkedMapOf<String, List<StandbyBlocker>>()
        val remainingByPkg = linkedMapOf<String, List<StandbyBlocker>>()

        if (initialMismatched.isNotEmpty() && (bucket == StandbyBucket.RESTRICTED || bucket == StandbyBucket.RARE)) {
            val diagnosed = inspectStandbyBlockersBatch(env.resolvedBackend, initialMismatched, verified, userId)
            val unblockCmds = mutableListOf<String>()
            val attemptedRemediation = linkedMapOf<String, List<StandbyBlocker>>()
            for (pkg in initialMismatched) {
                val pkgBlockers = diagnosed[pkg].orEmpty()
                val remediable = pkgBlockers.filter { it.isRemediable }
                if (remediable.isNotEmpty()) {
                    val clearCmds = ShellCommandBuilder.buildStandbyBlockerClearCommands(
                        packageName = pkg,
                        blockers = remediable,
                        targetBucket = bucket,
                        userId = userId,
                    )
                    if (clearCmds.isNotEmpty()) {
                        attemptedRemediation[pkg] = remediable
                        unblockCmds += clearCmds
                        unblockCmds += "cmd activity make-uid-idle --user $userId $pkg"
                        unblockCmds += "am set-standby-bucket --user $userId $pkg ${bucket.shellArg}"
                    }
                }
            }
            if (unblockCmds.isNotEmpty()) {
                executeRaw(env.resolvedBackend, unblockCmds)
                verified = verified + readStandbyBuckets(env.resolvedBackend, attemptedRemediation.keys.toList(), userId)
            }

            // Retry once after settle for packages that may only have needed idle timing.
            val retryCandidates = sanitized.filter { pkg ->
                verified[pkg] != bucket && diagnosed[pkg].orEmpty().none { !it.isRemediable }
            }
            if (retryCandidates.isNotEmpty()) {
                delay(140L)
                val retryCmds = retryCandidates.flatMap { pkg ->
                    listOf(
                        "cmd activity make-uid-idle --user $userId $pkg",
                        "am set-standby-bucket --user $userId $pkg ${bucket.shellArg}",
                    )
                }
                executeRaw(env.resolvedBackend, retryCmds)
                verified = verified + readStandbyBuckets(env.resolvedBackend, retryCandidates, userId)
            }

            val finalMismatched = sanitized.filter { pkg -> verified[pkg] != bucket }
            val rechecked = if (finalMismatched.isNotEmpty()) {
                inspectStandbyBlockersBatch(env.resolvedBackend, finalMismatched, verified, userId)
            } else {
                emptyMap()
            }
            for ((pkg, attempted) in attemptedRemediation) {
                val stillPresent = rechecked[pkg].orEmpty().toSet()
                val cleared = attempted.filterNot { it in stillPresent }
                if (cleared.isNotEmpty()) {
                    clearedByPkg[pkg] = cleared
                }
            }
            for (pkg in finalMismatched) {
                val remaining = rechecked[pkg].orEmpty()
                if (remaining.isNotEmpty()) {
                    remainingByPkg[pkg] = remaining
                }
            }
        }

        val detail = sanitized.joinToString("\n") { pkg ->
            val actualLabel = verified[pkg]?.label ?: "Unknown"
            val clearedSuffix = clearedByPkg[pkg]?.joinToString { it.shortLabel }?.let { " | cleared: $it" }.orEmpty()
            val blockedSuffix = remainingByPkg[pkg]?.joinToString { it.shortLabel }?.let { " | OS lock: $it" }.orEmpty()
            "$pkg -> $actualLabel (requested: ${bucket.label}$clearedSuffix$blockedSuffix)"
        }
        logStore.exec(
            env.resolvedBackend.displayName,
            "Standby bucket '${bucket.label}' on ${sanitized.size} app(s)",
            detail,
        )
        Result.success(
            StandbyBucketApplyResult(
                requested = bucket,
                verifiedBuckets = verified,
                clearedBlockers = clearedByPkg,
                remainingBlockers = remainingByPkg,
            ),
        )
    }

    suspend fun inspectStandbyBlockers(
        packageName: String,
        reportedBucket: StandbyBucket,
    ): List<StandbyBlocker> = withContext(Dispatchers.IO) {
        val safe = ShellCommandBuilder.sanitizePackages(listOf(packageName)).firstOrNull()
            ?: return@withContext emptyList()
        val settings = preferences.state.value
        val env = repository.inspectEnvironment(
            preferredMode = settings.workingMode,
            previousRootVerified = settings.rootVerifiedPreviously,
        )
        if (env.resolvedBackend == ResolvedBackend.NON_ROOT) return@withContext emptyList()
        val userId = Process.myUserHandle().hashCode()
        inspectStandbyBlockersBatch(
            backend = env.resolvedBackend,
            packages = listOf(safe),
            reportedBuckets = mapOf(safe to reportedBucket),
            userId = userId,
        )[safe].orEmpty()
    }

    private suspend fun inspectStandbyBlockersBatch(
        backend: ResolvedBackend,
        packages: List<String>,
        reportedBuckets: Map<String, StandbyBucket>,
        userId: Int,
    ): Map<String, List<StandbyBlocker>> {
        if (packages.isEmpty()) return emptyMap()
        val includeWidgets = packages.any { reportedBuckets[it] == StandbyBucket.ACTIVE }
        val cmds = mutableListOf<String>()
        cmds += "cmd deviceidle whitelist"
        if (includeWidgets) {
            cmds += "dumpsys appwidget | sed -n '/^Widgets:/,/^Hosts:/p'"
        }
        for (pkg in packages) {
            cmds += "cmd appops get --user $userId $pkg"
        }
        val lines = executeRaw(backend, cmds)
        var cursor = 0
        val whitelistOutput = lines.getOrNull(cursor++)?.output.orEmpty()
        val userWhitelisted = ShellCommandBuilder.parseUserDozeWhitelistedPackages(whitelistOutput)
        val systemWhitelisted = ShellCommandBuilder.parseSystemDozeWhitelistedPackages(whitelistOutput)
        val boundWidgetPkgs = if (includeWidgets) {
            val widgetOutput = lines.getOrNull(cursor++)?.output.orEmpty()
            ShellCommandBuilder.parseBoundWidgetPackages(widgetOutput)
        } else {
            emptySet()
        }

        val result = linkedMapOf<String, List<StandbyBlocker>>()
        for (pkg in packages) {
            val opsDump = lines.getOrNull(cursor++)?.output.orEmpty()
            val inspection = resolvePackageBucketInspection(pkg)
            val appOpsModes = ShellCommandBuilder.parseAppOpsModes(opsDump)
            val reported = reportedBuckets[pkg] ?: StandbyBucket.UNKNOWN
            val blockers = ShellCommandBuilder.detectStandbyBlockers(
                inspection = inspection,
                appOpsModes = appOpsModes,
                inUserDozeWhitelist = pkg in userWhitelisted,
                inSystemDozeWhitelist = pkg in systemWhitelisted,
                inBoundWidgets = pkg in boundWidgetPkgs,
                reportedBucket = reported,
            )
            if (blockers.isNotEmpty()) {
                result[pkg] = blockers
            }
        }
        return result
    }

    private fun resolvePackageBucketInspection(packageName: String): PackageBucketInspection {
        val pm = context.packageManager
        val bgGranted = pm.checkPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION, packageName) ==
            PackageManager.PERMISSION_GRANTED
        val exactAlarmGranted = pm.checkPermission("android.permission.USE_EXACT_ALARM", packageName) ==
            PackageManager.PERMISSION_GRANTED
        var isSystem = false
        var targetSdk = 34
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            isSystem = (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            targetSdk = info.targetSdkVersion
        }
        return PackageBucketInspection(
            backgroundLocationGranted = bgGranted,
            useExactAlarmGranted = exactAlarmGranted,
            isSystemPackage = isSystem,
            targetSdk = targetSdk,
        )
    }

    private suspend fun readStandbyBuckets(
        backend: ResolvedBackend,
        packages: List<String>,
        userId: Int,
    ): Map<String, StandbyBucket> {
        if (packages.isEmpty()) return emptyMap()
        val queries = packages.map { pkg -> "am get-standby-bucket --user $userId $pkg" }
        val lines = executeRaw(backend, queries)
        val map = LinkedHashMap<String, StandbyBucket>(packages.size)
        for (i in packages.indices) {
            val raw = lines.getOrNull(i)?.output.orEmpty()
            val parsed = ShellCommandBuilder.parseStandbyBucketOutput(raw)
            if (parsed != StandbyBucket.UNKNOWN) {
                map[packages[i]] = parsed
            }
        }
        return map
    }

    suspend fun applyPlayStorePreset(freeze: Boolean): Result<Int> = withContext(Dispatchers.IO) {
        val userId = Process.myUserHandle().hashCode()
        val commands = ShellCommandBuilder.buildPlayStorePresetCommands(freeze = freeze, userId = userId)
        val desc = if (freeze) "Froze Google Play Store (disable-user)" else "Unfroze Google Play Store"
        runPrivilegedBatch(commands, desc)
    }

    suspend fun applyOnePlusCameraPreset(enable: Boolean): Result<Int> = withContext(Dispatchers.IO) {
        val userId = Process.myUserHandle().hashCode()
        val commands = ShellCommandBuilder.buildOnePlusCameraPresetCommands(enable = enable, userId = userId)
        val desc = if (enable) {
            "Applied OnePlus Camera nap preset (background appops + ApsService stop)"
        } else {
            "Restored OnePlus Camera default appops"
        }
        runPrivilegedBatch(commands, desc)
    }

    suspend fun readAppOps(packageName: String): Map<AppOpRestriction, Boolean> =
        withContext(Dispatchers.IO) {
            val settings = preferences.state.value
            val env = repository.inspectEnvironment(
                preferredMode = settings.workingMode,
                previousRootVerified = settings.rootVerifiedPreviously,
            )
            if (env.resolvedBackend == ResolvedBackend.NON_ROOT) return@withContext emptyMap()
            val safe = ShellCommandBuilder.sanitizePackages(listOf(packageName)).firstOrNull()
                ?: return@withContext emptyMap()
            val userId = Process.myUserHandle().hashCode()
            val result = executeRaw(
                env.resolvedBackend,
                listOf("cmd appops get --user $userId $safe"),
            ).firstOrNull() ?: return@withContext emptyMap()
            val modes = ShellCommandBuilder.parseAppOpsModes(result.output)
            AppOpRestriction.entries.associateWith { op ->
                val m = modes[op.opName]
                m == "ignore" || m == "deny"
            }
        }

    suspend fun setAppOp(
        packages: List<String>,
        restriction: AppOpRestriction,
        blocked: Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        val userId = Process.myUserHandle().hashCode()
        val commands = ShellCommandBuilder.buildAppOpCommands(packages, restriction, blocked, userId)
        val verb = if (blocked) "Blocked" else "Restored"
        runPrivilegedBatch(commands, "$verb ${restriction.opName} on ${packages.size} app(s)")
    }

    suspend fun setComponentEnabled(
        packageName: String,
        className: String,
        enable: Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        val userId = Process.myUserHandle().hashCode()
        val cmd = ShellCommandBuilder.buildComponentStateCommand(packageName, className, enable, userId)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid or protected component"))
        val verb = if (enable) "Restored" else "Cut off"
        runPrivilegedBatch(listOf(cmd), "$verb component $packageName/$className")
    }

    suspend fun setComponentsBatchEnabled(
        components: List<Pair<String, String>>,
        enable: Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        val userId = Process.myUserHandle().hashCode()
        val commands = components.mapNotNull { (pkg, cls) ->
            ShellCommandBuilder.buildComponentStateCommand(pkg, cls, enable, userId)
        }
        val verb = if (enable) "Restored" else "Cut off"
        runPrivilegedBatch(commands, "$verb ${commands.size} wake-up component(s)")
    }

    private suspend fun runPrivilegedBatch(commands: List<String>, summary: String): Result<Int> {
        if (commands.isEmpty()) return Result.success(0)
        val settings = preferences.state.value
        val env = repository.inspectEnvironment(
            preferredMode = settings.workingMode,
            previousRootVerified = settings.rootVerifiedPreviously,
        )
        if (env.resolvedBackend == ResolvedBackend.NON_ROOT) {
            logStore.warn("CUTOFF", "Cannot run '$summary': Shizuku or Root required.")
            return Result.failure(IllegalStateException("Shizuku or Root access is required."))
        }
        val lines = executeRaw(env.resolvedBackend, commands)
        val failures = lines.count { it.exitCode != 0 }
        val trace = lines.joinToString("\n") { "[exit=${it.exitCode}] ${it.command} ${it.output}".trim() }
        return if (failures == 0 && lines.isNotEmpty()) {
            logStore.exec(env.resolvedBackend.displayName, summary, trace)
            Result.success(lines.size)
        } else {
            logStore.error(env.resolvedBackend.displayName, "$summary failed ($failures error(s))", trace)
            Result.failure(IllegalStateException("$failures command(s) failed"))
        }
    }

    private fun resolveAudioCategoryPackages(packages: List<String>): Set<String> {
        val pm = context.packageManager
        return packages.filterTo(mutableSetOf()) { pkg ->
            runCatching {
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
                info.category == ApplicationInfo.CATEGORY_AUDIO
            }.getOrDefault(false)
        }
    }

    private suspend fun executeRaw(
        backend: ResolvedBackend,
        commands: List<String>,
    ): List<ShellExecLine> = when (backend) {
        ResolvedBackend.SHIZUKU -> executeViaShizuku(commands)
        ResolvedBackend.ROOT -> executeViaRoot(commands)
        ResolvedBackend.NON_ROOT -> emptyList()
    }

    private suspend fun executeViaShizuku(commands: List<String>): List<ShellExecLine> =
        shizukuMutex.withLock {
            if (commands.isEmpty()) return@withLock emptyList()
            shizukuIdleCloseJob?.cancel()
            val service = obtainWarmShizukuService()
            if (service == null) {
                logStore.error("SHIZUKU", "Timed out binding ShizukuUserService.")
                return@withLock commands.map { ShellExecLine(it, -1, "Timed out connecting to Shizuku service") }
            }
            try {
                val rawOutputs = service.runCommandsWithOutput(commands.toTypedArray())
                scheduleShizukuIdleClose()
                commands.mapIndexed { index, cmd ->
                    val packed = rawOutputs.getOrNull(index) ?: "-1|No output"
                    val sep = packed.indexOf('|')
                    if (sep > 0) {
                        val code = packed.substring(0, sep).toIntOrNull() ?: -1
                        val text = packed.substring(sep + 1)
                        ShellExecLine(cmd, code, text)
                    } else {
                        ShellExecLine(cmd, -1, packed)
                    }
                }
            } catch (t: Throwable) {
                unbindShizukuLocked()
                val msg = t.message ?: t::class.simpleName ?: "Unknown Shizuku error"
                logStore.error("SHIZUKU", "Shizuku execution exception: $msg")
                commands.map { ShellExecLine(it, -1, msg) }
            }
        }

    private suspend fun obtainWarmShizukuService(): IShellService? {
        val existing = cachedShizukuService
        if (existing != null && runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)) {
            return existing
        }
        unbindShizukuLocked()
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.applicationContext, ShizukuUserService::class.java),
        )
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val binderDeferred = CompletableDeferred<IShellService?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val iface = service?.let { IShellService.Stub.asInterface(it) }
                cachedShizukuService = iface
                if (!binderDeferred.isCompleted) binderDeferred.complete(iface)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                cachedShizukuService = null
                if (!binderDeferred.isCompleted) binderDeferred.complete(null)
            }
        }

        return try {
            withContext(Dispatchers.Main) {
                Shizuku.bindUserService(args, connection)
            }
            val service = withTimeoutOrNull(4_500L) { binderDeferred.await() }
            if (service != null) {
                cachedShizukuArgs = args
                cachedShizukuConnection = connection
                cachedShizukuService = service
            } else {
                runCatching {
                    withContext(Dispatchers.Main) {
                        Shizuku.unbindUserService(args, connection, true)
                    }
                }
            }
            service
        } catch (_: Throwable) {
            null
        }
    }

    private fun scheduleShizukuIdleClose() {
        shizukuIdleCloseJob?.cancel()
        shizukuIdleCloseJob = sessionIdleScope.launch {
            delay(SHELL_IDLE_TIMEOUT_MS)
            shizukuMutex.withLock {
                unbindShizukuLocked()
            }
        }
    }

    private suspend fun unbindShizukuLocked() {
        val args = cachedShizukuArgs
        val conn = cachedShizukuConnection
        cachedShizukuService = null
        cachedShizukuArgs = null
        cachedShizukuConnection = null
        if (args != null && conn != null) {
            runCatching {
                withContext(Dispatchers.Main) {
                    Shizuku.unbindUserService(args, conn, true)
                }
            }
        }
    }

    private suspend fun executeViaRoot(commands: List<String>): List<ShellExecLine> =
        rootMutex.withLock {
            if (commands.isEmpty()) return@withLock emptyList()
            rootIdleCloseJob?.cancel()
            val firstAttempt = runCatching { runInWarmRootSessionLocked(commands) }
            val result = if (firstAttempt.isSuccess) {
                firstAttempt.getOrThrow()
            } else {
                closeRootSessionLocked()
                runCatching { runInWarmRootSessionLocked(commands) }.getOrElse { err ->
                    closeRootSessionLocked()
                    val msg = err.message ?: err::class.simpleName.orEmpty()
                    commands.map { ShellExecLine(it, -1, msg) }
                }
            }
            scheduleRootIdleClose()
            result
        }

    private fun runInWarmRootSessionLocked(commands: List<String>): List<ShellExecLine> {
        var proc = cachedRootProcess
        var writer = cachedRootWriter
        var reader = cachedRootReader
        if (proc == null || !proc.isAlive || writer == null || reader == null) {
            closeRootSessionLocked()
            proc = ProcessBuilder("su")
                .redirectErrorStream(true)
                .start()
            writer = BufferedWriter(OutputStreamWriter(proc.outputStream))
            reader = BufferedReader(InputStreamReader(proc.inputStream))
            cachedRootProcess = proc
            cachedRootWriter = writer
            cachedRootReader = reader
        }

        val token = rootBatchCounter++
        val endMarker = "__GR_BATCH_DONE_${token}__"
        commands.forEachIndexed { idx, cmd ->
            writer.write(cmd)
            writer.newLine()
            writer.write("echo \"__GR_END_${token}_${idx}:$?\"")
            writer.newLine()
        }
        writer.write("echo \"$endMarker\"")
        writer.newLine()
        writer.flush()

        val buckets = Array(commands.size) { StringBuilder() }
        val exitCodes = IntArray(commands.size) { -1 }
        var currentIdx = 0
        val prefix = "__GR_END_${token}_"
        while (true) {
            val line = reader.readLine() ?: throw IllegalStateException("Root shell closed unexpectedly")
            if (line == endMarker) break
            if (line.startsWith(prefix)) {
                val suffix = line.removePrefix(prefix)
                val colon = suffix.indexOf(':')
                val idx = suffix.substring(0, colon.coerceAtLeast(0)).toIntOrNull()
                val code = if (colon >= 0) suffix.substring(colon + 1).toIntOrNull() ?: -1 else -1
                if (idx != null && idx in exitCodes.indices) {
                    exitCodes[idx] = code
                    currentIdx = (idx + 1).coerceAtMost(commands.lastIndex)
                }
            } else if (currentIdx in buckets.indices && buckets[currentIdx].length < 64_000) {
                if (buckets[currentIdx].isNotEmpty()) buckets[currentIdx].append('\n')
                buckets[currentIdx].append(line)
            }
        }
        return commands.mapIndexed { idx, cmd ->
            ShellExecLine(cmd, exitCodes[idx], buckets[idx].toString().trim())
        }
    }

    private fun scheduleRootIdleClose() {
        rootIdleCloseJob?.cancel()
        rootIdleCloseJob = sessionIdleScope.launch {
            delay(SHELL_IDLE_TIMEOUT_MS)
            rootMutex.withLock {
                closeRootSessionLocked()
            }
        }
    }

    private fun closeRootSessionLocked() {
        runCatching {
            cachedRootWriter?.write("exit\n")
            cachedRootWriter?.flush()
            cachedRootWriter?.close()
        }
        runCatching { cachedRootReader?.close() }
        runCatching {
            val p = cachedRootProcess
            if (p != null && !p.waitFor(500L, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
            }
        }
        cachedRootWriter = null
        cachedRootReader = null
        cachedRootProcess = null
    }

    companion object {
        private const val SHELL_IDLE_TIMEOUT_MS = 15_000L
        private val sessionIdleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val shizukuMutex = Mutex()
        private var cachedShizukuService: IShellService? = null
        private var cachedShizukuArgs: Shizuku.UserServiceArgs? = null
        private var cachedShizukuConnection: ServiceConnection? = null
        private var shizukuIdleCloseJob: Job? = null

        private val rootMutex = Mutex()
        private var cachedRootProcess: java.lang.Process? = null
        private var cachedRootWriter: BufferedWriter? = null
        private var cachedRootReader: BufferedReader? = null
        private var rootIdleCloseJob: Job? = null
        private var rootBatchCounter: Long = 0L
    }
}
