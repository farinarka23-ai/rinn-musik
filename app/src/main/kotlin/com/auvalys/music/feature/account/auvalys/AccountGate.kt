package com.auvalys.music.feature.account.auvalys

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.graph
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.ui.components.GlassPillButton
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuMenuSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The gate of Dengar Bersama and Titik Temu (SATU-AKUN.md 3.2): both need Akun Auvalys. Their entries (the Kamu tab's
 * rows, the Panel kontrol, room and invite links) go through [open]: signed in, the place opens at once; otherwise the
 * shared sheet "Masuk dulu" shows over the current page and, after the Google sign-in (and the restore it may bring),
 * the place opens as the user wanted. A `need_account` answer of any server call opens the same sheet (nothing is
 * wiped). Right after a sign-in outside the welcome the username is asked once ("Pilih username", skippable), except on
 * the way to Dengar Bersama, which asks for it itself. The screens also check by themselves ([rememberSignedIn]).
 */
internal object AccountGate {
    sealed interface Ask {
        /** "Masuk dulu"; [then] opens the place afterwards; [toLive] = it is Dengar Bersama (it asks the username itself). */
        class SignIn(val then: (() -> Unit)?, val toLive: Boolean) : Ask

        /** "Pilih username" right after a sign-in; [then] runs after it (also after "Nanti"). */
        class Username(val then: (() -> Unit)?) : Ask
    }

    var ask by mutableStateOf<Ask?>(null)
        private set

    /** Touches the object outside any composition so its state is born in the global snapshot (MainActivity). */
    fun warm() = Unit

    /** The welcome is on screen: it leads its own onboarding, so the gate stays out of its way. */
    var welcomeOpen by mutableStateOf(false)
        private set

    /** A link that needs the account came while the welcome was open: it is asked for once the welcome has gone. */
    private var deferred: Pair<Boolean, () -> Unit>? = null

    fun welcomeShown() {
        welcomeOpen = true
    }

    fun welcomeGone(graph: AppGraph) {
        welcomeOpen = false
        deferred?.let { (toLive, then) ->
            deferred = null
            open(graph, toLive, then)
        }
    }

    /** The last sign-in ([AuvalysLogin.State.Done.seq]) that was looked at, so it is followed only once. */
    @Volatile private var handledSeq = 0

    /** Signed in for these features (after reading what the phone keeps). */
    suspend fun signedIn(context: Context): Boolean {
        val account = AccountStore.load(context)
        val user = SocialIdentity.current(context)
        return SatuAkun.signedIn(account?.userId, user?.id)
    }

    /** Opens a Dengar Bersama ([toLive]) or Titik Temu place with [then]: at once when signed in, else after "Masuk dulu". */
    fun open(graph: AppGraph, toLive: Boolean, then: () -> Unit) {
        graph.scope.launch(Dispatchers.Main) {
            when {
                signedIn(graph.app) -> then()
                welcomeOpen -> deferred = toLive to then
                ask == null -> ask = Ask.SignIn(then, toLive)
            }
        }
    }

    /** A server call answered `need_account`: "Masuk dulu" over the current page. */
    fun needAccount() {
        if (ask == null && !welcomeOpen) ask = Ask.SignIn(null, toLive = false)
    }

    fun close() {
        ask = null
    }

    /** The gate's sign-in is done: the sheet goes, the place opens once the restore has ended. */
    fun signedInFromGate(graph: AppGraph, a: Ask.SignIn) {
        if (ask === a) ask = null
        follow(graph, a.then, toLive = a.toLive)
    }

    /**
     * A screen's own "Masuk dulu" ([screenGate]) is done: the restore first, then "Pilih username" (skippable) when the
     * account has none, then [then].
     */
    fun afterScreenSignIn(graph: AppGraph, then: () -> Unit) = follow(graph, then, toLive = false)

    /** A sign-in outside the welcome and the gate (Pengaturan): the username is asked once it is useful. */
    fun onSignIn(graph: AppGraph, done: AuvalysLogin.State.Done) {
        if (done.seq <= handledSeq) return
        handledSeq = done.seq
        if (done.origin != AuvalysLogin.Origin.OTHER || welcomeOpen) return
        follow(graph, null, toLive = false)
    }

