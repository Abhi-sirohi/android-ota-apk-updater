package io.selfupdate.android.internal

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** Reports when the app comes to the foreground, without depending on `lifecycle-process`. */
internal class AppLifecycle(
    private val onForeground: () -> Unit,
    private val onResume: () -> Unit,
) : Application.ActivityLifecycleCallbacks {
    private val visible = HashSet<Activity>()
    private var isRotating = false

    private fun onVisible(activity: Activity) {
        val wasInBackground = visible.isEmpty() && !isRotating
        isRotating = false
        visible += activity
        if (wasInBackground) onForeground()
    }

    override fun onActivityStarted(activity: Activity) = onVisible(activity)

    override fun onActivityResumed(activity: Activity) {
        // Covers an SDK that is initialized while its first activity is already starting.
        onVisible(activity)
        onResume()
    }

    override fun onActivityStopped(activity: Activity) {
        visible -= activity
        isRotating = visible.isEmpty() && activity.isChangingConfigurations
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
