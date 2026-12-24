package com.auvalys.music.feature.live

import com.auvalys.music.feature.social.SocialAccount
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * The live protocol of srv.auvalys.id (docs/spec/DENGAR-BERSAMA.md sections 2, 3, 5, 6): JSON text frames, one object
 * each, the type in "t". Pure, so parsing and building are tested on the JVM.
 */

/**
 * A song as rooms send it. Strings are capped before sending ([LiveOut.song]). [by] = who requested it (server 0.7.0
 * attaches it to play.state songs that came from an accepted request; never sent by the app, absent on older servers).
 */
@Serializable
data class LiveSong(val id: String, val title: String = "", val artists: List<String> = emptyList(), val thumb: String? = null, val dur: Int? = null, val by: LiveSuggestionBy? = null)

@Serializable
data class LiveMember(val id: String, val username: String? = null, val name: String = "", val joinedAt: Long = 0L, val avatar: String? = null)

/** The room's playback: [at] is the server's time of [pos] (server ms), [by] who sent it. */
@Serializable
data class LivePlay(
    val song: LiveSong? = null,
    val pos: Long = 0L,
    val playing: Boolean = false,
    val queue: List<LiveSong> = emptyList(),
    val at: Long = 0L,
    val by: String? = null,
)

@Serializable
data class LiveRoomInfo(
    val id: String,
    val code: String = "",
    val name: String = "",
    val host: String = "",
    @SerialName("public") val listed: Boolean = false,
    val control: String = CONTROL_HOST,
    val suggest: Boolean = true,
    val createdAt: Long = 0L,
    val members: List<LiveMember> = emptyList(),
    val play: LivePlay? = null,
    /** The "Usulan" list (server 0.5.0; absent before: [LiveRoomFrames.suggestions] reads it item by item). */
    val suggestions: JsonArray? = null,
) {
    /** Everyone may play, pause, seek and skip. */
    val controlAll: Boolean get() = control == CONTROL_ALL

    /** Members in join order (the host's crown is drawn on [host]). */
    val ordered: List<LiveMember> get() = members.sortedWith(compareBy<LiveMember>({ it.joinedAt }, { it.id }))

    companion object {
        const val CONTROL_HOST = "host"
        const val CONTROL_ALL = "all"
    }
}

@Serializable
data class LiveChatUser(val id: String = "", val username: String? = null, val name: String = "", val role: String = "user", val avatar: String? = null) {
    val admin: Boolean get() = role == "admin"
}

@Serializable
data class LiveReply(val id: String = "", val username: String? = null, val text: String = "")

/** A chat message; [edited] = when its author last edited it (server ms, server 0.7.0), null when never. */
@Serializable
data class LiveMsg(
    val id: String,
    val at: Long = 0L,
    val user: LiveChatUser = LiveChatUser(),
    val text: String = "",
    val reply: LiveReply? = null,
    val invite: LiveInvite? = null,
    val edited: Long? = null,
)

@Serializable
data class LiveHostInfo(val username: String? = null, val name: String = "")

/** A public room of "Ruang aktif". */
@Serializable
data class LiveRoomListing(val id: String, val code: String = "", val name: String = "", val host: LiveHostInfo = LiveHostInfo(), val members: Int = 0, val song: LiveSong? = null)

/** A reported message for admins; [hidden] = hidden for everyone until an admin decides. */
@Serializable
data class LiveReport(val msg: LiveMsg, val count: Int = 0, val reasons: List<String> = emptyList(), val firstAt: Long = 0L, val ch: String? = null, val hidden: Boolean = false)

/** Every frame the server sends; [Unknown] for types this app does not know (ignored). */
sealed interface LiveFrame {
    /**
     * [chatEditMin]: how long a message can be edited (`limits.chat_edit_min`, server 0.7.0); null = no editing.
     * [limits]: the room limits of the welcome ([LiveLimits], 0.7.0 values where the server names none).
     */
    class Welcome(val time: Long, val me: SocialAccount.UserInfo?, val chatEditMin: Int? = null, val limits: LiveLimits = LiveLimits.DEFAULT) : LiveFrame

    class Pong(val client: Long, val server: Long) : LiveFrame

    class Ok(val nonce: String?) : LiveFrame

    class Error(val code: String, val nonce: String?, val message: String?, val retryMs: Long?) : LiveFrame

    class RoomState(val room: LiveRoomInfo) : LiveFrame

