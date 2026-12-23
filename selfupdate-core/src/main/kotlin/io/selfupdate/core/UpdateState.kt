package io.selfupdate.core

/**
 * Current position in the update lifecycle.
 *
 * Kotlin code can use an exhaustive `when` on the subclasses. Java code can `switch` on [type] and
 * read [updateInfo] and [error] without casting.
 */
public sealed class UpdateState(
    /** Discriminator for Java `switch` statements. */
    public val type: Type,
    /** The release this state refers to, if any. */
    public open val updateInfo: UpdateInfo?,
    /** The failure; non-null only for [Failed]. */
    public open val error: UpdateError?,
) {
    /** All state kinds. */
    public enum class Type {
        IDLE, CHECKING, UP_TO_DATE, UPDATE_AVAILABLE, DOWNLOAD_QUEUED, DOWNLOADING,
        VERIFYING, READY_TO_INSTALL, INSTALLING, COMPLETED, FAILED, CANCELLED,
    }

    /** Nothing has happened yet. */
    public object Idle : UpdateState(Type.IDLE, null, null)

    /** The update endpoint is being queried. */
    public object Checking : UpdateState(Type.CHECKING, null, null)

    /** The installed version is the latest one. */
    public object UpToDate : UpdateState(Type.UP_TO_DATE, null, null)

    /** A newer version exists and has not been downloaded. */
    public class UpdateAvailable(override val updateInfo: UpdateInfo) :
        UpdateState(Type.UPDATE_AVAILABLE, updateInfo, null)

    /** The download is scheduled, or waiting for a network connection or a retry. */
    public class DownloadQueued(override val updateInfo: UpdateInfo) :
        UpdateState(Type.DOWNLOAD_QUEUED, updateInfo, null)

    /** The APK is being downloaded. [totalBytes] is `-1` while the size is unknown. */
    public class Downloading(
        override val updateInfo: UpdateInfo,
        public val downloadedBytes: Long,
        public val totalBytes: Long,
    ) : UpdateState(Type.DOWNLOADING, updateInfo, null) {
        /** Progress from 0 to 100, or `-1` while the size is unknown. */
        public val progressPercent: Int
            get() = percentOf(downloadedBytes, totalBytes)
    }

    /** The checksum, package identity and signature of the APK are being verified. */
    public class Verifying(override val updateInfo: UpdateInfo) :
        UpdateState(Type.VERIFYING, updateInfo, null)

    /** A verified APK is on the device. */
    public class ReadyToInstall(override val updateInfo: UpdateInfo) :
        UpdateState(Type.READY_TO_INSTALL, updateInfo, null)

    /** The APK was handed to the system installer, which may be waiting for the user. */
    public class Installing(override val updateInfo: UpdateInfo) :
        UpdateState(Type.INSTALLING, updateInfo, null)

    /**
     * The update was installed. Android stops the app while replacing it, so this is normally
     * observed after the next launch.
     */
    public class Completed(override val updateInfo: UpdateInfo) :
        UpdateState(Type.COMPLETED, updateInfo, null)

    /** An operation failed. */
    public class Failed(override val error: UpdateError, updateInfo: UpdateInfo?) :
        UpdateState(Type.FAILED, updateInfo, error)

    /** A download or installation was cancelled. */
    public class Cancelled(override val updateInfo: UpdateInfo) :
        UpdateState(Type.CANCELLED, updateInfo, null)

    override fun toString(): String = buildString {
        append(type)
        updateInfo?.let { append("(v").append(it.versionCode).append(')') }
        error?.let { append(": ").append(it.code) }
    }

    public companion object {
        /** Returns [downloaded] as a percentage of [total], or `-1` if [total] is unknown. */
        @JvmStatic
        public fun percentOf(downloaded: Long, total: Long): Int =
            if (total <= 0) -1 else (downloaded.toDouble() / total * 100).toInt().coerceIn(0, 100)
    }
}
