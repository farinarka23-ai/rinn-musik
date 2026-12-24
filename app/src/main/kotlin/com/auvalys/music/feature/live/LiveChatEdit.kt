package com.auvalys.music.feature.live

import com.auvalys.music.R

/**
 * Editing an own chat message (round b56, tester: "edit a message, only for 1 hour"; server 0.7.0, b56 contract 3.1 and
 * 3.2). The server says in its welcome how long a message stays editable (`limits.chat_edit_min`); a server without it
 * (0.6.2 and older) cannot edit, so "Edit" does not show. The hour counts on the server's clock from the message's
 * `at`. Invites are never edited. Pure, so it is tested on the JVM.
 */
object ChatEdit {
    /** The minutes the contract names (and the text "1 jam" says). */
    const val CONTRACT_MIN = 60

    /** The editing window in ms, or null when the server does not edit messages. */
    fun windowMs(editMin: Int?): Long? = editMin?.takeIf { it > 0 }?.let { it * 60_000L }

    /** Until when (server ms) [msg] can be edited; null when it cannot be edited at all. */
    fun deadline(msg: LiveMsg, editMin: Int?): Long? = windowMs(editMin)?.let { msg.at + it }

    /**
     * Whether the menu offers "Edit" for [msg] now: the user's own message ([myId]), not an invite, and [serverNow]
     * still inside the window (one minute short of the hour: yes; the full hour: no).
     */
    fun allowed(msg: LiveMsg, myId: String?, editMin: Int?, serverNow: Long): Boolean {
        val window = windowMs(editMin) ?: return false
        if (myId.isNullOrBlank() || msg.user.id != myId) return false
        if (msg.invite != null) return false
        return serverNow - msg.at < window
    }

    /**
     * [msgs] after the message [id] was edited to [text] at [edited] (server ms): its text and edit time change, and
     * every reply that quotes it shows the new first 80 characters (as the server stores them). [local] = the phone's
     * own answer to its accepted edit (the server's `chat.edited` may come before or after it): the same text then
     * changes nothing, so the server's time is never replaced by the phone's guess. The same list comes back when
     * nothing changes (an unknown id, the same text), so the screen does not draw again.
     */
    fun apply(msgs: List<LiveMsg>, id: String, text: String, edited: Long, local: Boolean = false): List<LiveMsg> {
        val quote = ChatText.firstCodePoints(text, QUOTE_MAX)
        var changed = false
        val out =
            msgs.map { m ->
                when {
                    m.id == id -> {
                        if (m.text == text && (local || m.edited == edited)) {
                            m
                        } else {
                            changed = true
                            m.copy(text = text, edited = edited)
                        }
                    }
                    m.reply?.id == id && m.reply.text != quote -> {
                        changed = true
                        m.copy(reply = m.reply.copy(text = quote))
                    }
                    else -> m
                }
            }
        return if (changed) out else msgs
    }

    /** The quoted text a reply keeps (server: the first 80 characters). */
    const val QUOTE_MAX = 80

    /** The text for an edit the server refused. */
    fun error(code: String, retryMs: Long?, global: Boolean, editMin: Int?): Int =
        when (code) {
            "edit_late" -> if (editMin == null || editMin == CONTRACT_MIN) R.string.live_chat_edit_late else R.string.live_chat_edit_closed
            "not_yours" -> R.string.live_chat_edit_not_yours
            "not_found" -> R.string.live_chat_edit_gone
            "invite" -> R.string.live_chat_edit_invite
            else -> LiveMessages.chat(code, retryMs, global)
        }
}
