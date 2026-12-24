package com.auvalys.music.feature.recognition

import com.auvalys.music.core.SafeIntent
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalContext
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.ui.nav.Route

/**
 * Music recognition (FEATURES.md section 27 and the Quick Settings tile of 32.4).
 *
 * Ways in for other screens: `scope.open(RecognitionFeature.route())` (Home and Search microphones, You tab "Identify a
 * song", long-press on the Search tab), `RecognitionFeature.route(autostart = true)` to start listening at once.
 * From outside the app: the intent action [RecognitionActivity.ACTION_RECOGNITION].
 */
object RecognitionFeature : Feature {
    override val id = "recognition"

    /**
     * Sent to MainActivity (by the Quick Settings tile's helper of engineer sound, `RecognizeTileActivity`) to open song
     * recognition; boolean extra [EXTRA_AUTOSTART] starts listening at once. The tile starts the background service with
     * [ACTION_RECOGNIZE_BACKGROUND] (declared on [RecognitionService] in the manifest).
     */
    const val ACTION_RECOGNIZE = "com.auvalys.music.action.RECOGNIZE"
    const val ACTION_RECOGNIZE_BACKGROUND = "com.auvalys.music.action.RECOGNIZE_BACKGROUND"
    const val EXTRA_AUTOSTART = "autostart"

    override fun onAppStart(context: Context, graph: AppGraph) {
        // MainActivity belongs to the app shell: watch it for the recognition intent instead of editing it
        val app = context.applicationContext as? Application ?: return
        app.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                    if (activity.javaClass.name != "com.auvalys.music.MainActivity") return
                    if (savedInstanceState == null) handle(activity, activity.intent)
                    (activity as? ComponentActivity)?.addOnNewIntentListener { intent -> handle(activity, intent) }
                }

                override fun onActivityStarted(activity: Activity) {}

                override fun onActivityResumed(activity: Activity) {}

                override fun onActivityPaused(activity: Activity) {}

                override fun onActivityStopped(activity: Activity) {}

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
    }

    private fun handle(activity: Activity, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ACTION_RECOGNIZE && action != RecognitionActivity.ACTION_RECOGNITION) return
        val autostart = SafeIntent.bool(intent, EXTRA_AUTOSTART)
        // the request is used once: a later recreation of the activity must not open recognition again
        runCatching { activity.intent = Intent(intent).setAction(Intent.ACTION_MAIN) }
        runCatching { activity.startActivity(RecognitionActivity.intent(activity, autostart = autostart)) }
            .onFailure { Log.w("AuvalysRecognition", "could not open recognition", it) }
    }

    /** Screen ids for `Route.Feature`. */
    const val SCREEN = "recognition"
    const val SCREEN_HISTORY = "recognition_history"

    /** Arguments of [SCREEN]: "1" starts listening at once; a history row id shows that result. */
    const val ARG_AUTOSTART = "autostart"
    const val ARG_RESULT = "result"

    fun route(autostart: Boolean = false): Route = Route.Feature(SCREEN, if (autostart) mapOf(ARG_AUTOSTART to "1") else emptyMap())

    fun historyRoute(): Route = Route.Feature(SCREEN_HISTORY)

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            SCREEN to
                FeatureScreen { scope ->
                    val context = LocalContext.current
                    RecognizeScreen(
                        graph = scope.graph,
                        requestKey = scope.entry.key,
                        autostart = scope.args[ARG_AUTOSTART] == "1",
                        resultId = scope.args[ARG_RESULT]?.toLongOrNull(),
                        onBack = scope.back,
                        onHistory = { scope.open(historyRoute()) },
                        onPlay = { row -> PlayOnAuvalys.play(context, scope.graph, scope.player, row) },
                        onClose = scope.back,
                        bottomPadding = scope.bottomPadding,
                    )
                },
            SCREEN_HISTORY to
                FeatureScreen { scope ->
                    val context = LocalContext.current
                    RecognitionHistoryScreen(
                        graph = scope.graph,
                        onBack = scope.back,
                        onPlay = { row -> PlayOnAuvalys.play(context, scope.graph, scope.player, row) },
                        bottomPadding = scope.bottomPadding,
                    )
                },
        )
}
