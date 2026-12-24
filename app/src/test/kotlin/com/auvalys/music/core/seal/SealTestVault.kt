package com.auvalys.music.core.seal

import org.junit.rules.ExternalResource
import java.io.File

/**
 * The sealed strings for a JVM test (no phone, so no package manager): the real `app/seal/strings.txt` sealed with a
 * test key and put into [Sealed], and the closed vault of a copy that is not recognised. A test that touches code which
 * reads a sealed string adds `@get:Rule val vault = SealTestVault.rule()`.
 */
internal object SealTestVault {
    const val SALT = "00112233445566778899aabbccddeeff"

    /** The Google client id the test build "has" (the real one comes from a Gradle property). */
    const val GOOGLE_CLIENT = "test-client.apps.googleusercontent.com"

    val KEY: ByteArray = SealCodec.deriveKey(SALT, "a certificate of the tests".toByteArray())

    /** The file of the strings: the working directory of a unit test is the module's (`app/`). */
    fun file(): File =
        listOf("seal/strings.txt", "app/seal/strings.txt").map { File(it) }.firstOrNull { it.isFile }
            ?: error("app/seal/strings.txt not found from ${File(".").absoluteFile}")

    /** `name=value` lines as the build reads them: `#` lines and blank lines are skipped. */
    fun parse(text: String): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            check(eq > 0) { "malformed line: $line" }
            val name = line.substring(0, eq).trim()
            check(name !in out) { "duplicate name: $name" }
            out[name] = line.substring(eq + 1).trim()
        }
        return out
    }

    /** The plain strings of the file, plus the test Google client id the build would add from its property. */
    fun plain(): Map<String, String> = parse(file().readText(Charsets.UTF_8)).also { it[SealNames.GOOGLE_CLIENT] = GOOGLE_CLIENT }

    /** [plain] sealed under [key]: what `SealedBlobs.data` is for a real build. */
    fun blobs(key: ByteArray = KEY): Map<String, String> = plain().mapValues { (name, value) -> SealCodec.seal(key, name, value) }

    /** The vault is open (the APK is signed with the key the blobs were sealed with). */
    fun open() = Sealed.useForTest(blobs(), KEY)

    /** The vault is closed: the APK was re-signed, so its key opens nothing. */
    fun closed() = Sealed.useForTest(blobs(), null)

    fun reset() = Sealed.resetForTest()

    /** A rule that opens the vault before each test and puts the real one back after it. */
    fun rule(open: Boolean = true): ExternalResource =
        object : ExternalResource() {
            override fun before() = if (open) open() else closed()

            override fun after() = reset()
        }
}