    private fun follow(graph: AppGraph, then: (() -> Unit)?, toLive: Boolean) {
        graph.scope.launch(Dispatchers.Main) {
            // the restore (its progress and result) shows first; nothing else opens over it
            CloudRestoreFlow.awaitEnded()
            val user = SocialIdentity.current(graph.app)
            val wantName = SatuAkun.askUsernameAfterSignIn(hasUsername = user?.username != null, toLive = toLive) && signedIn(graph.app)
            if (wantName && ask == null && !welcomeOpen) ask = Ask.Username(then) else then?.invoke()
        }
    }

    /** "Pilih username" was answered (a name set, or "Nanti"): the place opens. */
    fun usernameDone(a: Ask.Username) {
        if (ask === a) ask = null
        a.then?.invoke()
    }
}

/**
 * Signed in to Akun Auvalys for Dengar Bersama and Titik Temu: null while the phone still reads what it keeps, then
 * whether the stored account is the identity's user (an old anonymous identity counts as not signed in). Follows
 * signing in and out.
 */
@Composable
internal fun rememberSignedIn(): Boolean? {
    val context = LocalContext.current
    val account by AccountStore.state.collectAsState()
    val user by SocialIdentity.state.collectAsState()
    val ready by produceState(false) {
        AccountStore.load(context)
        SocialIdentity.current(context)
        value = true
    }
    return if (!ready) null else SatuAkun.signedIn(account?.userId, user?.id)
}

/**
 * A screen's own gate (Titik Temu's list and page): null while the phone reads what it keeps, false = "Masuk dulu"
 * shows over the screen ("Batal" leaves it through [onLeave]), true = signed in, the screen may load. After the
 * sign-in the restore ends first (its progress and result show) and the username is asked once (skippable), then it
 * turns true. Signing out while the screen is open brings the sheet back.
 */
@Composable
internal fun screenGate(onLeave: () -> Unit): Boolean? {
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    var gate by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { gate = AccountGate.signedIn(context) }
    val signed = rememberSignedIn()
    LaunchedEffect(signed) { if (signed == false && gate == true) gate = false }
    if (gate == false) {
        AccountGateSheet(
            onSignedIn = {
                gate = null
                // the restore and the username first (the shared host draws them), then the screen loads
                AccountGate.afterScreenSignIn(context.graph) { ui.launch { gate = AccountGate.signedIn(context) } }
            },
            onDismiss = onLeave,
        )
    }
    return gate
}

/**
 * "Masuk dulu" (the iOS sheet): the Auvalys tile, the title, one line on why, the Google button ([AuvalysSignInButton])
 * and "Batal". [onSignedIn] runs once the sign-in this sheet started is done.
 */
@Composable
internal fun AccountGateSheet(onSignedIn: () -> Unit, onDismiss: () -> Unit) {
    val c = Au.colors
    AuMenuSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AuvalysTile(56.dp)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.account_gate_title), style = Ts.section, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.account_gate_line), style = Ts.secondary, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 28.dp))
            Spacer(Modifier.height(22.dp))
            AuvalysSignInButton(Modifier.padding(horizontal = 20.dp), from = AuvalysLogin.Origin.GATE, onSignedIn = onSignedIn)
            Spacer(Modifier.height(10.dp))
            GlassPillButton(stringResource(R.string.look_cancel), Modifier.fillMaxWidth().padding(horizontal = 20.dp), height = 52.dp, onClick = onDismiss)
        }
    }
}

/**
 * Draws the gate over the app (StartHost puts it once above every screen): "Masuk dulu" and "Pilih username" after a
 * sign-in; it also listens for `need_account` answers and follows sign-ins made elsewhere (Pengaturan).
 */
@Composable
internal fun AccountGateHost(graph: AppGraph) {
    LaunchedEffect(Unit) { SocialClient.needAccount.collect { AccountGate.needAccount() } }
    val login by AuvalysLogin.state.collectAsState()
    LaunchedEffect(login) { (login as? AuvalysLogin.State.Done)?.let { AccountGate.onSignIn(graph, it) } }
    when (val a = AccountGate.ask) {
        is AccountGate.Ask.SignIn -> AccountGateSheet(onSignedIn = { AccountGate.signedInFromGate(graph, a) }, onDismiss = { AccountGate.close() })
        is AccountGate.Ask.Username -> {
            val done = remember(a) { { AccountGate.usernameDone(a) } }
            UsernameSheet(graph, UsernamePurpose.AFTER_SIGN_IN, onDone = done, onDismiss = done)
        }
        null -> {}
    }
}
