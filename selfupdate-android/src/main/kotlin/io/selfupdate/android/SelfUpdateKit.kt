package io.selfupdate.android

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.selfupdate.android.internal.ActivityInstaller
import io.selfupdate.android.internal.ApkStage
import io.selfupdate.android.internal.AppLifecycle
import io.selfupdate.android.internal.EngineDependencies
import io.selfupdate.android.internal.SessionInstaller
import io.selfupdate.android.internal.SystemDownloader
import io.selfupdate.android.internal.SystemPackageInspector
import io.selfupdate.android.internal.UpdateEngine
import io.selfupdate.android.internal.UpdateStore
import io.selfupdate.core.InstallMethod
import io.selfupdate.core.SelfUpdateConfig
import io.selfupdate.core.UpdateCallback
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateInfo
import io.selfupdate.core.UpdateResult
import io.selfupdate.core.UpdateState
import io.selfupdate.core.internal.UpdateStateMachine
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Entry point of the SDK.
 *
 * Call [initialize] once, preferably in `Application.onCreate`, in the app's main process. All
 * methods may be called from any thread, return without blocking, and never throw because of a failed
 * operation. Calls made before [initialize] report [UpdateErrorCode.NOT_INITIALIZED].
 */
public object SelfUpdateKit {
    private val states = UpdateStateMachine()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val mainScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
    private val listeners = ConcurrentHashMap<UpdateStateListener, Job>()

    @Volatile private var engine: UpdateEngine? = null
    private var lifecycle: Pair<Application, AppLifecycle>? = null

    /**
     * Starts the SDK and restores a download or verified APK from a previous process. Calling it again
     * replaces the configuration; a running download continues.
     */
    @JvmStatic
    @Synchronized
    public fun initialize(context: Context, config: SelfUpdateConfig) {
        val app = context.applicationContext
        engine?.close()
        lifecycle?.let { (application, callbacks) -> application.unregisterActivityLifecycleCallbacks(callbacks) }
        states.reset()

        val created = UpdateEngine(
            config,
            states,
            EngineDependencies(
                packageName = app.packageName,
                inspector = SystemPackageInspector(app),
                downloader = SystemDownloader(app, config),
                installer = when (config.installMethod) {
                    InstallMethod.PACKAGE_INSTALLER -> SessionInstaller(app)
                    InstallMethod.INSTALLER_ACTIVITY -> ActivityInstaller(app)
                },
                stage = ApkStage(File(app.cacheDir, "selfupdate")),
                store = UpdateStore(File(app.noBackupFilesDir, "selfupdate.properties")),
                canInstall = { canRequestPackageInstalls(app) },
                deliver = { mainHandler.post(it) },
            ),
        )
        engine = created
        lifecycle = (app as? Application)?.let { application ->
            val callbacks = AppLifecycle(created::onAppForegrounded, created::onActivityResumed)
            application.registerActivityLifecycleCallbacks(callbacks)
            application to callbacks
        }
    }

    /** Whether [initialize] has been called. */
    @JvmStatic
    public fun isInitialized(): Boolean = engine != null

    /** Checks for an update. Concurrent calls share one request. */
    @JvmStatic
    public fun checkForUpdates(callback: UpdateCallback) {
        mainScope.launch {
            when (val result = checkForUpdates()) {
                is UpdateResult.Available -> callback.onUpdateAvailable(result.updateInfo)
                is UpdateResult.UpToDate -> callback.onUpToDate()
                is UpdateResult.Error -> callback.onError(result.error)
            }
        }
    }

    /** Checks for an update. Cancelling the caller does not cancel a request shared with others. */
    @JvmSynthetic
    public suspend fun checkForUpdates(): UpdateResult =
        engine?.check() ?: UpdateResult.Error(notInitialized())

    /**
     * Downloads and verifies the latest release found by a check. If that download is already
     * running, [callback] is attached to it. The download continues while the app is in the background.
     */
    @JvmStatic
    @JvmOverloads
    public fun startDownload(callback: DownloadCallback? = null) {
        engine?.download(callback) ?: mainHandler.post { callback?.onFailed(notInitialized()) }
    }

    /** Cancels the running download, if any, and deletes its file. */
    @JvmStatic
    public fun cancelDownload() {
        engine?.cancelDownload()
    }

    /**
     * Verifies the downloaded APK again and asks Android to install it. Android always asks the user to
     * confirm. Call this while the app is visible, otherwise Android may suppress the confirmation.
     *
     * Reports [UpdateErrorCode.INSTALL_PERMISSION_REQUIRED] if the user must first allow
     * installations; see [createInstallPermissionIntent].
     */
    @JvmStatic
    @JvmOverloads
    public fun installUpdate(callback: InstallCallback? = null) {
        engine?.install(callback) ?: mainHandler.post { callback?.onFailed(notInitialized()) }
    }

    /** Current state. */
    @JvmStatic
    public fun getState(): UpdateState = states.state.value

    /** Current state as a flow. The same instance is used across [initialize] calls. */
    @get:JvmSynthetic
    public val stateFlow: StateFlow<UpdateState>
        get() = states.state

    /** Registers [listener] until [removeStateListener] is called. */
    @JvmStatic
    public fun addStateListener(listener: UpdateStateListener) {
        val job = mainScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            states.state.collect(listener::onStateChanged)
        }
        if (listeners.putIfAbsent(listener, job) == null) job.start() else job.cancel()
    }

    /** Registers [listener] until [activity] is destroyed. */
    @JvmStatic
    public fun addStateListener(activity: Activity, listener: UpdateStateListener) {
        addStateListener(listener)
        val application = activity.application
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(destroyed: Activity) {
                if (destroyed === activity) {
                    removeStateListener(listener)
                    application.unregisterActivityLifecycleCallbacks(this)
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    /** Unregisters [listener]. */
    @JvmStatic
    public fun removeStateListener(listener: UpdateStateListener) {
        listeners.remove(listener)?.cancel()
    }

    /** Latest known release that is newer than the installed version, or `null`. */
    @JvmStatic
    public fun getLatestUpdate(): UpdateInfo? = engine?.latest

    /** Version code of the installed application. */
    @JvmStatic
    public fun getInstalledVersionCode(context: Context): Long =
        SystemPackageInspector(context.applicationContext).installed().versionCode

    /**
     * Stops automatic checks from offering [updateInfo]. Manual checks still report it, and a newer
     * release is offered again.
     *
     * @return `false` if the update is mandatory and therefore cannot be ignored.
     */
    @JvmStatic
    public fun ignoreUpdate(updateInfo: UpdateInfo): Boolean {
        if (updateInfo.isMandatory) return false
        val current = engine ?: return false
        current.ignore(updateInfo)
        return true
    }

    /**
     * Enables or disables automatic checks, for example from a settings screen. The choice is
     * remembered. It has no effect unless automatic checks are enabled in the configuration.
     */
    @JvmStatic
    public fun setAutomaticChecksEnabled(enabled: Boolean) {
        engine?.setAutomaticChecksEnabled(enabled)
    }

    /** Whether the user has allowed this app to install packages. Always `true` below Android 8. */
    @JvmStatic
    public fun canRequestPackageInstalls(context: Context): Boolean = try {
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()
    } catch (_: SecurityException) {
        false // The host app removed REQUEST_INSTALL_PACKAGES from the merged manifest.
    }

    /** Creates an intent for the settings screen where the user can allow installations. */
    @JvmStatic
    public fun createInstallPermissionIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }

    private fun notInitialized() =
        UpdateError(UpdateErrorCode.NOT_INITIALIZED, "Call SelfUpdateKit.initialize() first")
}