    class RoomMember(val joined: LiveMember?, val left: LiveMember?) : LiveFrame

    class Play(val play: LivePlay) : LiveFrame

    class Suggestion(val song: LiveSong, val by: String?) : LiveFrame

    data object Kicked : LiveFrame

    data object Ended : LiveFrame

    class ChatHistory(val channel: String, val msgs: List<LiveMsg>) : LiveFrame

    class ChatMsg(val channel: String, val msg: LiveMsg) : LiveFrame

    class ChatDeleted(val channel: String, val id: String) : LiveFrame

    /** `chat.edited` (server 0.7.0): the message [id] now reads [text]; [edited] = when (server ms, 0 when absent). */
    class ChatEdited(val channel: String, val id: String, val text: String, val edited: Long) : LiveFrame

    class Presence(val online: Int) : LiveFrame

    class Reports(val items: List<LiveReport>) : LiveFrame

    class Unknown(val type: String) : LiveFrame
}

/** Server frames from text. */
object LiveFrames {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        encodeDefaults = true
    }

    /** The frame in [text]; null when it is not a JSON object with a "t" (or a known type with broken fields). */
    fun parse(text: String): LiveFrame? {
        if (text.length > 512 * 1024) return null
        val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val t = o.str("t") ?: return null
        return runCatching {
            when (t) {
                "welcome" ->
                    LiveFrame.Welcome(
                        o.long("time") ?: 0L,
                        o["me"]?.let { e -> runCatching { json.decodeFromJsonElement(SocialAccount.UserInfo.serializer(), e) }.getOrNull() }?.takeIf { it.id.isNotBlank() },
                        chatEditMin = (o["limits"] as? JsonObject)?.long("chat_edit_min")?.takeIf { it in 1..10_080 }?.toInt(),
                        limits = LiveLimits.of(o["limits"] as? JsonObject),
                    )
                "pong" -> LiveFrame.Pong(o.long("c") ?: return null, o.long("s") ?: return null)
                "ok" -> LiveFrame.Ok(o.str("n"))
                "error" -> LiveFrame.Error(o.str("code") ?: "server", o.str("n"), o.str("message"), o.long("retry"))
                "room.state" -> LiveFrame.RoomState(json.decodeFromJsonElement(LiveRoomInfo.serializer(), o["room"] ?: return null).takeIf { it.id.isNotBlank() } ?: return null)
                "room.member" ->
                    LiveFrame.RoomMember(
                        o["joined"]?.let { json.decodeFromJsonElement(LiveMember.serializer(), it) },
                        o["left"]?.let { json.decodeFromJsonElement(LiveMember.serializer(), it) },
                    )
                "play.state" -> LiveFrame.Play(json.decodeFromJsonElement(LivePlay.serializer(), o))
                "room.suggestion" -> LiveFrame.Suggestion(json.decodeFromJsonElement(LiveSong.serializer(), o["song"] ?: return null), o.str("by"))
                "room.kicked" -> LiveFrame.Kicked
                "room.ended" -> LiveFrame.Ended
                "chat.history" -> LiveFrame.ChatHistory(o.str("ch") ?: return null, msgs(o["msgs"]))
                "chat.msg" -> LiveFrame.ChatMsg(o.str("ch") ?: return null, json.decodeFromJsonElement(LiveMsg.serializer(), o["msg"] ?: return null))
                "chat.deleted" -> LiveFrame.ChatDeleted(o.str("ch") ?: return null, o.str("id") ?: return null)
                "chat.edited" -> LiveFrame.ChatEdited(o.str("ch") ?: return null, o.str("id") ?: return null, o.str("text") ?: return null, o.long("edited")?.coerceAtLeast(0L) ?: 0L)
                "presence" -> LiveFrame.Presence((o.long("online") ?: 0L).toInt().coerceAtLeast(0))
                "mod.reports" -> LiveFrame.Reports((o["items"] as? JsonArray).orEmpty().mapNotNull { e -> runCatching { json.decodeFromJsonElement(LiveReport.serializer(), e) }.getOrNull() })
                else -> LiveFrame.Unknown(t)
            }
        }.getOrNull()
    }

    /** The public rooms of `GET /v1/rooms` (`{"rooms":[...]}`). */
    fun rooms(text: String?): List<LiveRoomListing>? {
        val o = text?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return null
        val arr = o["rooms"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { e -> runCatching { json.decodeFromJsonElement(LiveRoomListing.serializer(), e) }.getOrNull()?.takeIf { it.id.isNotBlank() } }
    }

    /** Messages one by one: a broken one is dropped, the others stay. */
    private fun msgs(e: JsonElement?): List<LiveMsg> =
        (e as? JsonArray).orEmpty().mapNotNull { m -> runCatching { json.decodeFromJsonElement(LiveMsg.serializer(), m) }.getOrNull()?.takeIf { it.id.isNotBlank() } }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    internal fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.toLong()
}

