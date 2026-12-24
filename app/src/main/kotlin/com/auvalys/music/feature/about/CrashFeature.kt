package com.auvalys.music.feature.about

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.theme.AuActionSheet
import com.auvalys.music.ui.theme.SheetAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Crash reports that reach the developer (docs/spec/UPDATE-CRASH.md section 1, FEATURES.md 34.3): the main process's flush of
 * the waiting reports about 3 s after it starts (with the consent "always", which is the default when nothing was
 * chosen), the consent row of the Privacy page
 * ([CrashConsentRow]) and the admin screens "Laporan crash" ([ADMIN], [DETAIL]).
 */
object CrashFeature : Feature {
    override val id = "crash"

    /** The admin list of the reports. */
    const val ADMIN = "crash.admin"

    /** One report in full (argument `id`). */
    const val DETAIL = "crash.detail"

    /** The flush waits this long after the process starts, so it never competes with the start. */
    private const val FLUSH_DELAY_MS = 3_000L

    private val JSON_TYPE = "application/json".toMediaType()

    override fun onAppStart(context: Context, graph: AppGraph) {
        graph.scope.launch(Dispatchers.IO) {
            delay(FLUSH_DELAY_MS)
            flush(context, graph)
        }
    }

    override fun screens(): Map<String, FeatureScreen> =
        mapOf(
            ADMIN to FeatureScreen { CrashListScreen(it) },
            DETAIL to FeatureScreen { CrashDetailScreen(it) },
        )

    /**
     * What the stored consent asks for at this moment: "always" sends the waiting reports, "never" deletes them, "ask"
     * only drops what is too old or too many. Runs on a background thread; never throws.
     */
    internal fun flush(context: Context, graph: AppGraph) {
        try {
            val files = context.filesDir
            val now = System.currentTimeMillis()
            when (CrashStore.readConsent(files)) {
                // a copy of the app that is not recognised (docs/spec/SEAL.md) keeps its reports until they are old
                CrashConsent.ALWAYS -> transport(graph)?.let { CrashSender.flush(files, now, it) } ?: CrashStore.prune(files, now)
                CrashConsent.NEVER -> CrashStore.deleteAll(files)
                CrashConsent.ASK -> CrashStore.prune(files, now)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * The shared OkHttp client with the contract's timeouts; no cookies, no auth header, no redirects, only the JSON. Null
     * when the sealed address or user agent cannot be opened.
     */
    private fun transport(graph: AppGraph): CrashSender.Transport? {
        val url = Sealed.serverBase()?.let { CrashSender.url(it) } ?: return null
        val agent = Sealed.plainAgent() ?: return null
        val client =
            graph.http.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .followRedirects(false)
                .build()
        return CrashSender.Transport { body ->
            val request =
                Request.Builder()
                    .url(url)
                    .header("User-Agent", agent)
                    .post(body.toRequestBody(JSON_TYPE))
                    .build()
            client.newCall(request).execute().use { it.code }
        }
    }
}

/**
 * The "Laporan crash" row of the Privacy page: the stored consent as its value, the three choices in an iOS action sheet.
 * "Selalu kirim" is the default (shown while nothing was chosen), "Tanya dulu" makes the crash screen ask, and "Jangan
 * kirim" also deletes the reports that wait on the phone.
 */
@Composable
fun CrashConsentRow(graph: AppGraph) {
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    var consent by remember { mutableStateOf<CrashConsent?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { consent = withContext(Dispatchers.IO) { CrashStore.readConsent(context.filesDir) } }
    val labelOf: @Composable (CrashConsent) -> String = {
        stringResource(
            when (it) {
                CrashConsent.ASK -> R.string.crash_mode_ask
                CrashConsent.ALWAYS -> R.string.crash_mode_always
                CrashConsent.NEVER -> R.string.crash_mode_never
            },
        )
    }
    SettingsRow(
        stringResource(R.string.crash_row_title),
        subtitle = stringResource(R.string.crash_row_summary),
        icon = AuIcons.Bug,
        onClick = { open = true },
        value = consent?.let { labelOf(it) },
    )
    if (open) {
        val actions =
            CrashConsent.entries.map { c ->
                SheetAction(labelOf(c), selected = c == consent) {
                    consent = c
                    graph.scope.launch(Dispatchers.IO) {
                        val files = context.filesDir
                        CrashStore.writeConsent(files, c)
                        when (c) {
                            CrashConsent.NEVER -> CrashStore.deleteAll(files)
                            // reports that waited for this answer go now
                            CrashConsent.ALWAYS -> CrashFeature.flush(context, graph)
                            CrashConsent.ASK -> {}
                        }
                    }
                }
            }
        AuActionSheet(stringResource(R.string.crash_row_title), null, actions, onDismiss = { open = false })
    }
}
