package com.auvalys.music.feature.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.auvalys.music.R
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.ActionRow
import com.auvalys.music.ui.settings.ChoiceDialog

/** The five widget sizes, as the widget list names them. */
private val sizes: List<Pair<String, Class<out PlayerWidgetProvider>>> =
    listOf(
        "4×2" to Widget4x2Provider::class.java,
        "2×2" to Widget2x2Provider::class.java,
        "4×1" to Widget4x1Provider::class.java,
        "2×4" to Widget2x4Provider::class.java,
        "1×1" to Widget1x1Provider::class.java,
    )

/**
 * "Tambah widget ke layar utama" (settings, Dynamic Island & widget): pick a size, then the launcher asks where to put
 * it. Launchers that cannot do this get a short message instead.
 */
@Composable
fun WidgetPinRow() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    ActionRow(R.string.settings_widget_add, icon = AuIcons.Apps) { open = true }
    if (open) {
        ChoiceDialog(
            stringResource(R.string.settings_widget_size),
            sizes,
            null,
            label = { it.first },
            onPick = { pin(context, it.second) },
            onDismiss = { open = false },
        )
    }
}

private fun pin(context: Context, provider: Class<out PlayerWidgetProvider>) {
    val ok =
        runCatching {
            val manager = context.getSystemService(AppWidgetManager::class.java)
            manager != null && manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(ComponentName(context, provider), null, null)
        }.getOrDefault(false)
    if (!ok) Toasts.show(context.getString(R.string.settings_widget_unsupported))
}
