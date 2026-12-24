package com.auvalys.music.feature.update

/** A manifest for tests; every field can be overridden. */
internal fun manifest(
    code: Long = 549,
    name: String = "5.0.0-beta.49",
    size: Long = 1000,
    sha256: String = "a".repeat(64),
    notes: String = "",
    min: Long = 0,
    at: Long = 1764495234000,
    url: String = "https://srv.auvalys.id/v1/update/apk/com.auvalys.music.preview/$code",
) = UpdateManifest(code, name, size, sha256, notes, min, at, url)

internal const val BASE = "https://srv.auvalys.id"
internal const val PKG = "com.auvalys.music.preview"

/** The JSON the server sends for a manifest (all fields), with overrides as raw JSON values. */
internal fun manifestJson(
    code: String = "549",
    name: String = "\"5.0.0-beta.49\"",
    size: String = "62107932",
    sha256: String = "\"" + "ab".repeat(32) + "\"",
    notes: String = "\"Perbaikan dan hal baru.\\nLagu lebih mulus.\"",
    min: String = "0",
    at: String = "1764495234000",
    url: String = "\"$BASE/v1/update/apk/$PKG/549\"",
): String = """{"code":$code,"name":$name,"size":$size,"sha256":$sha256,"notes":$notes,"min":$min,"at":$at,"url":$url}"""