/**
 * The room limits a server names in its welcome (`limits`, DENGAR-BERSAMA.md section 2; contract b57 3.1). Keys a server
 * leaves out keep the values of server 0.7.0: 20 songs in the room's queue, frames up to 8 KB, one request per 5 s and
 * 30 waiting per room. [suggestPerUser] (server 0.7.1) null = the server does not count a member's waiting requests, and
 * the app still keeps each member to [APP_PER_USER] by itself ([perUser]). Numbers out of a sane range count as absent.
 * Pure, tested.
 */
data class LiveLimits(
    val queueMax: Int = DEFAULT_QUEUE_MAX,
    val frameBytes: Int = DEFAULT_FRAME_BYTES,
    val suggestEveryMs: Long = DEFAULT_SUGGEST_EVERY_MS,
    val suggestPerUser: Int? = null,
    val suggestionsMax: Int = DEFAULT_SUGGESTIONS_MAX,
) {
    /** How many requests one member may have waiting: the server's number, else the app's own. */
    val perUser: Int get() = suggestPerUser ?: APP_PER_USER

    /** The largest frame the app builds: a margin under the server's read limit (7,800 bytes for 8 KB). */
    val sendBytes: Int get() = frameBytes - FRAME_MARGIN

    /** The connection refuses to send a frame above this (8,000 bytes for 8 KB). */
    val refuseBytes: Int get() = frameBytes - SEND_MARGIN

    companion object {
        const val DEFAULT_QUEUE_MAX = 20
        const val DEFAULT_FRAME_BYTES = 8_192
        const val DEFAULT_SUGGEST_EVERY_MS = 5_000L
        const val DEFAULT_SUGGESTIONS_MAX = 30

        /** The app's own cap on a member's waiting requests (the owner, round b57: "max 5 request per user"). */
        const val APP_PER_USER = 5
        private const val FRAME_MARGIN = 392
        private const val SEND_MARGIN = 192

        val DEFAULT = LiveLimits()

        /** The welcome's `limits` object (null or broken values: the defaults). */
        fun of(o: JsonObject?): LiveLimits {
            if (o == null) return DEFAULT
            fun num(k: String, range: LongRange): Long? = with(LiveFrames) { o.long(k) }?.takeIf { it in range }
            return LiveLimits(
                queueMax = num("queueMax", 1L..100L)?.toInt() ?: DEFAULT_QUEUE_MAX,
                frameBytes = num("frameBytes", 4_096L..1_048_576L)?.toInt() ?: DEFAULT_FRAME_BYTES,
                suggestEveryMs = num("suggestEveryMs", 0L..120_000L) ?: DEFAULT_SUGGEST_EVERY_MS,
                suggestPerUser = num("suggestPerUser", 1L..100L)?.toInt(),
                suggestionsMax = num("suggestionsMax", 1L..500L)?.toInt() ?: DEFAULT_SUGGESTIONS_MAX,
            )
        }
    }
}

/** Client frames. Every builder gives the frame's text; [n] is the nonce the server echoes in its `ok` / `error`. */
object LiveOut {
    /** The largest frame for a server of 0.7.0 (8 KB read limit); a later server's welcome may allow more ([LiveLimits.sendBytes]). */
    const val MAX_BYTES = 7_800

    private fun frame(t: String, n: String? = null, block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): String =
        buildJsonObject {
            put("t", t)
            block()
            if (n != null) put("n", n.take(32))
        }.toString()

    fun ping(clientMs: Long) = frame("ping") { put("c", clientMs) }

    fun roomCreate(name: String, listed: Boolean, controlAll: Boolean, suggest: Boolean, n: String?) =
        frame("room.create", n) {
            put("name", name)
            put("public", listed)
            put("control", if (controlAll) LiveRoomInfo.CONTROL_ALL else LiveRoomInfo.CONTROL_HOST)
            put("suggest", suggest)
        }

