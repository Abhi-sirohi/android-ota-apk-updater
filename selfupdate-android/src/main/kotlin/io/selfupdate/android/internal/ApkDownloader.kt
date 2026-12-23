package io.selfupdate.android.internal

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import io.selfupdate.core.SelfUpdateConfig
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import io.selfupdate.core.internal.ResolvedDownload
import java.io.InputStream
import java.util.UUID

internal sealed class DownloadStatus {
    /** Waiting for a connection, a retry or a free slot. */
    object Pending : DownloadStatus()
    class Running(val downloadedBytes: Long, val totalBytes: Long) : DownloadStatus()
    object Succeeded : DownloadStatus()
    class Failed(val error: UpdateError) : DownloadStatus()

    /** The download no longer exists, for example because the user removed it. */
    object Missing : DownloadStatus()
}

/** Downloads files in a way that survives process death. Failures are thrown as [UpdateException]. */
internal interface ApkDownloader {
    fun enqueue(download: ResolvedDownload): Long
    fun status(id: Long): DownloadStatus
    fun open(id: Long): InputStream

    /** Cancels the download if necessary and deletes its file. Never throws. */
    fun remove(id: Long)
}

/** [ApkDownloader] backed by Android's [DownloadManager]. */
internal class SystemDownloader(
    private val context: Context,
    private val config: SelfUpdateConfig,
) : ApkDownloader {

    private val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    override fun enqueue(download: ResolvedDownload): Long = guarded {
        val title = config.notificationTitle
            ?: context.applicationInfo.loadLabel(context.packageManager).toString()
        val request = DownloadManager.Request(Uri.parse(download.url))
            .setTitle(title)
            .setMimeType(APK_MIME_TYPE)
            .setAllowedOverMetered(config.isAllowMeteredDownload)
            .setAllowedOverRoaming(config.isAllowRoamingDownload)
            // Visible while running only: tapping a completed notification would open the APK
            // before it has been verified.
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(context, null, "selfupdate/${UUID.randomUUID()}.apk")
        download.headers.forEach { (name, value) -> request.addRequestHeader(name, value) }
        manager.enqueue(request)
    }

    override fun status(id: Long): DownloadStatus = guarded {
        val cursor = manager.query(DownloadManager.Query().setFilterById(id))
            ?: return@guarded DownloadStatus.Missing
        cursor.use {
            if (!it.moveToFirst()) return@guarded DownloadStatus.Missing
            fun int(column: String) = it.getInt(it.getColumnIndexOrThrow(column))
            fun long(column: String) = it.getLong(it.getColumnIndexOrThrow(column))
            when (int(DownloadManager.COLUMN_STATUS)) {
                DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.Succeeded
                DownloadManager.STATUS_FAILED ->
                    DownloadStatus.Failed(downloadError(int(DownloadManager.COLUMN_REASON)))
                DownloadManager.STATUS_RUNNING -> DownloadStatus.Running(
                    long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                    long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                )
                else -> DownloadStatus.Pending
            }
        }
    }

    override fun open(id: Long): InputStream = guarded {
        ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(id))
    }

    override fun remove(id: Long) {
        // Fails only if the system download provider is unavailable; then there is nothing to remove.
        runCatching { manager.remove(id) }
    }

    /** The provider behind DownloadManager can be disabled by the user or vendor, and then throws. */
    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        val storage = e is IllegalStateException
        throw UpdateException(
            UpdateError(
                if (storage) UpdateErrorCode.STORAGE_ERROR else UpdateErrorCode.DOWNLOAD_FAILED,
                if (storage) "External storage is unavailable" else "The system download service failed",
                e,
            ),
        )
    }

    companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        fun downloadError(reason: Int): UpdateError = when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE ->
                UpdateError(UpdateErrorCode.STORAGE_ERROR, "Not enough storage for the download")
            DownloadManager.ERROR_DEVICE_NOT_FOUND, DownloadManager.ERROR_FILE_ERROR ->
                UpdateError(UpdateErrorCode.STORAGE_ERROR, "The download could not be stored")
            401, 403 ->
                UpdateError(UpdateErrorCode.UNAUTHORIZED, "HTTP $reason while downloading", httpStatus = reason)
            in 400..599 -> UpdateError(
                UpdateErrorCode.DOWNLOAD_FAILED,
                "HTTP $reason while downloading",
                isRecoverable = reason >= 500,
                httpStatus = reason,
            )
            else -> UpdateError(UpdateErrorCode.DOWNLOAD_FAILED, "The download failed (reason $reason)")
        }
    }
}
