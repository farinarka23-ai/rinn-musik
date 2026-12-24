package com.auvalys.music.feature.live

import com.auvalys.music.R
import com.auvalys.music.feature.temu.TemuCodes
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * Room invites and photos in the chats (DENGAR-BERSAMA-2.md sections 2.1 and 2.3). A server before 0.5.0 sends neither
 * `invite` nor `avatar` (both stay null) and refuses an invite with `bad_request`. Pure, so it is tested on the JVM.
 */

/** A room invite in Obrolan umum: the server attaches it from the sender's live room at the time of sending. */
@Serializable
data class LiveInvite(val code: String = "", val name: String = "", val host: LiveHostInfo = LiveHostInfo(), val members: Int = 0, val song: LiveSong? = null)

/** Invites in the public chat. Pure. */
object ChatInvites {
    /** The server takes one invite per user every 60 s. */
    const val EVERY_MS = 60_000L

    /** The phone is in no room, so there is nothing to invite to. */
    const val NOT_IN_ROOM = "not_in_room"

    /**
     * `chat.send` with `invite:true` on the public chat. It carries no text: a server before 0.5.0 then answers
     * `bad_request` ("text is required") instead of posting a bare message without the card.
     */
    fun frame(n: String?): String =
        buildJsonObject {
            put("t", "chat.send")
            put("ch", LiveChannels.GLOBAL)
            put("invite", true)
            if (n != null) put("n", n.take(32))
        }.toString()

    /** The invite of [msg] when it can be drawn as a card (a valid room code, written as the server writes it), else null. */
    fun of(msg: LiveMsg): LiveInvite? {
        val inv = msg.invite ?: return null
        val code = TemuCodes.normalize(inv.code) ?: return null
        return inv.copy(code = code, members = inv.members.coerceIn(0, 999), song = inv.song?.let { it.copy(thumb = ChatPhotos.url(it.thumb)) })
    }

    /** A join answered with this code means the room is gone ("Ruang sudah berakhir"). */
    fun gone(code: String): Boolean = code == "not_found" || code == "room_ended"

    /** The text for an invite that could not be sent. */
    fun error(code: String, retryMs: Long?): Int =
        when (code) {
            "bad_request", NOT_IN_ROOM -> R.string.live_chat_invite_failed
            else -> LiveMessages.chat(code, retryMs, global = true)
        }

    /** What "Salin" copies: the message's text, or the room's link for an invite without text. */
    fun copyText(msg: LiveMsg): String {
        val inv = of(msg)
        return if (inv != null && msg.text.isBlank()) RoomCodes.link(inv.code) else msg.text
    }

    /** One line for the reply preview: the message's text, or the room's name for an invite without text. */
    fun preview(msg: LiveMsg): String {
        val inv = of(msg)
        return ChatText.preview(if (inv != null && msg.text.isBlank()) inv.name else msg.text)
    }
}

/** Pictures the server names (profile photos, song covers): only https addresses are loaded. Pure. */
object ChatPhotos {
    fun url(raw: String?): String? = raw?.trim()?.takeIf { it.startsWith("https://") && it.length <= 500 }
}
