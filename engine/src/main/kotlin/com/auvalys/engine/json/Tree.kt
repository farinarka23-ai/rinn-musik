package com.auvalys.engine.json

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/*
 * YouTube answers with deep trees of "renderers" whose shape shifts often. Instead of mirroring them in classes, the
 * parsers walk the tree with these few null-safe helpers, so a missing branch gives null instead of an exception.
 */

/** Follows [path]: a String steps into an object key, an Int into an array index. */
internal fun JsonElement?.at(vararg path: Any): JsonElement? {
    var node: JsonElement? = this
    for (step in path) {
        node =
            when (step) {
                is String -> (node as? JsonObject)?.get(step)
                is Int -> (node as? JsonArray)?.getOrNull(step)
                else -> null
            } ?: return null
    }
    return node
}

internal fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

internal fun JsonElement?.items(): List<JsonElement> = (this as? JsonArray) ?: emptyList()

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonElement?.num(): Long? = (this as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }

internal fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

/** Text of a YouTube text object: `simpleText`, the joined `runs`, or a plain `content` string. */
internal fun JsonElement?.text(): String? {
    val o = this as? JsonObject ?: return null
    o["simpleText"].str()?.let { return it }
    val runs = o["runs"] as? JsonArray
    if (runs != null) return runs.joinToString("") { it.at("text").str().orEmpty() }.takeIf { it.isNotEmpty() }
    return o["content"].str()
}

/** The `runs` of a text object as objects. */
internal fun JsonElement?.runs(): List<JsonObject> = at("runs").items().mapNotNull { it as? JsonObject }

/** First value stored under [key] anywhere below this node, depth first. */
internal fun JsonElement?.findFirst(key: String): JsonElement? {
    when (this) {
        is JsonObject -> {
            this[key]?.let { return it }
            for (v in values) v.findFirst(key)?.let { return it }
        }
        is JsonArray -> for (v in this) v.findFirst(key)?.let { return it }
        else -> {}
    }
    return null
}

/** Every value stored under [key] below this node, in document order; does not look inside a match. */
internal fun JsonElement?.findAll(key: String): List<JsonElement> {
    val out = ArrayList<JsonElement>()
    fun visit(node: JsonElement?) {
        when (node) {
            is JsonObject ->
                for ((k, v) in node) {
                    if (k == key) out += v else visit(v)
                }
            is JsonArray -> node.forEach(::visit)
            else -> {}
        }
    }
    visit(this)
    return out
}
