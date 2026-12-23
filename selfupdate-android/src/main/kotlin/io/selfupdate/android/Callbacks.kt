package io.selfupdate.android

import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateState

/** Observes a download. All methods are called on the main thread. */
public interface DownloadCallback {
    /** Reports progress. [totalBytes] is `-1` while the size is unknown. */
    public fun onProgress(downloadedBytes: Long, totalBytes: Long)

    /** The APK was downloaded **and verified**; it is ready to install. */
    public fun onCompleted()

    /** The download or verification failed, or the download was cancelled. */
    public fun onFailed(error: UpdateError)
}

/** Observes an installation. All methods are called on the main thread. */
public interface InstallCallback {
    /** Android was asked to show its installation confirmation. */
    public fun onInstallerLaunched()

    /**
     * The update was installed. Android normally stops the app while replacing it, so do not rely on
     * this being called; see [UpdateState.Completed].
     */
    public fun onInstalled()

    /** The installation failed, was cancelled, or lacks permission. */
    public fun onFailed(error: UpdateError)
}

/** Observes [UpdateState]. Called on the main thread. */
public fun interface UpdateStateListener {
    /**
     * Called with the current state on registration and after each change. States that are replaced
     * quickly may be skipped; the latest one is always delivered.
     */
    public fun onStateChanged(state: UpdateState)
}
