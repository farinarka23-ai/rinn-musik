package com.auvalys.music.feature.account.auvalys

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.social.SocialIdentity

/** The short messages of the account (Indonesian and English; plain, no codes). */
internal object AccountMessages {
    fun of(p: AccountProblem): Int =
        when (p) {
            AccountProblem.OFFLINE -> R.string.social_err_offline
            AccountProblem.UNAUTHORIZED -> R.string.account_auvalys_gone
            AccountProblem.STORAGE_FULL -> R.string.account_auvalys_server_full
            AccountProblem.TOO_LARGE -> R.string.account_auvalys_too_large
            AccountProblem.BROKEN -> R.string.account_auvalys_restore_broken
            AccountProblem.NOT_CONFIGURED -> R.string.account_auvalys_unavailable
            AccountProblem.UNKNOWN_COPY -> R.string.seal_short
            // b62: these three used to fall into the generic message, so a failing backup never said why
            AccountProblem.RATE_LIMITED -> R.string.account_auvalys_busy
            AccountProblem.UNREACHABLE -> R.string.account_auvalys_unreachable
            AccountProblem.SERVER -> R.string.account_auvalys_server_error
            AccountProblem.NEED_ACCOUNT -> R.string.social_err_need_account
            else -> R.string.social_err_later
        }

    fun signIn(p: AccountProblem): Int =
        when (p) {
            AccountProblem.OFFLINE -> R.string.social_err_offline
            // the auth endpoints allow 30 tries per hour; Google or the server unreachable (503)
            AccountProblem.RATE_LIMITED -> R.string.account_auvalys_busy
            AccountProblem.UNREACHABLE -> R.string.account_auvalys_unreachable
            AccountProblem.SERVER -> R.string.account_auvalys_server_error
            AccountProblem.NOT_CONFIGURED -> R.string.account_auvalys_unavailable
            AccountProblem.UNKNOWN_COPY -> R.string.seal_short
            // the handoff code was used, or is older than its 60 s (404)
            AccountProblem.NOT_FOUND -> R.string.account_auvalys_sign_in_expired
            // a wrong verifier burns the code (403); a banned user (403)
            else -> R.string.account_auvalys_sign_in_failed
        }

    /** "Cadangkan sekarang". */
    fun backup(context: Context, o: CloudBackup.Outcome): String =
        when (o) {
            CloudBackup.Outcome.Uploaded -> context.getString(R.string.account_auvalys_backed_up)
            CloudBackup.Outcome.Unchanged -> context.getString(R.string.account_auvalys_unchanged)
            CloudBackup.Outcome.NotSignedIn -> context.getString(R.string.account_auvalys_gone)
            is CloudBackup.Outcome.Failed -> context.getString(of(o.problem))
        }
}

/** Signing out, deleting the account and the devices (AKUN-AUVALYS.md sections 2 and 3). */
internal object AccountActions {
    /**
     * "Keluar": ends this device's session on the server (when it can be reached), then forgets the token here. The
     * phone's data stays; Dengar Bersama and Titik Temu are locked again ("Masuk dulu").
     */
    suspend fun signOut(graph: AppGraph) {
        runCatching { AccountApi.logout(graph) }
        CloudRestoreFlow.reset()
        AccountStore.clear(graph.app)
        SocialIdentity.wipe(graph.app)
    }

    /**
     * "Hapus akun": the user, its sessions, backups, username and memberships are deleted on the server, then the
     * identity here. Throws [AccountException] when the server could not do it (nothing changes here then); an
     * identity the server no longer knows counts as deleted.
     */
    suspend fun deleteAccount(graph: AppGraph) {
        try {
            AccountApi.deleteAccount(graph)
        } catch (e: AccountException) {
            if (e.problem != AccountProblem.UNAUTHORIZED) throw e
        }
        CloudRestoreFlow.reset()
        AccountStore.clear(graph.app)
        SocialIdentity.wipe(graph.app)
    }

    /** The identity was wiped (signed out, deleted, or unknown to the server): the account on this phone goes too. */
    suspend fun onIdentityGone(context: Context) {
        if (SocialIdentity.state.value != null) return
        CloudRestoreFlow.reset()
        AccountStore.clear(context)
    }

    /** At start: an account whose identity is missing or another user's is forgotten. */
    suspend fun verify(context: Context) {
        val s = AccountStore.load(context) ?: return
        val user = SocialIdentity.current(context)
        if (user == null || user.id != s.userId) AccountStore.clear(context)
    }
}
