package com.auvalys.music.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

/** The level policy of spec 4.12 and the rule of 4.12.1: nothing playback does is an input of the material. */
class GlassPolicyTest {
    private fun material(
        glassStyle: Boolean = true,
        sdk: Int = 35,
        blurOn: Boolean = true,
        lensOn: Boolean = true,
        lowRam: Boolean = false,
        powerSave: Boolean = false,
        animationsOff: Boolean = false,
        visible: Boolean = true,
        lensFailed: Boolean = false,
    ) = GlassPolicy.material(glassStyle, sdk, blurOn, lensOn, lowRam, powerSave, animationsOff, visible, lensFailed)

    @Test
    fun datarIsFlatWhateverElse() {
        assertEquals(GlassMaterial.FLAT, material(glassStyle = false))
        assertEquals(GlassMaterial.FLAT, material(glassStyle = false, sdk = 28, blurOn = false))
    }

    @Test
    fun noRecordingIsFrost() {
        assertEquals("Android 11", GlassMaterial.FROST, material(sdk = 30))
        assertEquals("Android 8", GlassMaterial.FROST, material(sdk = 26))
        assertEquals("blur setting off", GlassMaterial.FROST, material(blurOn = false))
    }

    @Test
    fun android12IsBlurNeverLens() {
        assertEquals(GlassMaterial.BLUR, material(sdk = 31))
        assertEquals(GlassMaterial.BLUR, material(sdk = 32))
    }

    @Test
    fun android13WithEverythingOnIsLens() {
        assertEquals(GlassMaterial.LENS, material(sdk = 33))
        assertEquals(GlassMaterial.LENS, material(sdk = 35))
    }

    @Test
    fun eachReasonToReduceGivesBlur() {
        assertEquals("lens setting off", GlassMaterial.BLUR, material(lensOn = false))
        assertEquals("low RAM", GlassMaterial.BLUR, material(lowRam = true))
        assertEquals("battery saver", GlassMaterial.BLUR, material(powerSave = true))
        assertEquals("animations off", GlassMaterial.BLUR, material(animationsOff = true))
        assertEquals("app hidden", GlassMaterial.BLUR, material(visible = false))
        assertEquals("a lens that failed once", GlassMaterial.BLUR, material(lensFailed = true))
    }

    /** Every combination of the inputs against the table of 4.12, written out once more from the spec. */
    @Test
    fun everyCombinationFollowsTheSpecTable() {
        val bools = listOf(false, true)
        for (style in bools) for (sdk in listOf(26, 30, 31, 32, 33, 35)) for (blur in bools) for (lens in bools) for (low in bools) for (save in bools) for (anim in bools) for (vis in bools) for (failed in bools) {
            val expected =
                when {
                    !style -> GlassMaterial.FLAT
                    sdk < 31 || !blur -> GlassMaterial.FROST
                    sdk < 33 || !lens || low || save || anim || !vis || failed -> GlassMaterial.BLUR
                    else -> GlassMaterial.LENS
                }
            assertEquals(
                "style=$style sdk=$sdk blur=$blur lens=$lens low=$low save=$save anim=$anim visible=$vis failed=$failed",
                expected,
                material(style, sdk, blur, lens, low, save, anim, vis, failed),
            )
        }
    }

    /** Asking again with the same inputs (what a playback tick would do) never gives another answer. */
    @Test
    fun theSameInputsGiveTheSameMaterial() {
        val first = material()
        repeat(1_000) { assertEquals(first, material()) }
    }
}
