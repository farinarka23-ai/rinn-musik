package com.auvalys.music.feature.temu

import com.auvalys.engine.temu.TasteJson
import com.auvalys.engine.temu.TasteSnapshot
import com.auvalys.engine.temu.TemuMember
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * A member as the server sends it; [tasteAt] null = no taste uploaded yet. [avatar] is the member's profile photo link
 * (server 0.5.1 on), null without a photo; cached files written before it read with null.
 */
@Serializable
data class TemuMemberInfo(val id: String, val name: String = "", val joinedAt: Long = 0L, val tasteAt: Long? = null, val avatar: String? = null)

/** A Titik Temu (`Temu` of TITIK-TEMU.md section 3). */
@Serializable
data class TemuInfo(
    val id: String,
    val code: String = "",
    val createdAt: Long = 0L,
    val createdBy: String = "",
    val members: List<TemuMemberInfo> = emptyList(),
) {
    /** Members in join order (the creator first), the same order on every phone: names, colours and dots use it. */
    val ordered: List<TemuMemberInfo> get() = members.sortedWith(compareBy<TemuMemberInfo>({ it.joinedAt }, { it.id }))
}

/** `TemuFull`: the Titik Temu and the snapshots of the members that uploaded one. */
class TemuFull(val info: TemuInfo, val tastes: Map<String, TasteSnapshot>) {
    /** The engine's members (taste null = not arrived yet), in join order. */
    fun members(): List<TemuMember> = info.ordered.map { TemuMember(it.id, it.name, tastes[it.id]) }
}

/** The answer of `GET /v1/invites/{code}` (the join confirm sheet). */
@Serializable
data class TemuInvite(val temuId: String, val inviter: String = "", val members: Int = 0, val full: Boolean = false)

/** What the list cards need of a Titik Temu that was fully read once: its match and when that was computed. */
@Serializable
data class TemuSummary(val key: String, val match: Int? = null)

/** Server objects to and from JSON (unknown fields are ignored, as the contract says). Pure, tested on the JVM. */
object TemuJson {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    @Serializable
    private class ListBody(val temu: List<TemuInfo> = emptyList())

    private val idPattern = Regex("^[A-Za-z0-9_-]{1,64}$")

    /** True for an id that may name a cache file (ids are "t_" + base62; anything else is refused). */
    fun safeId(id: String): Boolean = idPattern.matches(id)

    fun info(text: String?): TemuInfo? = decode(text) { json.decodeFromString(TemuInfo.serializer(), it) }?.takeIf { it.id.isNotBlank() }?.cleaned()

    /** The list of `GET /v1/temu` (`{"temu":[...]}`), newest first as the server sends it. */
    fun list(text: String?): List<TemuInfo>? = decode(text) { json.decodeFromString(ListBody.serializer(), it).temu }?.filter { it.id.isNotBlank() }?.map { it.cleaned() }

    fun writeList(items: List<TemuInfo>): String = json.encodeToString(ListBody.serializer(), ListBody(items))

    fun invite(text: String?): TemuInvite? = decode(text) { json.decodeFromString(TemuInvite.serializer(), it) }?.takeIf { it.temuId.isNotBlank() }

    /** A `TemuFull`; the tastes of members only, each read and tidied by the engine (a broken one counts as missing). */
    fun full(text: String?): TemuFull? {
        val obj = decode(text) { json.parseToJsonElement(it) as? JsonObject } ?: return null
        val info = runCatching { json.decodeFromJsonElement(TemuInfo.serializer(), obj) }.getOrNull()?.takeIf { it.id.isNotBlank() }?.cleaned() ?: return null
        val members = info.members.mapTo(HashSet()) { it.id }
        val raw = obj["tastes"] as? JsonObject
        val tastes = LinkedHashMap<String, TasteSnapshot>()
        if (raw != null) for ((id, e) in raw) if (id in members) TasteJson.readElement(e)?.let { tastes[id] = it }
        return TemuFull(info, tastes)
    }

    fun summaries(text: String?): Map<String, TemuSummary> =
        decode(text) { json.decodeFromString(MapSerializer(String.serializer(), TemuSummary.serializer()), it) }.orEmpty()

    fun writeSummaries(map: Map<String, TemuSummary>): String = json.encodeToString(MapSerializer(String.serializer(), TemuSummary.serializer()), map)

    /** Members and their taste times: when this changes, the match on the list card is out of date. */
    fun tasteKey(info: TemuInfo): String = info.members.sortedBy { it.id }.joinToString(";") { "${it.id}:${it.tasteAt ?: 0}" }

    /** The member list without empty ids, each member once (the server's data is not trusted blindly). */
    private fun TemuInfo.cleaned(): TemuInfo = copy(members = members.filter { it.id.isNotBlank() }.distinctBy { it.id }.map { it.copy(name = it.name.trim().take(60)) })

    private inline fun <T> decode(text: String?, block: (String) -> T): T? {
        if (text.isNullOrBlank()) return null
        return runCatching { block(text) }.getOrNull()
    }
}