    fun roomJoin(code: String, n: String?) = frame("room.join", n) { put("code", code) }

    /** A returning member (after a reconnect, within the 120 s grace): joined by the room's id, the code may have changed. */
    fun roomRejoin(id: String, n: String?) = frame("room.join", n) { put("id", id) }

    fun roomLeave(n: String?) = frame("room.leave", n)

    fun roomSettings(name: String? = null, listed: Boolean? = null, controlAll: Boolean? = null, suggest: Boolean? = null, n: String? = null) =
        frame("room.settings", n) {
            name?.let { put("name", it) }
            listed?.let { put("public", it) }
            controlAll?.let { put("control", if (it) LiveRoomInfo.CONTROL_ALL else LiveRoomInfo.CONTROL_HOST) }
            suggest?.let { put("suggest", it) }
        }

    fun roomKick(user: String, n: String?) = frame("room.kick", n) { put("user", user) }

    fun roomEnd(n: String?) = frame("room.end", n)

    fun roomCode(n: String?) = frame("room.code", n)

    fun suggest(song: LiveSong, n: String?) = frame("room.suggest", n) { put("song", songJson(song)) }

    /**
     * The controller's playback ([pos] in ms) with up to [maxQueue] next songs (the welcome's `queueMax`: 20 on server
     * 0.7.0, 50 on 0.7.1); songs are left off the end of [queue] until the frame fits in [maxBytes] (the welcome's
     * `frameBytes` less a margin). No [song] (one others cannot play, e.g. a file on the phone) = stopped: the server takes
     * a missing song only while not playing.
     */
    fun play(song: LiveSong?, pos: Long, playing: Boolean, queue: List<LiveSong>, maxQueue: Int = LiveLimits.DEFAULT_QUEUE_MAX, maxBytes: Int = MAX_BYTES): String {
        val next = queue.filter { validId(it.id) }.take(maxQueue.coerceAtLeast(0))
        fun build(count: Int): String =
            frame("play.state") {
                if (song != null) put("song", songJson(song)) else put("song", kotlinx.serialization.json.JsonNull)
                put("pos", pos.coerceAtLeast(0L))
                put("playing", playing && song != null)
                put("queue", buildJsonArray { for (i in 0 until count) add(songJson(next[i])) })
            }
        val full = build(next.size)
        if (bytes(full) <= maxBytes || next.isEmpty()) return full
        // as many songs as fit: the frame without songs, then each song's text and a comma between two
        var size = bytes(build(0))
        var count = 0
        while (count < next.size) {
            val add = bytes(songJson(next[count]).toString()) + if (count > 0) 1 else 0
            if (size + add > maxBytes) break
            size += add
            count++
        }
        return build(count)
    }

    private fun bytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    fun chatSub(ch: String) = frame("chat.sub") { put("ch", ch) }

    fun chatUnsub(ch: String) = frame("chat.unsub") { put("ch", ch) }

    fun chatSend(ch: String, text: String, reply: String?, n: String?) =
        frame("chat.send", n) {
            put("ch", ch)
            put("text", text)
            reply?.let { put("reply", it) }
        }

    /** Edits the user's own message [id] in [ch] (server 0.7.0, b56 contract 3.2); [text] already [ChatText.clean]ed. */
    fun chatEdit(ch: String, id: String, text: String, n: String?) =
        frame("chat.edit", n) {
            put("ch", ch)
            put("id", id)
            put("text", text)
        }

    fun chatReport(id: String, reason: String, n: String?) =
        frame("chat.report", n) {
            put("id", id)
            put("reason", reason)
        }

    fun userBlock(user: String, n: String?) = frame("user.block", n) { put("user", user) }

    fun modDelete(id: String, n: String?) = frame("mod.delete", n) { put("id", id) }

    fun modBan(user: String, minutes: Int, reason: String, n: String?) =
        frame("mod.ban", n) {
            put("user", user)
            put("minutes", minutes)
            put("reason", reason)
        }

    fun modMute(user: String, minutes: Int, n: String?) =
        frame("mod.mute", n) {
            put("user", user)
            put("minutes", minutes)
        }

    fun modReports(n: String?) = frame("mod.reports", n)

    fun modClear(id: String, n: String?) = frame("mod.clear", n) { put("id", id) }

