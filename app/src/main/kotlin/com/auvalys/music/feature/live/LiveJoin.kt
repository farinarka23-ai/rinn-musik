package com.auvalys.music.feature.live

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.seal.Sealed
import com.auvalys.music.feature.account.auvalys.AlertField
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.temu.ScanDialog
import com.auvalys.music.feature.temu.TemuCodes
import com.auvalys.music.feature.temu.TemuInvite
import com.auvalys.music.feature.temu.TemuRepo
import com.auvalys.music.ui.components.Toasts
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuDialog
import com.auvalys.music.ui.theme.DialogButton
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One code box for Dengar Bersama and Titik Temu (DENGAR-BERSAMA-2.md 2.5 and 3.2): a typed, pasted or scanned code is
 * a room or a Titik Temu invite, and every "Gabung dengan kode" opens the right place. The server (0.5.0) answers
 * `GET /v1/codes/<code>`; an older one (0.4.0) does not have it, so a code it does not resolve is looked up as a room
 * (its public invite page) and then as a Titik Temu invite, both without side effects.
 */
internal object JoinCodes {
    enum class Kind { ROOM, TEMU }

    /** A code as typed: [kind] is known when it came as a link. */
    data class Typed(val code: String, val kind: Kind?)

    sealed interface Resolved {
        data class Room(val code: String, val name: String? = null, val members: Int? = null) : Resolved

        /** [invite] = already looked up (the join question needs it). */
        data class Temu(val code: String, val invite: TemuInvite? = null) : Resolved

        data object NotFound : Resolved
    }

    /**
     * What the user typed, pasted or scanned: a room link, a Titik Temu link, text with one of them, or a bare code
     * (lower case, spaces and dashes are fine). Null when it is none of them. Pure, tested.
     */
    fun read(raw: String?): Typed? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        RoomCodes.fromLink(text)?.let { return Typed(it, Kind.ROOM) }
        TemuCodes.fromLink(text)?.let { return Typed(it, Kind.TEMU) }
        TemuCodes.normalize(text)?.let { return Typed(it, null) }
        RoomCodes.findIn(text)?.let { return Typed(it, Kind.ROOM) }
        TemuCodes.findIn(text)?.let { return Typed(it, Kind.TEMU) }
        return null
    }

    /** The answer of `GET /v1/codes/<code>`: `{"kind":"room","name","members"}` or `{"kind":"temu","name"}`. Pure, tested. */
    fun answer(code: String, body: String?): Resolved? {
        val o = body?.takeIf { it.length < 64 * 1024 }?.let { runCatching { LiveFrames.json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return null
        fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (str("kind")) {
            "room" -> Resolved.Room(code, str("name")?.takeIf { it.isNotBlank() }, (o["members"] as? JsonPrimitive)?.content?.toIntOrNull())
            "temu" -> Resolved.Temu(code)
            else -> null
        }
    }

    /** Where [typed] leads. Throws [SocialException] when the server cannot be asked (offline, rate limited, ...). */
    suspend fun resolve(graph: AppGraph, typed: Typed): Resolved {
        val code = typed.code
        when (typed.kind) {
            Kind.ROOM -> return Resolved.Room(code)
            Kind.TEMU -> return Resolved.Temu(code)
            null -> {}
        }
        val answer =
            try {
                SocialClient.call(graph, "GET", "/v1/codes/$code")
            } catch (e: SocialException) {
                if (e.problem != SocialProblem.NOT_FOUND) throw e
                null
            }
        answer?.let { a -> answer(code, a.body)?.let { return it } }
        // 404: no such code, or a server before 0.5.0 without this address; both other places are asked
        if (roomExists(graph, code)) return Resolved.Room(code)
        return try {
            Resolved.Temu(code, TemuRepo.invite(graph, code))
        } catch (e: SocialException) {
            if (e.problem == SocialProblem.NOT_FOUND || e.problem == SocialProblem.BAD_REQUEST) Resolved.NotFound else throw e
        }
    }

    /** The room's public invite page (`/r/<code>`, every server version): 200 while the room is live, 404 when not. */
    private suspend fun roomExists(graph: AppGraph, code: String): Boolean =
        try {
            val route = Sealed.roomRoute() ?: throw SocialException(SocialProblem.UNKNOWN_COPY)
            SocialClient.call(graph, "GET", route + code, auth = false)
            true
        } catch (e: SocialException) {
            if (e.problem == SocialProblem.NOT_FOUND) false else throw e
        }
}

/**
 * "Gabung dengan kode": the centred iOS alert with a text field above the keyboard (DENGAR-BERSAMA-2.md 3.2), the same
 * in Dengar Bersama and Titik Temu. A room or Titik Temu code, a link or text with one works; "Pindai QR" scans the
 * invite. [error] shows under the field (and clears when the text changes, [onEdit]); while [busy] the buttons wait.
 */
@Composable
internal fun JoinCodeAlert(busy: Boolean, error: String?, onSubmit: (JoinCodes.Typed) -> Unit, onEdit: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = Au.colors
    var text by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    val typed = JoinCodes.read(text)
    // "Kode tidak valid" only once enough characters are there
    val invalid = typed == null && text.count { it.isLetterOrDigit() } >= TemuCodes.LENGTH
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val askCamera =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) scanning = true else Toasts.show(context.getString(R.string.temu_camera_denied))
        }
    val submit: () -> Unit = { if (!busy) typed?.let(onSubmit) }
    AuDialog(
        title = stringResource(R.string.live_join_code),
        buttons =
            listOf(
                DialogButton(stringResource(R.string.look_cancel), cancel = true, enabled = !busy) { onDismiss() },
                DialogButton(stringResource(R.string.live_join), main = true, enabled = typed != null && !busy, keepOpen = true) { submit() },
            ),
        onDismiss = { if (!busy) onDismiss() },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            AlertField(
                text,
                {
                    if (it.length <= 120) {
                        text = it
                        onEdit()
                    }
                },
                modifier = Modifier.focusRequester(focus),
                hint = stringResource(R.string.live_join_hint),
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                isError = invalid || error != null,
                onDone = submit,
            )
            val line =
                when {
                    busy -> stringResource(R.string.live_join_checking)
                    error != null -> error
                    invalid -> stringResource(R.string.temu_code_invalid)
                    else -> null
                }
            Text(
                line.orEmpty(),
                style = Ts.secondary,
                color = if (!busy && (error != null || invalid)) c.error else c.muted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp).padding(top = 6.dp),
            )
            Row(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .heightIn(min = 40.dp)
                    .clickable(remember { MutableInteractionSource() }, null, enabled = !busy, role = Role.Button) {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true else askCamera.launch(Manifest.permission.CAMERA)
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(AuIcons.Qr, null, tint = c.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.temu_code_scan), style = Ts.rowTitleSmall, color = c.accent)
            }
            Spacer(Modifier.height(2.dp))
        }
    }
    if (scanning) {
        ScanDialog(
            onCode = { raw ->
                val t = JoinCodes.read(raw)
                if (t != null) {
                    scanning = false
                    text = t.code
                    onEdit()
                    onSubmit(t)
                    true
                } else {
                    false
                }
            },
            onCameraError = {
                scanning = false
                Toasts.show(context.getString(R.string.temu_camera_failed))
            },
            onCancel = { scanning = false },
            prompt = stringResource(R.string.live_join_scan_prompt),
        )
    }
}
