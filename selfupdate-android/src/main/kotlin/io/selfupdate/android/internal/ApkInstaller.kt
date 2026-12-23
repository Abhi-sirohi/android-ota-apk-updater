package io.selfupdate.android.internal

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class InstallOutcome { INSTALLED, HANDED_OVER }

internal interface ApkInstaller {
    /** Installs a verified APK. Throws [UpdateException] on failure or if the user declines. */
    suspend fun install(apk: File, onLaunched: () -> Unit): InstallOutcome
}

private fun installError(message: String, cause: Throwable? = null) =
    UpdateException(UpdateError(UpdateErrorCode.INSTALLATION_FAILED, message, cause))

/** Installs through a [PackageInstaller] session, which reports the outcome. */
internal class SessionInstaller(private val context: Context) : ApkInstaller {

    override suspend fun install(apk: File, onLaunched: () -> Unit): InstallOutcome {
        val installer = context.packageManager.packageInstaller
        val result = CompletableDeferred<Unit>()
        var sessionId = -1
        try {
            sessionId = withContext(Dispatchers.IO) { createSession(installer, apk) }
            pending[sessionId] = Pending(result, onLaunched)
            withContext(Dispatchers.IO) {
                installer.openSession(sessionId).use { it.commit(statusIntent(sessionId).intentSender) }
            }
            result.await()
            return InstallOutcome.INSTALLED
        } catch (e: IOException) {
            throw installError("The APK could not be handed to the installer", e)
        } catch (e: SecurityException) {
            throw installError("Android refused the installation", e)
        } finally {
            if (sessionId != -1) {
                pending.remove(sessionId)
                // Throws if the session already ended, which is the normal case.
                if (!result.isCompleted) runCatching { installer.abandonSession(sessionId) }
            }
        }
    }

    private fun createSession(installer: PackageInstaller, apk: File): Int {
        // Sessions left behind by a killed process would otherwise count against the system limit.
        installer.mySessions.filter { it.appPackageName == context.packageName }.forEach {
            runCatching { installer.abandonSession(it.sessionId) }
        }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 26) setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
            }
        } catch (e: IOException) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
        return id
    }

    private fun statusIntent(sessionId: Int): PendingIntent {
        // The system adds the status extras, so this must be mutable. The intent is explicit and its
        // receiver is not exported.
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(
            context,
            sessionId,
            Intent(context, InstallStatusReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or mutable,
        )
    }

    private class Pending(val result: CompletableDeferred<Unit>, val onLaunched: () -> Unit)

    companion object {
        private val pending = ConcurrentHashMap<Int, Pending>()

        fun onStatus(context: Context, intent: Intent) {
            val session = pending[intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)] ?: return
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirmation =
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    try {
                        context.startActivity(confirmation!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        session.onLaunched()
                    } catch (e: RuntimeException) {
                        session.result.completeExceptionally(
                            installError("The installation confirmation could not be shown", e),
                        )
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> session.result.complete(Unit)
                else -> session.result.completeExceptionally(
                    UpdateException(
                        statusError(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)),
                    ),
                )
            }
        }

        fun statusError(status: Int, detail: String?): UpdateError {
            val (code, message) = when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED ->
                    UpdateErrorCode.OPERATION_CANCELLED to "The installation was cancelled"
                PackageInstaller.STATUS_FAILURE_STORAGE ->
                    UpdateErrorCode.STORAGE_ERROR to "Not enough storage to install the update"
                PackageInstaller.STATUS_FAILURE_INVALID ->
                    UpdateErrorCode.INVALID_APK to "Android rejected the APK as invalid"
                PackageInstaller.STATUS_FAILURE_BLOCKED ->
                    UpdateErrorCode.INSTALLATION_FAILED to "The installation was blocked by the device"
                PackageInstaller.STATUS_FAILURE_CONFLICT ->
                    UpdateErrorCode.INSTALLATION_FAILED to "The update conflicts with an installed package"
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                    UpdateErrorCode.INSTALLATION_FAILED to "The update is incompatible with this device"
                else -> UpdateErrorCode.INSTALLATION_FAILED to "The installation failed"
            }
            return UpdateError(code, message + detail?.let { ": $it" }.orEmpty())
        }
    }
}

/** Receives [PackageInstaller] results. */
internal class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = SessionInstaller.onStatus(context, intent)
}

/** Opens the system installer activity. The outcome is unknown to this process. */
internal class ActivityInstaller(private val context: Context) : ApkInstaller {
    override suspend fun install(apk: File, onLaunched: () -> Unit): InstallOutcome {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(ApkFileProvider.uriFor(context, apk), SystemDownloader.APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: RuntimeException) {
            throw installError("No package installer is available", e)
        }
        onLaunched()
        return InstallOutcome.HANDED_OVER
    }
}

/** Own subclass, so that the manifest entry does not collide with a FileProvider in the host app. */
internal class ApkFileProvider : FileProvider() {
    companion object {
        fun uriFor(context: Context, file: File) =
            getUriForFile(context, "${context.packageName}.selfupdate.files", file)
    }
}
