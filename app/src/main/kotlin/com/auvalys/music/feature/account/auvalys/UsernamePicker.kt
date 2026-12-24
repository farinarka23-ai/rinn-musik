package com.auvalys.music.feature.account.auvalys

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.auvalys.music.ui.theme.DialogButton
import com.auvalys.music.ui.theme.AuDialog
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.social.Usernames
import com.auvalys.music.ui.components.BrandLoader
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.AuTextField
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuShape
import com.auvalys.music.ui.theme.popPress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.foundation.clickable

/*
 * The username of Akun Auvalys (SATU-AKUN.md 3.1-3.3, rules in DENGAR-BERSAMA.md section 1): one form for the
 * welcome's "Pilih username" step, the sheet right after other sign-ins, the sheet of Dengar Bersama and "Ubah
 * username" in Akun Auvalys. The field shows "@" before the name; the server is asked 400 ms after typing stops.
 */

/** Where the username form is used: its title, line and buttons differ. */
internal enum class UsernamePurpose {
    /** Right after a sign-in (the welcome's step, the sheet after other sign-ins): "Lanjut" and "Nanti". */
    AFTER_SIGN_IN,

    /** Dengar Bersama without a username (it is needed there): "Lanjut" and "Batal". */
    LIVE,

    /** "Ubah username" in Akun Auvalys ("Pilih username" while there is none): "Simpan" and "Batal", with the 30-day rule. */
    CHANGE,
}

/** The state of one username form: the typed name, the server's answer and its suggestions, sending. */
@Stable
internal class UsernamePick(private val graph: AppGraph) {
    sealed interface Status {
        /** Typing: the check runs 400 ms after it stops; the rule line shows meanwhile. */
        data object Waiting : Status

        data object Checking : Status

        data object Available : Status

        /** The name is the account's username already. */
        data object Same : Status

        data object Taken : Status

        /** Reserved, or refused by the server's rules. */
        data object Refused : Status

        class Rule(val problem: Usernames.Problem) : Status

        /** Changed less than 30 days ago: possible again at [at]. */
        class TooSoon(val at: Long) : Status

        /** The check or the change failed (offline, server): [text] says so. Sending may still be tried. */
        class Failed(val text: Int) : Status
    }

    var text by mutableStateOf("")
    var status by mutableStateOf<Status>(Status.Waiting)
        private set
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set

    /** The account's username now (null = none yet). */
    var current by mutableStateOf<String?>(null)
        private set

    /** When the username can be changed again (0 = not known). */
    var nextAt by mutableLongStateOf(0L)
        private set

    val name: String get() = Usernames.normalize(text)

    /** The 30-day rule holds the change back (known from an earlier change or a "too soon" answer). */
    val blocked: Boolean get() = name != current && SatuAkun.changeBlocked(nextAt, System.currentTimeMillis(), current != null)

    /**
     * "Simpan" can be tapped: a valid name the server did not refuse. The 30-day rule does not turn it off: a tap then
     * shows the rule in red under the field ([submit]; owner, 29 Nov 2026: shown only after "Simpan").
     */
    val canSubmit: Boolean
        get() =
            ready && !busy && Usernames.problem(name) == null &&
                when (status) {
                    Status.Available, Status.Same, is Status.Failed -> true
                    else -> false
                }

    /** Reads the account: the username it has, else the e-mail's or the Google name's proposal ([Usernames.seed]). */
    suspend fun load(context: Context) {
        val account = AccountStore.load(context)
        val me = SocialIdentity.current(context)
        current = me?.username
        nextAt = account?.usernameNextAt ?: 0L
        text = current ?: Usernames.seed(account?.email, account?.name?.ifBlank { null } ?: me?.name)
        ready = true
    }

    /** The typed text changed: the line waits for the check. */
    fun typing() {
        status = Status.Waiting
    }

