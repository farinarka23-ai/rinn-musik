package com.auvalys.music.feature.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** What the phone and the PC say to each other. Every message is a JSON object with a "type". */
object SyncProtocol {
    const val VERSION = 1

    fun hello(device: String, appVersion: String): String =
        buildJsonObject {
            put("type", "hello")
            put("version", VERSION)
            put("device", device.take(60))
            // wire name shared with the PC app: it still expects "Auralys" here until it is renamed
            put("app", "Auralys")
            put("appVersion", appVersion)
            put("platform", "android")
        }.toString()

    fun snapshot(snapshot: SyncSnapshot): String =
        buildJsonObject {
            put("type", "snapshot")
            put("version", VERSION)
            put("snapshot", SnapshotJson.write(snapshot))
        }.toString()

    fun done(summary: MergeSummary): String =
        buildJsonObject {
            put("type", "done")
            putJsonObject("summary") {
                put("songsAdded", summary.songsAdded)
                put("likedAdded", summary.likedAdded)
                put("playlistsCreated", summary.playlistsCreated)
                put("playlistsExtended", summary.playlistsExtended)
                put("playlistSongsAdded", summary.playlistSongsAdded)
                put("savedAdded", summary.savedAdded)
                put("savedSkipped", summary.savedSkipped)
                put("eventsAdded", summary.eventsAdded)
                put("searchesAdded", summary.searchesAdded)
            }
        }.toString()

    /** Tells the PC the phone stopped (e.g. a phone-side error); best effort. */
    fun error(message: String): String =
        buildJsonObject {
            put("type", "error")
            put("message", message.take(200))
        }.toString()

    private val json = Json { ignoreUnknownKeys = true }

    /** Parses one message from the PC. */
    fun parse(text: String): PcMessage {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return PcMessage.Unknown(null)
        val type =
            root.text("type", "t", "kind", "msg", "op", "message_type")
                ?.lowercase()
                ?.replace('-', '_')
                ?.replace(" ", "")
        return when (type) {
            "hello_ok", "hellook", "hello_reply", "hello", "welcome", "ok" -> {
                val version = root.number("version", "v")?.toInt()
                PcMessage.HelloOk(root.text("name", "pcName", "pc", "deviceName", "device", "computer", "host"), version)
            }
            "error", "err", "failure", "fail" -> {
                val message = root.text("message", "reason", "error", "detail", "text")
                val code = root.text("code", "errorCode")
                PcMessage.Error(message, code)
            }
            "snapshot", "data", "merge" -> {
                val body = (root.firstOf("snapshot", "data", "payload") as? JsonObject) ?: root
                PcMessage.Snapshot(SnapshotJson.read(body))
            }
            "declined", "decline", "cancel", "cancelled", "canceled", "rejected", "reject" -> PcMessage.Declined
            "done", "finished", "bye", "ack" -> PcMessage.Done
            else -> PcMessage.Unknown(type)
        }
    }
}

sealed interface PcMessage {
    /** [name] is the PC's name, [version] the protocol version it speaks when it says so. */
    class HelloOk(val name: String?, val version: Int?) : PcMessage

    class Error(val message: String?, val code: String?) : PcMessage {
        val isVersion: Boolean
            get() = listOfNotNull(message, code).any { it.contains("version", ignoreCase = true) }
    }

    class Snapshot(val snapshot: SyncSnapshot) : PcMessage

    data object Declined : PcMessage

    data object Done : PcMessage

    class Unknown(val type: String?) : PcMessage
}

/** What the merge on the phone changed. */
data class MergeSummary(
    val songsAdded: Int = 0,
    val likedAdded: Int = 0,
    val playlistsCreated: Int = 0,
    val playlistsExtended: Int = 0,
    val playlistSongsAdded: Int = 0,
    val savedAdded: Int = 0,
    val savedSkipped: Int = 0,
    val eventsAdded: Int = 0,
    val searchesAdded: Int = 0,
    /** References to songs the PC did not describe. */
    val missingInfo: Int = 0,
) {
    val nothingNew: Boolean
        get() =
            songsAdded == 0 && likedAdded == 0 && playlistsCreated == 0 && playlistsExtended == 0 && playlistSongsAdded == 0 &&
                savedAdded == 0 && savedSkipped == 0 && eventsAdded == 0 && searchesAdded == 0 && missingInfo == 0
}
