package io.selfupdate.android.internal

import io.selfupdate.android.DownloadCallback
import io.selfupdate.android.InstallCallback
import io.selfupdate.core.CleanupPolicy
import io.selfupdate.core.SelfUpdateConfig
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import io.selfupdate.core.UpdateInfo
import io.selfupdate.core.UpdatePolicy
import io.selfupdate.core.UpdateResult
import io.selfupdate.core.UpdateState
import io.selfupdate.core.internal.UpdateClient
import io.selfupdate.core.internal.UpdateStateMachine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the engine needs from Android, replaceable in tests. */
internal class EngineDependencies(
    val packageName: String,
    val inspector: PackageInspector,
    val downloader: ApkDownloader,
    val installer: ApkInstaller,
    val stage: ApkStage,
    val store: UpdateStore,
    val canInstall: () -> Boolean,
    /** Runs host callbacks, in order, on the main thread. */
    val deliver: (() -> Unit) -> Unit,
    val now: () -> Long = System::currentTimeMillis,
    val pollIntervalMillis: Long = 500,
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
)

/**
 * Coordinates checking, downloading and installing.
 *
 * All mutable fields are confined to a dispatcher that runs one task at a time, and the state
 * machine rejects conflicting operations, so no further locking is needed.
 */
internal class UpdateEngine(
    private val config: SelfUpdateConfig,
    private val states: UpdateStateMachine,
    private val deps: EngineDependencies,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + deps.ioDispatcher.limitedParallelism(1))
    private val client by lazy { UpdateClient(config) }
    private val store get() = deps.store
    private val stage get() = deps.stage

    private var checkJob: Deferred<UpdateResult>? = null
    private var downloadJob: Job? = null
    private var installJob: Job? = null
    private var cancelRequested = false
    private val downloadCallbacks = mutableListOf<DownloadCallback>()

    /** Latest release newer than the installed version, if known. */
    @Volatile
    var latest: UpdateInfo? = null
        private set

    private val restoreJob = scope.launch {
        guarded("restore the previous session") { restore() }
        if (config.isCheckOnInitialize) checkAutomatically()
    }

    fun close() = scope.cancel()

    // region Checking

    /** Checks for updates. Concurrent calls share one request. */
    suspend fun check(): UpdateResult = try {
        scope.async { startCheck(automatic = false).await() }.await()
    } catch (e: CancellationException) {
        // Distinguishes a cancelled caller from an SDK that was re-initialized in the meantime.
        currentCoroutineContext().ensureActive()
        UpdateResult.Error(UpdateError(UpdateErrorCode.OPERATION_CANCELLED, "The SDK was re-initialized", e))
    }

    fun onAppForegrounded() {
        if (config.isCheckOnAppStart) command { checkAutomatically() }
    }

    fun setAutomaticChecksEnabled(enabled: Boolean) {
        command { store.automaticChecksEnabled = enabled }
    }

    private fun checkAutomatically() {
        if (!store.automaticChecksEnabled) return
        val elapsed = deps.now() - store.lastCheckMillis
        // A negative value means the clock was set back.
        if (elapsed in 0 until config.automaticCheckIntervalMillis) return
        startCheck(automatic = true)
    }

    private fun startCheck(automatic: Boolean): Deferred<UpdateResult> {
        checkJob?.takeIf { it.isActive }?.let { return it }
        return scope.async {
            restoreJob.takeIf { !automatic }?.join()
            runCheck(automatic)
        }.also { checkJob = it }
    }

    private suspend fun runCheck(automatic: Boolean): UpdateResult {
        if (!moveTo(UpdateState.Checking)) return UpdateResult.Error(inProgress())
        return try {
            val expected = config.appId ?: deps.packageName
            if (expected != deps.packageName) {
                throw UpdateException(
                    UpdateError(
                        UpdateErrorCode.APP_ID_MISMATCH,
                        "The configured appId '$expected' is not this application ('${deps.packageName}')",
                    ),
                )
            }
            val info = client.fetchLatest(expected)
            store.lastCheckMillis = deps.now()
            val result = UpdatePolicy.evaluate(deps.inspector.installed().versionCode, info)
            if (result is UpdateResult.Available) {
                remember(result.updateInfo)
                moveTo(restingState(hideIgnored = automatic))
            } else {
                forgetEverything()
                moveTo(UpdateState.UpToDate)
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e.toUpdateError()
            // Nobody asked for an automatic check, so its failure must not surface as an error state.
            moveTo(if (automatic) restingState(hideIgnored = true) else UpdateState.Failed(error, latest))
            UpdateResult.Error(error)
        }
    }

    /** Hides an optional update from automatic checks. */
    fun ignore(info: UpdateInfo) = command {
        store.ignoredVersion = info.versionCode
        val current = states.state.value
        if (current is UpdateState.UpdateAvailable && current.updateInfo.versionCode == info.versionCode) {
            moveTo(UpdateState.Idle)
        }
    }

    private fun isIgnored(info: UpdateInfo) = !info.isMandatory && store.ignoredVersion == info.versionCode

    // endregion
    // region Downloading

    fun download(callback: DownloadCallback?) = command {
        val info = latest
        when {
            downloadJob?.isActive == true -> callback?.let(downloadCallbacks::add)
            info == null -> callback.fail(UpdateError(UpdateErrorCode.NO_UPDATE_AVAILABLE, "There is no update to download"))
            states.state.value.type in BUSY -> callback.fail(inProgress())
            hasVerifiedApk(info) -> {
                if (states.state.value !is UpdateState.ReadyToInstall) moveTo(UpdateState.ReadyToInstall(info))
                deps.deliver { callback?.onCompleted() }
            }
            moveTo(UpdateState.DownloadQueued(info)) -> {
                callback?.let(downloadCallbacks::add)
                launchDownload(info, existingId = null)
            }
            else -> callback.fail(inProgress())
        }
    }

    fun cancelDownload() = command {
        downloadJob?.let {
            cancelRequested = true
            it.cancel()
        }
    }

    private fun launchDownload(info: UpdateInfo, existingId: Long?) {
        cancelRequested = false
        // Undispatched, because a job cancelled before it starts would never report its outcome.
        downloadJob = scope.launch(start = CoroutineStart.UNDISPATCHED) { runDownload(info, existingId) }
    }

    private suspend fun runDownload(info: UpdateInfo, existingId: Long?) {
        try {
            val id = downloadWithRetries(info, existingId)
            moveTo(UpdateState.Verifying(info))
            withContext(deps.ioDispatcher) {
                deps.downloader.open(id).use { stage.write(it, info) }
                ApkVerifier(deps.inspector, config.isVerifyChecksum).verify(stage.file(info), info)
            }
            store.verified = info
            removeDownload()
            finishDownload(UpdateState.ReadyToInstall(info), null)
        } catch (e: CancellationException) {
            // Without a request, the SDK is being re-initialized and the download continues.
            if (cancelRequested) {
                discardDownload()
                finishDownload(
                    UpdateState.Cancelled(info),
                    UpdateError(UpdateErrorCode.OPERATION_CANCELLED, "The download was cancelled"),
                )
            }
            throw e
        } catch (e: Exception) {
            val error = e.toUpdateError()
            discardDownload()
            val cancelled = error.code == UpdateErrorCode.OPERATION_CANCELLED
            finishDownload(if (cancelled) UpdateState.Cancelled(info) else UpdateState.Failed(error, info), error)
        }
    }

    private suspend fun downloadWithRetries(info: UpdateInfo, existingId: Long?): Long {
        var id = existingId
        var attempt = 1
        while (true) {
            try {
                // Resolved for every attempt because redirect targets are often short-lived.
                val current = id ?: deps.downloader.enqueue(client.resolveDownload(info.downloadUrl))
                    .also { store.download = it to info }
                awaitDownload(current, info)
                return current
            } catch (e: UpdateException) {
                // Metadata-style errors were already retried by the client.
                val canRetry = e.error.code == UpdateErrorCode.DOWNLOAD_FAILED && e.error.isRecoverable
                if (!canRetry || attempt >= config.retryPolicy.maxAttempts) throw e
                removeDownload()
                id = null
                moveTo(UpdateState.DownloadQueued(info))
                delay(config.retryPolicy.delayAfterAttempt(attempt++))
            }
        }
    }

    private suspend fun awaitDownload(id: Long, info: UpdateInfo) {
        while (true) {
            when (val status = deps.downloader.status(id)) {
                DownloadStatus.Succeeded -> return
                DownloadStatus.Pending -> Unit
                DownloadStatus.Missing -> throw UpdateException(
                    UpdateError(UpdateErrorCode.OPERATION_CANCELLED, "The download was removed"),
                )
                is DownloadStatus.Failed -> throw UpdateException(status.error)
                is DownloadStatus.Running -> {
                    val total = status.totalBytes.takeIf { it > 0 } ?: info.fileSize ?: -1
                    moveTo(UpdateState.Downloading(info, status.downloadedBytes, total))
                    val callbacks = downloadCallbacks.toList()
                    deps.deliver { callbacks.forEach { it.onProgress(status.downloadedBytes, total) } }
                }
            }
            delay(deps.pollIntervalMillis)
        }
    }

    private fun finishDownload(state: UpdateState, error: UpdateError?) {
        val callbacks = downloadCallbacks.toList()
        downloadCallbacks.clear()
        moveTo(state)
        deps.deliver { callbacks.forEach { if (error == null) it.onCompleted() else it.onFailed(error) } }
    }

    private fun removeDownload() {
        store.download?.let { (id, _) -> deps.downloader.remove(id) }
        store.download = null
    }

    private fun discardDownload() {
        removeDownload()
        discardApk()
    }

    // endregion
    // region Installing

    fun install(callback: InstallCallback?) = command {
        val info = store.verified
        when {
            info == null || !stage.file(info).exists() -> callback.fail(
                if (downloadJob?.isActive == true) {
                    inProgress()
                } else {
                    discardApk()
                    UpdateError(UpdateErrorCode.NO_UPDATE_AVAILABLE, "There is no downloaded update to install")
                },
            )
            // The state stays as it is, so the host can call install again after the user agrees.
            !deps.canInstall() -> callback.fail(
                UpdateError(
                    UpdateErrorCode.INSTALL_PERMISSION_REQUIRED,
                    "The user has not allowed this app to install updates",
                ),
            )
            moveTo(UpdateState.Installing(info)) -> {
                // The user may have left the confirmation open; the newest request wins.
                val previous = installJob
                installJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    previous?.cancelAndJoin()
                    runInstall(info, callback)
                }
            }
            else -> callback.fail(inProgress())
        }
    }

    private suspend fun runInstall(info: UpdateInfo, callback: InstallCallback?) {
        try {
            withContext(deps.ioDispatcher) {
                ApkVerifier(deps.inspector, config.isVerifyChecksum).verify(stage.file(info), info)
            }
            val outcome = deps.installer.install(stage.file(info)) {
                deps.deliver { callback?.onInstallerLaunched() }
            }
            if (outcome == InstallOutcome.INSTALLED) {
                forgetEverything()
                moveTo(UpdateState.Completed(info))
                deps.deliver { callback?.onInstalled() }
            }
        } catch (e: CancellationException) {
            callback.fail(UpdateError(UpdateErrorCode.OPERATION_CANCELLED, "Replaced by a newer install request"))
            throw e
        } catch (e: Exception) {
            val error = e.toUpdateError()
            if (error.code in BAD_APK || config.cleanupPolicy == CleanupPolicy.AFTER_INSTALL_ATTEMPT) discardApk()
            val cancelled = error.code == UpdateErrorCode.OPERATION_CANCELLED
            moveTo(if (cancelled) UpdateState.Cancelled(info) else UpdateState.Failed(error, info))
            callback.fail(error)
        }
    }

    /** Detects that the user came back from an installer activity without installing. */
    fun onActivityResumed() {
        if (states.state.value !is UpdateState.Installing) return
        command {
            val current = states.state.value
            if (current is UpdateState.Installing && installJob?.isActive != true) {
                if (config.cleanupPolicy == CleanupPolicy.AFTER_INSTALL_ATTEMPT) discardApk()
                moveTo(UpdateState.Cancelled(current.updateInfo))
            }
        }
    }

    // endregion
    // region State

    private fun restore() {
        val installed = deps.inspector.installed().versionCode
        val verified = store.verified
        val download = store.download
        val newest = listOfNotNull(store.latest, verified, download?.second).maxByOrNull { it.versionCode }
        if (newest == null) return
        if (newest.versionCode <= installed) {
            val wasInstalledByUs = verified?.versionCode == installed
            forgetEverything()
            if (wasInstalledByUs) moveTo(UpdateState.Completed(newest))
            return
        }
        latest = newest
        if (download != null) {
            moveTo(UpdateState.DownloadQueued(download.second))
            launchDownload(download.second, download.first)
        } else {
            moveTo(restingState(hideIgnored = true))
        }
    }

    /** State to show when nothing is running. */
    private fun restingState(hideIgnored: Boolean = false): UpdateState {
        val info = latest
        return when {
            info == null -> UpdateState.Idle
            hasVerifiedApk(info) -> UpdateState.ReadyToInstall(info)
            hideIgnored && isIgnored(info) -> UpdateState.Idle
            else -> UpdateState.UpdateAvailable(info)
        }
    }

    private fun remember(info: UpdateInfo) {
        latest = info
        store.latest = info
        if (store.verified != null) {
            // Metadata such as release notes or a signed URL may change while the APK stays the same.
            if (hasVerifiedApk(info)) store.verified = info else discardApk()
        }
    }

    private fun hasVerifiedApk(info: UpdateInfo): Boolean {
        val verified = store.verified ?: return false
        return verified.versionCode == info.versionCode && verified.sha256 == info.sha256 &&
            stage.file(verified).exists()
    }

    private fun discardApk() {
        store.verified = null
        stage.clear()
    }

    private fun forgetEverything() {
        latest = null
        store.latest = null
        discardDownload()
    }

    private fun moveTo(state: UpdateState): Boolean = scope.isActive && states.transitionTo(state)

    /** Runs [block] on the engine's dispatcher after the previous session has been restored. */
    private fun command(block: () -> Unit) {
        scope.launch {
            restoreJob.join()
            guarded("process a request", block)
        }
    }

    private inline fun guarded(action: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to $action", e)
        }
    }

    private fun DownloadCallback?.fail(error: UpdateError) = deps.deliver { this?.onFailed(error) }

    private fun InstallCallback?.fail(error: UpdateError) = deps.deliver { this?.onFailed(error) }

    private fun inProgress() =
        UpdateError(UpdateErrorCode.OPERATION_IN_PROGRESS, "Another update operation is running")

    private fun Exception.toUpdateError(): UpdateError =
        (this as? UpdateException)?.error ?: UpdateError(UpdateErrorCode.UNKNOWN, "Unexpected failure: $this", this)

    // endregion

    private companion object {
        val BUSY = setOf(UpdateState.Type.CHECKING, UpdateState.Type.INSTALLING)
        val BAD_APK = setOf(
            UpdateErrorCode.CHECKSUM_MISMATCH,
            UpdateErrorCode.INVALID_APK,
            UpdateErrorCode.VERSION_MISMATCH,
            UpdateErrorCode.APP_ID_MISMATCH,
            UpdateErrorCode.SIGNATURE_MISMATCH,
        )
    }
}