    /** Checks the typed name: the rules here, then the server (with its suggestions). */
    suspend fun check() {
        val n = name
        if (n.isEmpty()) {
            status = Status.Waiting
            suggestions = emptyList()
            return
        }
        // a reserved name is still asked: the server suggests free names like it
        Usernames.problem(n)?.takeIf { it != Usernames.Problem.RESERVED }?.let {
            status = Status.Rule(it)
            suggestions = emptyList()
            return
        }
        if (n == current) {
            status = Status.Same
            suggestions = emptyList()
            return
        }
        status = Status.Checking
        var found = emptyList<String>()
        val next =
            try {
                val a = SocialAccount.checkUsername(graph, n)
                found = a.suggestions
                when (a.check) {
                    SocialAccount.NameCheck.AVAILABLE -> Status.Available
                    SocialAccount.NameCheck.TAKEN -> Status.Taken
                    SocialAccount.NameCheck.RESERVED, SocialAccount.NameCheck.INVALID -> Status.Refused
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocialException) {
                // a reserved name stays refused when the server cannot be asked
                if (Usernames.problem(n) == Usernames.Problem.RESERVED) Status.Refused else Status.Failed(SocialErrors.message(e.problem))
            }
        if (n != name) return
        status = next
        suggestions = found
    }

    /** Sets the typed name as the username; true when it is the account's username now. Errors show in the line. */
    suspend fun submit(): Boolean {
        val n = name
        if (n == current) return true
        if (!canSubmit) return false
        // changed less than 30 days ago (known here): the rule shows in red under the field, nothing is sent
        if (blocked) {
            status = Status.TooSoon(nextAt)
            return false
        }
        busy = true
        val old = current
        try {
            SocialAccount.setUsername(graph, n)
            current = n
            val at = SatuAkun.nextChangeAfterSet(System.currentTimeMillis(), old, n)
            if (at > 0) noteNextChange(at)
            status = Status.Same
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocialException) {
            status =
                when (e.problem) {
                    SocialProblem.TAKEN -> Status.Taken
                    SocialProblem.RESERVED, SocialProblem.BAD_REQUEST -> Status.Refused
                    SocialProblem.TOO_SOON -> SatuAkun.nextChangeFromTooSoon(System.currentTimeMillis(), e.retryAfterSec).let { at -> noteNextChange(at); Status.TooSoon(at) }
                    else -> Status.Failed(SocialAccount.usernameMessage(e.problem))
                }
            // a name taken meanwhile: the server's suggestions for it
            if (e.problem == SocialProblem.TAKEN) runCatching { suggestions = SocialAccount.checkUsername(graph, n).suggestions }
            return false
        } finally {
            busy = false
        }
    }

    private suspend fun noteNextChange(at: Long) {
        nextAt = at
        AccountStore.update(graph.app) { it.copy(usernameNextAt = at) }
    }
}

/** A username form that reads the account once and checks the name 400 ms after typing stops. */
@Composable
internal fun rememberUsernamePick(graph: AppGraph): UsernamePick {
    val context = LocalContext.current
    val pick = remember { UsernamePick(graph) }
    LaunchedEffect(Unit) { pick.load(context) }
    LaunchedEffect(pick.text, pick.ready) {
        if (!pick.ready) return@LaunchedEffect
        pick.typing()
        delay(400)
        pick.check()
    }
    return pick
}

private fun ruleText(p: Usernames.Problem): Int =
    when (p) {
        Usernames.Problem.SHORT -> R.string.live_username_short
        Usernames.Problem.LONG -> R.string.live_username_long
        Usernames.Problem.CHARS -> R.string.live_username_chars
        Usernames.Problem.START -> R.string.live_username_start
        Usernames.Problem.DOTS -> R.string.live_username_dots
        Usernames.Problem.END -> R.string.live_username_end
        Usernames.Problem.RESERVED -> R.string.account_username_refused
    }

/** "28 Des 2026". */
@Composable
private fun dayText(at: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return SimpleDateFormat("d MMM yyyy", locale).format(Date(at))
}

/**
 * The form itself: the "@" field ([AlertField]), one line under it (the rule while typing, "Memeriksa…", "Tersedia"
 * with a tick, "Sudah dipakai", "Tidak boleh dipakai", a failure, and the 30-day rule in red only after "Simpan" was
 * tapped) and the server's suggestions as chips (a tap puts one into the field). [centered]: the line and the chips
 * are centred (inside the iOS alert); [onDone]: the keyboard's done key.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UsernameForm(
    pick: UsernamePick,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    centered: Boolean = false,
    onDone: (() -> Unit)? = null,
) {
    val c = Au.colors
    Column(modifier.fillMaxWidth(), horizontalAlignment = if (centered) androidx.compose.ui.Alignment.CenterHorizontally else androidx.compose.ui.Alignment.Start) {
        val refused =
            pick.status is UsernamePick.Status.Taken || pick.status is UsernamePick.Status.Refused || pick.status is UsernamePick.Status.Rule ||
                pick.status is UsernamePick.Status.TooSoon
        AlertField(
            pick.text,
            { pick.text = Usernames.typed(it) },
            modifier = fieldModifier,
            hint = stringResource(R.string.live_username_hint),
            prefix = "@",
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            isError = refused,
            readOnly = !pick.ready,
            onDone = onDone,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 20.dp).padding(horizontal = 4.dp),
            horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            when (val s = pick.status) {
                UsernamePick.Status.Waiting -> Text(stringResource(R.string.account_username_rule), style = Ts.secondary, color = c.muted)
                UsernamePick.Status.Checking -> {
                    BrandLoader(size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.live_username_checking), style = Ts.secondary, color = c.muted)
                }
                UsernamePick.Status.Available -> {
                    Icon(AuIcons.Check, null, tint = c.accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.account_username_available), style = Ts.secondary, color = c.text)
                }
                UsernamePick.Status.Same -> Text(stringResource(R.string.account_username_same), style = Ts.secondary, color = c.muted)
                UsernamePick.Status.Taken -> Text(stringResource(R.string.account_username_taken), style = Ts.secondary, color = c.error)
                UsernamePick.Status.Refused -> Text(stringResource(R.string.account_username_refused), style = Ts.secondary, color = c.error)
                is UsernamePick.Status.Rule -> Text(stringResource(ruleText(s.problem)), style = Ts.secondary, color = c.error)
                is UsernamePick.Status.TooSoon -> Text(stringResource(R.string.account_username_too_soon, dayText(s.at)), style = Ts.secondary, color = c.error)
                is UsernamePick.Status.Failed -> Text(stringResource(s.text), style = Ts.secondary, color = c.muted)
            }
        }
        val chips = pick.suggestions
        if (chips.isNotEmpty() && (pick.status is UsernamePick.Status.Taken || pick.status is UsernamePick.Status.Refused)) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (centered) androidx.compose.ui.Alignment.CenterHorizontally else androidx.compose.ui.Alignment.Start),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (s in chips) SuggestionChip(s) { pick.text = s }
            }
        }
    }
}

/**
 * The text field of an iOS alert (also the onboarding's username step): 44 dp, 10 dp corners, a soft fill with a thin
 * edge that turns red when [isError], 17 sp text, an optional muted [prefix] that is not part of the value ("@"), the
 * grey [hint] while empty, and the round clear button at the end while it holds text (owner, 29 Nov 2026: "bagusin
 * kolom nya buat isi").
 */
@Composable
internal fun AlertField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    prefix: String? = null,
    isError: Boolean = false,
    readOnly: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    onDone: (() -> Unit)? = null,
) {
    val c = Au.colors
    val shape = RoundedCornerShape(10.dp)
    val edge by animateColorAsState(if (isError) c.error else c.text.copy(alpha = if (c.dark) 0.16f else 0.2f), tween(180), label = "alertFieldEdge")
    val fill = if (c.dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f)
    val style = Au.type.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal, color = c.text)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        readOnly = readOnly,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(c.text),
        keyboardOptions = keyboard,
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().height(44.dp).clip(shape).background(fill).border(1.dp, edge, shape).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                if (prefix != null) Text(prefix, style = style.copy(color = c.muted))
                Box(Modifier.weight(1f), contentAlignment = androidx.compose.ui.Alignment.CenterStart) {
                    if (value.isEmpty() && hint != null) Text(hint, style = style.copy(color = c.muted.copy(alpha = 0.7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                if (value.isNotEmpty() && !readOnly) {
                    // iOS's clear button: a small grey disc with a cross
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { onValueChange("") },
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        Box(Modifier.size(18.dp).clip(CircleShape).background(c.muted.copy(alpha = 0.6f)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                            Icon(AuIcons.Close, stringResource(R.string.look_clear), tint = if (c.dark) Color.Black else Color.White, modifier = Modifier.size(11.dp))
                        }
                    }
                }
            }
        },
    )
}

