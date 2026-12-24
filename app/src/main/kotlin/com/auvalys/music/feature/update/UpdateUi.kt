package com.auvalys.music.feature.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.graph
import com.auvalys.music.ui.findActivity
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.AuAlert
import com.auvalys.music.ui.settings.AuProgressAlert
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SwitchRow
import com.auvalys.music.ui.theme.Au
import java.util.Locale

/**
 * The update alerts (UPDATE-CRASH.md 2.2): one host, drawn from [UpdateController.state], so which alert shows does not
 * depend on which screen is open or on pressing Home. Every alert is the app's iOS alert.
 */
@Composable
fun UpdateAlerts() {
    val state by UpdateController.state.collectAsState()
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
    val cancelLabel = stringResource(R.string.look_cancel)
    when (val s = state) {
        UpdateState.Idle -> Unit
        is UpdateState.Offer -> OfferAlert(s, locale)
        is UpdateState.NeedPermission ->
            AuAlert(
                stringResource(R.string.update_permission_title),
                stringResource(R.string.update_permission_text),
                listOf(
                    DialogAction(stringResource(R.string.update_later), cancel = true) {},
                    // the alert stays up behind the system page; coming back continues the update
                    DialogAction(stringResource(R.string.update_open_settings), main = true, closes = false) { context.findActivity()?.let { UpdateController.openPermissionSettings(it) } },
                ),
                onDismiss = { UpdateController.cancel(context) },
                dismissible = !s.forced,
            )
        is UpdateState.Downloading -> if (!s.hidden) DownloadAlert(s, locale)
        is UpdateState.Working ->
            AuProgressAlert(
                title = stringResource(if (s.installing) R.string.update_installing else R.string.update_preparing),
                progress = null,
                actions = listOf(DialogAction(cancelLabel, cancel = true) {}),
                onDismiss = { UpdateController.cancel(context) },
            )
        is UpdateState.DownloadFailed ->
            AuAlert(
                null,
                stringResource(
                    when (s.problem) {
                        DownloadProblem.SPACE -> R.string.update_failed_space
                        DownloadProblem.BUSY -> R.string.update_failed_busy
                        DownloadProblem.RATE_LIMITED -> R.string.update_failed_limit
                        DownloadProblem.GONE -> R.string.update_failed_gone
                        else -> R.string.update_download_failed
                    },
                ),
                // a limit that is used up or an update that is gone: another tap would only be refused again
                if (s.problem == DownloadProblem.GONE || s.problem == DownloadProblem.RATE_LIMITED) {
                    listOf(DialogAction(stringResource(R.string.look_ok), main = true) {})
                } else {
                    listOf(
                        DialogAction(cancelLabel, cancel = true) {},
                        DialogAction(stringResource(R.string.update_retry), main = true, closes = false) { UpdateController.accept(context) },
                    )
                },
                onDismiss = { UpdateController.cancel(context) },
                dismissible = !s.forced,
            )
        is UpdateState.InstallFailed ->
            AuAlert(
                stringResource(R.string.update_install_failed),
                stringResource(installProblemText(s.problem)),
                if (s.canRetry) {
                    listOf(
                        DialogAction(cancelLabel, cancel = true) {},
                        DialogAction(stringResource(R.string.update_retry), main = true, closes = false) { UpdateController.accept(context) },
                    )
                } else {
                    listOf(DialogAction(stringResource(R.string.look_ok), main = true) {})
                },
                onDismiss = { UpdateController.cancel(context) },
                dismissible = !s.forced,
            )
        is UpdateState.Invalid ->
            AuAlert(
                stringResource(R.string.update_invalid_title),
                stringResource(R.string.update_invalid_text),
                listOf(DialogAction(stringResource(R.string.look_ok), main = true) {}),
                onDismiss = { UpdateController.cancel(context) },
                dismissible = !s.forced,
            )
    }
}

private fun installProblemText(p: InstallProblem): Int =
    when (p) {
        InstallProblem.ABORTED -> R.string.update_install_aborted
        InstallProblem.BLOCKED -> R.string.update_install_blocked
        InstallProblem.STORAGE -> R.string.update_install_storage
        InstallProblem.INVALID, InstallProblem.CONFLICT -> R.string.update_install_conflict
        InstallProblem.INCOMPATIBLE -> R.string.update_install_incompatible
        InstallProblem.TIMEOUT -> R.string.update_install_timeout
        InstallProblem.OTHER -> R.string.update_install_other
    }

/** "Pembaruan tersedia": the version and its size, then the notes; "Nanti" and "Perbarui" (only "Perbarui" when forced). */
@Composable
private fun OfferAlert(s: UpdateState.Offer, locale: Locale) {
    val context = LocalContext.current
    val notes = s.manifest.notes
    val notesBody: (@Composable ColumnScope.() -> Unit)? =
        if (notes.isBlank()) {
            null
        } else {
            {
                Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    Text(notes, style = Au.type.small, color = Au.colors.muted, textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    AuAlert(
        stringResource(R.string.update_title),
        stringResource(R.string.update_offer_line, s.manifest.name, UpdateRules.megabytes(s.manifest.size, locale)),
        buildList {
            if (!s.forced) add(DialogAction(stringResource(R.string.update_later), cancel = true) {})
            add(DialogAction(stringResource(R.string.update_now), main = true, closes = false) { UpdateController.accept(context) })
        },
        onDismiss = { UpdateController.later() },
        dismissible = !s.forced,
        body = notesBody,
    )
}

/** "Mengunduh pembaruan": a thin bar, "x dari y MB" and "Batal"; back hides it and the download goes on in the notification. */
@Composable
private fun DownloadAlert(s: UpdateState.Downloading, locale: Locale) {
    val context = LocalContext.current
    // "Batal" closes the alert like back does; which one it was decides what happens when it has faded out
    var cancelled by remember { mutableStateOf(false) }
    AuProgressAlert(
        title = stringResource(R.string.update_downloading),
        progress = UpdateRules.fraction(s.done, s.total),
        detail = stringResource(R.string.update_progress, UpdateRules.megabytes(s.done, locale), UpdateRules.megabytes(s.total, locale)),
        actions = listOf(DialogAction(stringResource(R.string.look_cancel), cancel = true) { cancelled = true }),
        onDismiss = { if (cancelled || s.forced) UpdateController.cancel(context) else UpdateController.hideProgress() },
        dismissible = !s.forced,
    )
}

/** The About rows: "Periksa pembaruan" and the "Beri tahu saat ada pembaruan" switch. Both live in the page's card. */
@Composable
fun UpdateRows() {
    val context = LocalContext.current
    val checking by UpdateController.checking.collectAsState()
    SettingsRow(
        stringResource(if (checking) R.string.update_checking else R.string.update_check),
        icon = AuIcons.Update,
        onClick = { UpdateController.checkNow(context) },
    )
    SwitchRow(
        context.graph.prefs,
        UpdatePrefs.Notify,
        R.string.update_notify,
        icon = AuIcons.Bell,
        onChange = { on ->
            context.graph.prefs.put(UpdatePrefs.Notify, on)
            UpdateBackground.schedule(context, on)
        },
    )
}