    /** Admins: removes someone's profile photo (server 0.5.0, DENGAR-BERSAMA-2.md 2.1). */
    fun modAvatar(user: String, n: String?) = frame("mod.avatar", n) { put("user", user) }

    private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")

    /** A song id the server takes (YouTube ids; never "local:..." files of the phone). */
    fun validId(id: String): Boolean = ID.matches(id)

    /**
     * A song as the server takes it: a valid [id] (else null), a title (the id when there is none, at most 200
     * characters), at most three artists of 100, an https cover of at most 500 characters (else none), a length of 1 s
     * to 24 h (else none).
     */
    fun song(id: String, title: String, artists: List<String>, thumb: String?, durSec: Int?): LiveSong? {
        if (!validId(id)) return null
        return LiveSong(
            id = id,
            title = title.trim().ifEmpty { id }.take(200),
            artists = artists.map { it.trim().take(100) }.filter { it.isNotEmpty() }.take(3),
            thumb = thumb?.takeIf { it.startsWith("https://") && it.length <= 500 },
            dur = durSec?.takeIf { it in 1..86_400 },
        )
    }

    private fun songJson(s: LiveSong): JsonObject =
        buildJsonObject {
            put("id", s.id)
            put("title", s.title)
            put("artists", buildJsonArray { s.artists.forEach { add(JsonPrimitive(it)) } })
            if (s.thumb != null) put("thumb", s.thumb) else put("thumb", kotlinx.serialization.json.JsonNull)
            if (s.dur != null) put("dur", s.dur) else put("dur", kotlinx.serialization.json.JsonNull)
        }
}

// ---------------------------------------------------------------- room frames of server 0.5.0 (DENGAR-BERSAMA-2.md 2.4)

/** Who suggested a song. */
@Serializable
data class LiveSuggestionBy(val id: String = "", val username: String? = null, val name: String = "", val avatar: String? = null)

/**
 * One song waiting in the room's "Usulan" list. [id] is the server's ("s_..."); a suggestion that came the old way
 * (server 0.4.0 sends `room.suggestion` to the host only) has a local id from [LiveRoomFrames.LOCAL_PREFIX].
 */
@Serializable
data class LiveSuggestion(val id: String, val song: LiveSong, val by: LiveSuggestionBy = LiveSuggestionBy(), val at: Long = 0L) {
    /** Kept only on this phone (an old server): taking or declining it sends nothing. */
    val local: Boolean get() = id.startsWith(LiveRoomFrames.LOCAL_PREFIX)
}

/** `room.suggestions`: the whole list, to every member, after every change. */
class LiveSuggestionsFrame(val items: List<LiveSuggestion>) : LiveFrame

/** `room.suggestion.result`: the host took ([accepted]) or declined the user's suggestion [id]. */
class LiveSuggestionResultFrame(val id: String, val accepted: Boolean) : LiveFrame

/**
 * The room frames added with server 0.5.0, read before [LiveFrames.parse] (which does not know them). Only frames whose
 * text names them are parsed here, so every other frame costs one string search. Pure, tested.
 */
object LiveRoomFrames {
    const val LOCAL_PREFIX = "local:"

    fun parse(text: String): LiveFrame? {
        if (!text.contains("room.suggestion")) return null
        if (text.length > 512 * 1024) return null
        val o = runCatching { LiveFrames.json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val t = (o["t"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return when (t) {
            "room.suggestions" -> LiveSuggestionsFrame(suggestions(o["items"] as? JsonArray) ?: emptyList())
            "room.suggestion.result" -> {
                val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                val accepted = (o["accepted"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull() ?: return null
                LiveSuggestionResultFrame(id, accepted)
            }
            else -> null
        }
    }

    /** The list one by one: a broken item is dropped, the others stay. Null when there is no list (an old server). */
    fun suggestions(arr: JsonArray?): List<LiveSuggestion>? =
        arr?.mapNotNull { e -> runCatching { LiveFrames.json.decodeFromJsonElement(LiveSuggestion.serializer(), e) }.getOrNull()?.takeIf { it.id.isNotBlank() && it.song.id.isNotBlank() } }

    /** `room.suggestion.done` (host, or anyone when everyone may control): [accepted] = taken into the queue. */
    fun done(id: String, accepted: Boolean, n: String?): String =
        buildJsonObject {
            put("t", "room.suggestion.done")
            put("id", id)
            put("accepted", accepted)
            if (n != null) put("n", n.take(32))
        }.toString()
}
