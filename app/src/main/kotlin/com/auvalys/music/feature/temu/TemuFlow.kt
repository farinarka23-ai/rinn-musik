package com.auvalys.music.feature.temu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.account.auvalys.AccountGate
import com.auvalys.music.feature.live.JoinCodes
import com.auvalys.music.feature.live.LiveFeature
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.components.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Creating and joining (TITIK-TEMU.md section 1): the screens are open only with Akun Auvalys (SATU-AKUN.md 3.2; the
 * app no longer registers anonymous users, so there is no name step); joining looks the code up and shows the confirm
 * sheet, and nothing changes before the user taps "Gabung". After creating or joining the taste is uploaded at once (up
 * to 20 s, it goes on in the background after that) and the page opens. "Gabung dengan kode" takes a Dengar Bersama
 * room code too (DENGAR-BERSAMA-2.md 3.2): it opens that room's join question in Dengar Bersama ([openRoute]).
 */
internal class TemuFlow(
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    private val openRoute: (Route) -> Unit = {},
    private val openPage: (id: String, invite: Boolean) -> Unit,
) {
    sealed interface Next {
        data object Create : Next

        class Join(val code: String) : Next
    }

    sealed interface Step {
        data object None : Step

        data object Code : Step

        class Confirm(val code: String, val invite: TemuInvite) : Step
    }

    var step by mutableStateOf<Step>(Step.None)
        private set

    var busy by mutableStateOf(false)
        private set

    /** What went wrong with the typed code, under the code field ("Kode tidak ditemukan"). */
    var codeError by mutableStateOf<String?>(null)

    private val context get() = graph.app

    fun create() = start(Next.Create)

    /** "Gabung dengan kode": the code sheet. */
    fun askCode() {
        if (!busy) step = Step.Code
    }

    /** A code from a link: a Titik Temu invite. */
    fun join(code: String) = start(Next.Join(code))

    /**
     * A code from "Gabung dengan kode" or its scanner: a Titik Temu invite goes on to the join question here, a room
     * code to Dengar Bersama; a code that is neither says so under the field.
     */
    fun submitCode(typed: JoinCodes.Typed) {
        if (busy) return
        codeError = null
        busy = true
        scope.launch {
            try {
                when (val target = JoinCodes.resolve(graph, typed)) {
                    is JoinCodes.Resolved.Room -> {
                        step = Step.None
                        openRoute(LiveFeature.joinRoute(target.code, target.name))
                    }
                    is JoinCodes.Resolved.Temu -> joinNow(target.code, target.invite)
                    JoinCodes.Resolved.NotFound -> codeError = context.getString(R.string.temu_err_code)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocialException) {
                if (e.problem == SocialProblem.NEED_ACCOUNT || e.problem == SocialProblem.UNAUTHORIZED) {
                    step = Step.None
                } else {
                    codeError = context.getString(TemuMessages.of(e.problem, TemuPlace.CODE))
                }
            } catch (e: Exception) {
                android.util.Log.w("AuvalysTemu", "code failed: ${e.javaClass.simpleName}")
                codeError = context.getString(R.string.social_err_later)
            } finally {
                busy = false
            }
        }
    }

    /** A sheet was closed (it animates out by itself, so it always goes); work already running still finishes. */
    fun dismiss() {
        step = Step.None
        codeError = null
    }

    private fun start(next: Next) {
        if (busy) return
        // the screens are gated already; should the account be gone meanwhile, "Masuk dulu" comes first
        AccountGate.open(graph, toLive = false) { proceed(next) }
    }

    /** "Gabung" on the confirm sheet. */
    fun confirm() {
        val s = step as? Step.Confirm ?: return
        work(onFail = { p -> TemuMessages.of(p, TemuPlace.CODE) }) {
            val info = TemuRepo.join(graph, s.code)
            uploadNow()
            step = Step.None
            openPage(info.id, false)
        }
    }

    private fun proceed(next: Next) {
        work(onFail = { p -> TemuMessages.of(p, if (next is Next.Join) TemuPlace.CODE else TemuPlace.OTHER) }) { proceedNow(next) }
    }

    private suspend fun proceedNow(next: Next) {
        when (next) {
            Next.Create -> {
                val info = TemuRepo.create(graph)
                uploadNow()
                step = Step.None
                openPage(info.id, true)
            }
            is Next.Join -> joinNow(next.code, null)
        }
    }

    /** The invite of [code] ([known] = looked up already): its join question, or its page for a member. */
    private suspend fun joinNow(code: String, known: TemuInvite?) {
        val invite = known ?: TemuRepo.invite(graph, code)
        TemuRepo.loadCache(context)
        if (TemuRepo.list.value.items.orEmpty().any { it.id == invite.temuId }) {
            // already a member: nothing to confirm, the page opens
            step = Step.None
            openPage(invite.temuId, false)
        } else {
            step = Step.Confirm(code, invite)
        }
    }

    /** The taste right after creating or joining, in the app's scope (it finishes even when the page changes). */
    private suspend fun uploadNow() {
        val job = graph.scope.async { runCatching { TasteSync.run(graph, UploadReason.JOINED) }.getOrDefault(false) }
        withTimeoutOrNull(20_000) { job.await() }
    }

    private fun work(onFail: (SocialProblem) -> Int, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocialException) {
                // "Masuk dulu" opens by itself for a need_account answer (SocialClient); no toast over it
                if (e.problem != SocialProblem.NEED_ACCOUNT) Toasts.show(context.getString(onFail(e.problem)))
                // an identity the server no longer knows (or not linked): the screen's gate asks to sign in again
                if (e.problem == SocialProblem.UNAUTHORIZED || e.problem == SocialProblem.NEED_ACCOUNT) step = Step.None
            } catch (e: Exception) {
                android.util.Log.w("AuvalysTemu", "flow failed: ${e.javaClass.simpleName}")
                Toasts.show(context.getString(com.auvalys.music.R.string.social_err_later), failure = true)
            } finally {
                busy = false
            }
        }
    }
}
