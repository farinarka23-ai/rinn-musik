package com.auvalys.engine.net

/**
 * The browser-like user agents the engine sends (YouTube's web clients, Spotify and Apple Music pages, the lyrics
 * services that refuse unknown clients). The strings are not kept in the engine: the app puts a [source] in at start that
 * opens them from its sealed strings (docs/spec/SEAL.md in the app), so they are not readable text in the APK. Until a
 * [source] is set, and when it cannot open a name, [GENERIC] is used: a plain "Mozilla/5.0" that every web service
 * accepts as a browser and that says nothing about this app.
 *
 * Read at the moment of a request, never kept, so a source installed after an object was created still counts.
 */
object BrowserAgents {
    /** What is sent when a sealed user agent is not available. */
    const val GENERIC = "Mozilla/5.0"

    /** Desktop Chrome 140 on Windows (YouTube's web clients, the lyrics services). */
    const val CHROME_140 = "ua.chrome140"

    /** Desktop Chrome 142 on Windows (the Spotify and Apple Music pages). */
    const val CHROME_142 = "ua.chrome142"

    /** The names the engine asks for; the app's sealed strings must have each of them. */
    val NAMES: List<String> = listOf(CHROME_140, CHROME_142)

    /** Looks a name up; null = not available. Set once by the app. */
    @Volatile var source: (String) -> String? = { null }

    private fun of(name: String): String = source(name)?.takeIf { it.isNotBlank() } ?: GENERIC

    val chrome140: String get() = of(CHROME_140)

    val chrome142: String get() = of(CHROME_142)
}
