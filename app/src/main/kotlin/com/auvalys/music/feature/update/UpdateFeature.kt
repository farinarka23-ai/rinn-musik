package com.auvalys.music.feature.update

import com.auvalys.music.core.SafeIntent
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.core.util.Consumer
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.ui.theme.AuvalysTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Updates from inside the app (FEATURES.md section 29, UPDATE-CRASH.md 2.2): a check about 4 s after the main screen first
 * appears (once per process), the "Periksa pembaruan" row of About ([CheckRow]), a periodic background check with a
 * notification, and the alerts that download, check and install the new version. The alerts are drawn by one host view
 * that this feature adds to every main screen; their state lives in [UpdateController].
 */
object UpdateFeature : Feature {
    override val id = "update"

    private const val MAIN = "com.auvalys.music.MainActivity"
    private const val HANDLED = "com.auvalys.music.extra.UPDATE_HANDLED"
    private const val HOST_TAG = "auvalys-update-host"

    @Volatile private var firstOpen = true

    override fun onAppStart(context: Context, graph: AppGraph) {
        val app = context.applicationContext as? Application ?: return
        // cleaning and scheduling read the settings and the disk: not on the main thread
        graph.scope.launch(Dispatchers.IO) {
            runCatching { UpdateBackground.housekeeping(app) }
            runCatching { UpdateBackground.schedule(app, graph.prefs.now(UpdatePrefs.Notify)) }
        }
        app.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    UpdateController.onActivityStarted()
                }

                override fun onActivityStopped(activity: Activity) {
                    UpdateController.onActivityStopped()
                }

                override fun onActivityResumed(activity: Activity) {
                    if (activity.javaClass.name != MAIN) return
                    attachHost(activity)
                    UpdateController.onForeground(activity)
                    handleOpenIntent(activity, activity.intent)
                    if (UpdateController.consumeOpened()) {
                        // a cold start waits a little longer so the first screen is drawn before any alert
                        val wait = if (firstOpen) 4_000L else 1_500L
                        firstOpen = false
                        Handler(Looper.getMainLooper()).postDelayed({ UpdateController.checkOnOpen(activity) }, wait)
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

                override fun onActivityPaused(activity: Activity) {}

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
    }

    /** A tap on a notification of the updater: the alert of the moment, or a fresh check. */
    private fun handleOpenIntent(activity: Activity, intent: Intent?) {
        if (intent == null || intent.action != UpdateNotifications.ACTION_SHOW || SafeIntent.bool(intent, HANDLED)) return
        SafeIntent.mark(intent, HANDLED)
        UpdateNotifications.cancel(activity, UpdateNotifications.ID_AVAILABLE)
        when (UpdateController.state.value) {
            UpdateState.Idle -> UpdateController.checkNow(activity)
            is UpdateState.Downloading -> UpdateController.showProgress()
            else -> Unit
        }
    }

    /** Adds the zero-size host view of the alerts to [activity] once; the alerts are windows of their own. */
    private fun attachHost(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        if (decor.findViewWithTag<View>(HOST_TAG) != null) return
        runCatching {
            val view = ComposeView(activity)
            view.tag = HOST_TAG
            (activity as? LifecycleOwner)?.let { view.setViewTreeLifecycleOwner(it) }
            (activity as? SavedStateRegistryOwner)?.let { view.setViewTreeSavedStateRegistryOwner(it) }
            view.setContent { AuvalysTheme { UpdateAlerts() } }
            activity.addContentView(view, ViewGroup.LayoutParams(0, 0))
            // a notification tapped while the app is already open arrives here (the activity is single-task)
            (activity as? ComponentActivity)?.addOnNewIntentListener(Consumer<Intent> { handleOpenIntent(activity, it) })
        }.onFailure { android.util.Log.w("AuvalysUpdate", "update alerts could not be added", it) }
    }

    /** The update rows of About: "Periksa pembaruan" and "Beri tahu saat ada pembaruan" (the name is kept for AboutPage). */
    @Composable
    fun CheckRow(highlight: Int? = null) {
        UpdateRows()
    }
}