/** One suggestion: "@name" in a quiet capsule that presses like the app's buttons. */
@Composable
private fun SuggestionChip(name: String, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .clip(AuShape.Pill)
            .background(c.surfaceHigh)
            .popPress(interactions)
            .clickable(interactions, null, role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text("@$name", style = Ts.secondary, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/**
 * The username pop-up: the iOS alert with a text field (beta 43; it was a sheet from the bottom, which the keyboard
 * covered: owner, 29 Nov 2026 "bikin biar pop up ditengah aja ... kayak iphone"). Centred, it rises above the keyboard
 * by itself (the alert pads for the IME); bold title ("Pilih username" / "Ubah username"), one line (where it is used,
 * or the 30-day rule when changing), the form (field focused at once so the keyboard opens, the status line, the
 * suggestions), and the two alert buttons side by side: "Nanti"/"Batal" on the left, "Lanjut"/"Simpan" (bold) on the
 * right, both off while the name is being saved.
 */
@Composable
internal fun UsernameSheet(graph: AppGraph, purpose: UsernamePurpose, onDone: () -> Unit, onDismiss: () -> Unit) {
    val ui = rememberCoroutineScope()
    val pick = rememberUsernamePick(graph)
    // "Ubah username" with a username to change; "Pilih username" while there is none
    val changing = purpose == UsernamePurpose.CHANGE && pick.current != null
    val main = if (purpose == UsernamePurpose.CHANGE) R.string.account_auvalys_save else R.string.account_auvalys_continue
    val second = if (purpose == UsernamePurpose.AFTER_SIGN_IN) R.string.account_auvalys_later else R.string.look_cancel
    val focus = remember { FocusRequester() }
    LaunchedEffect(pick.ready) { if (pick.ready) runCatching { focus.requestFocus() } }
    val save: () -> Unit = { if (pick.canSubmit) ui.launch { if (pick.submit()) onDone() } }
    AuDialog(
        title = stringResource(if (changing) R.string.account_username_change else R.string.account_username_pick),
        // changing: no line about the 30-day rule up front; it shows in red only after "Simpan" (owner, 29 Nov 2026)
        message = if (changing) null else stringResource(R.string.account_username_line),
        buttons =
            listOf(
                DialogButton(stringResource(second), cancel = true, enabled = !pick.busy) { onDismiss() },
                DialogButton(stringResource(main), main = true, enabled = pick.canSubmit && !pick.busy, keepOpen = true) { save() },
            ),
        onDismiss = { if (!pick.busy) onDismiss() },
    ) {
        UsernameForm(pick, fieldModifier = Modifier.focusRequester(focus), centered = true, onDone = save)
    }
}

/**
 * "Ubah nama": the same iOS alert with a text field (beta 43): the display name (the Google name at first; 1 to 30
 * characters) saved with `PATCH /v1/users/me`; a name the server refuses says so under the field.
 */
@Composable
internal fun NameSheet(graph: AppGraph, initial: String, onDismiss: () -> Unit) {
    val ui = rememberCoroutineScope()
    var text by remember { mutableStateOf(SocialAccount.suggest(initial)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val clean = SocialAccount.cleanName(text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AuDialog(
        title = stringResource(R.string.account_auvalys_rename),
        message = stringResource(R.string.account_auvalys_name_line),
        buttons =
            listOf(
                DialogButton(stringResource(R.string.look_cancel), cancel = true, enabled = !busy) { onDismiss() },
                DialogButton(stringResource(R.string.account_auvalys_save), main = true, enabled = clean != null && !busy, keepOpen = true) {
                    val name = clean ?: return@DialogButton
                    busy = true
                    ui.launch {
                        try {
                            val user = SocialAccount.rename(graph, name)
                            AccountStore.update(graph.app) { it.copy(name = user.name) }
                            onDismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: SocialException) {
                            error = SocialAccount.nameMessage(e.problem)
                        } finally {
                            busy = false
                        }
                    }
                },
            ),
        onDismiss = { if (!busy) onDismiss() },
    ) {
        AlertField(
            text,
            {
                if (it.codePointCount(0, it.length) <= SocialAccount.NAME_MAX) text = it
                error = null
            },
            modifier = Modifier.focusRequester(focus),
            hint = stringResource(R.string.social_name_hint),
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            isError = error != null,
        )
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(it), style = Ts.secondary, color = Au.colors.error, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}
