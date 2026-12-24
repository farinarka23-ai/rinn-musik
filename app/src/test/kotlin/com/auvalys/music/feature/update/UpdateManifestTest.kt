package com.auvalys.music.feature.update

import com.auvalys.music.core.seal.SealTestVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Reading the answer of `GET /v1/update/latest` (UPDATE-CRASH.md 2.1). */
class UpdateManifestTest {
    @get:Rule val vault = SealTestVault.rule()

    private fun parse(json: String) = UpdateManifestParser.parse(json, BASE, PKG)

    @Test
    fun aValidManifestIsRead() {
        val m = parse(manifestJson())!!
        assertEquals(549L, m.code)
        assertEquals("5.0.0-beta.49", m.name)
        assertEquals(62107932L, m.size)
        assertEquals("ab".repeat(32), m.sha256)
        assertEquals("Perbaikan dan hal baru.\nLagu lebih mulus.", m.notes)
        assertEquals(0L, m.min)
        assertEquals(1764495234000L, m.at)
        assertEquals("$BASE/v1/update/apk/$PKG/549", m.url)
    }

    @Test
    fun theServerAnswerWithOnlyRequiredFieldsIsRead() {
        val m = parse("""{"code":10,"name":"x","size":5,"sha256":"${"0".repeat(64)}"}""")!!
        assertEquals("", m.notes)
        assertEquals(0L, m.min)
        assertEquals(0L, m.at)
        assertEquals("$BASE/v1/update/apk/$PKG/10", m.url)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        assertNotNull(parse(manifestJson().dropLast(1) + ""","extra":{"a":[1,2]},"future":true}"""))
    }

    @Test
    fun missingRequiredFieldsMakeItUnusable() {
        val full = listOf("code", "name", "size", "sha256")
        for (field in full) {
            val json = manifestJson().replace("\"$field\":", "\"x$field\":")
            assertNull("without $field", parse(json))
        }
    }

    @Test
    fun badValuesAreRefused() {
        assertNull("code 0", parse(manifestJson(code = "0")))
        assertNull("code negative", parse(manifestJson(code = "-5")))
        assertNull("code huge", parse(manifestJson(code = "10000001")))
        assertNull("code as text", parse(manifestJson(code = "\"549\"")))
        assertNull("code fraction", parse(manifestJson(code = "549.5")))
        assertNull("size 0", parse(manifestJson(size = "0")))
        assertNull("size absurd", parse(manifestJson(size = "99999999999")))
        assertNull("size as text", parse(manifestJson(size = "\"5\"")))
        assertNull("name empty", parse(manifestJson(name = "\"  \"")))
        assertNull("name too long", parse(manifestJson(name = "\"" + "v".repeat(41) + "\"")))
        assertNotNull("name at the limit", parse(manifestJson(name = "\"" + "v".repeat(40) + "\"")))
        assertNull("min negative", parse(manifestJson(min = "-1")))
    }

    @Test
    fun theHashMustBe64HexCharacters() {
        assertNull("63 characters", parse(manifestJson(sha256 = "\"" + "a".repeat(63) + "\"")))
        assertNull("65 characters", parse(manifestJson(sha256 = "\"" + "a".repeat(65) + "\"")))
        assertNull("not hex", parse(manifestJson(sha256 = "\"" + "g".repeat(64) + "\"")))
        assertNull("empty", parse(manifestJson(sha256 = "\"\"")))
        assertNull("a number", parse(manifestJson(sha256 = "5")))
        assertEquals("upper case is kept as lower case", "ab".repeat(32), parse(manifestJson(sha256 = "\"" + "AB".repeat(32) + "\""))!!.sha256)
    }

    @Test
    fun notJsonOrNotAnObjectIsRefused() {
        assertNull(parse(""))
        assertNull(parse("not json"))
        assertNull(parse("[1,2,3]"))
        assertNull(parse("null"))
        assertNull(parse("\"text\""))
    }

    @Test
    fun hugeNotesAreCutToTheLimit() {
        val m = parse(manifestJson(notes = "\"" + "baris ".repeat(20_000) + "\""))!!
        assertTrue("at most 600 characters", m.notes.length <= UpdateManifestParser.MAX_NOTES)
        assertTrue("says it was cut", m.notes.endsWith("…"))
    }

    @Test
    fun notesKeepLinesAndLoseControlCharacters() {
        // JSON escapes: CR LF, a bell character, a lone CR, two line feeds
        val m = parse(manifestJson(notes = "\"a\\r\\nb\\u0007c\\rd\\n\\ne  \""))!!
        assertEquals("a\nbc\nd\n\ne", m.notes)
        assertEquals("notes of another type are empty", "", parse(manifestJson(notes = "42"))!!.notes)
    }

    @Test
    fun aCutNeverEndsInTheMiddleOfAnEmoji() {
        // 599 letters then a surrogate pair: the cut at 599 would split it
        val text = "a".repeat(598) + "🎵" + "tail"
        val cut = UpdateManifestParser.notes(text)
        assertTrue(cut.length <= UpdateManifestParser.MAX_NOTES)
        assertFalse("no lone high surrogate before the dots", Character.isHighSurrogate(cut[cut.length - 2]))
    }

    @Test
    fun anAddressOutsideTheServerIsNotTrusted() {
        val m = parse(manifestJson(url = "\"https://evil.example/app.apk\""))!!
        assertEquals("$BASE/v1/update/apk/$PKG/549", m.url)
        val other = parse(manifestJson(url = "\"$BASE/v1/update/apk/$PKG/1\""))!!
        assertEquals("another code in the address is replaced", "$BASE/v1/update/apk/$PKG/549", other.url)
    }

    @Test
    fun thePackageIdIsCheckedBeforeItGoesIntoAnAddress() {
        assertTrue(UpdateManifestParser.validPackage("com.auvalys.music"))
        assertTrue(UpdateManifestParser.validPackage("com.auvalys.music.preview"))
        for (bad in listOf("", "ab", "Com.Auvalys", "com/auvalys", "com.auvalys?x=1", "1com.auvalys", "com auvalys", "a".repeat(90))) {
            assertFalse("bad: $bad", UpdateManifestParser.validPackage(bad))
            assertNull(UpdateManifestParser.parse(manifestJson(), BASE, bad))
        }
    }
}
