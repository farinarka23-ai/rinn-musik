package com.auvalys.music.feature.live

import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialClient
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem

/** The REST parts of Dengar Bersama: the public rooms and the user's own record. */
internal object LiveApi {
    /** `GET /v1/rooms`: public rooms, busiest first. Throws [SocialException]. */
    suspend fun rooms(graph: AppGraph): List<LiveRoomListing> {
        val answer = SocialClient.call(graph, "GET", "/v1/rooms")
        return LiveFrames.rooms(answer.body) ?: throw SocialException(SocialProblem.SERVER, answer.status)
    }

    /** `GET /v1/users/me`: the name, username and role as the server has them (stored here too). */
    suspend fun refreshMe(graph: AppGraph) {
        SocialAccount.refreshMe(graph)
    }
}

/** Short messages for the live error codes (DENGAR-BERSAMA.md section 2, server 0.2.0). Pure, tested. */
object LiveMessages {
    /** A message that could not be sent: a new account waits 10 minutes for the public chat ("rejected" with a wait). */
    fun chat(code: String, retryMs: Long?, global: Boolean): Int =
        when {
            code == "rejected" && retryMs != null && global -> R.string.live_err_new_account
            code == "bad_request" -> R.string.live_chat_bad_text
            else -> of(code)
        }

    /** A suggestion that could not be sent ("forbidden" = the host turned suggestions off, "full" = 30 are waiting). */
    fun suggest(code: String): Int =
        when (code) {
            "forbidden" -> R.string.live_err_suggest_off
            "full" -> R.string.live_usulan_full
            else -> of(code)
        }

    fun of(code: String): Int =
        when (code) {
            "need_username" -> R.string.live_err_need_username
            "need_account" -> R.string.social_err_need_account
            "not_found" -> R.string.live_err_not_found
            "forbidden" -> R.string.live_err_forbidden
            "full" -> R.string.live_err_full
            "slow_mode" -> R.string.live_err_slow
            "rejected" -> R.string.live_err_rejected
            "banned" -> R.string.live_err_banned
            "muted" -> R.string.live_err_muted
            "too_long" -> R.string.live_err_too_long
            "room_ended" -> R.string.live_room_ended
            "replaced" -> R.string.live_err_replaced
            "busy" -> R.string.live_err_busy
            LiveConnection.OFFLINE -> R.string.social_err_offline
            else -> R.string.social_err_later
        }
}
