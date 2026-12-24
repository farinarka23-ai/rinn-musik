package com.auvalys.music.feature.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which quick share buttons show, with and without WhatsApp, WhatsApp Business and Instagram installed. */
class ShareTargetsTest {
    private fun plan(vararg installed: String, save: Boolean = true) = ShareTargets.plan({ it in installed }, save)

    private fun kinds(targets: List<ShareTarget>) = targets.map { it.kind }

    @Test
    fun withWhatsAppTheStatusButtonSendsToIt() {
        val t = plan(ShareTargets.WHATSAPP)
        assertEquals(listOf(ShareTargetKind.WHATSAPP_STATUS, ShareTargetKind.OTHER, ShareTargetKind.SAVE), kinds(t))
        assertEquals(ShareTargets.WHATSAPP, t[0].packageName)
    }

    @Test
    fun withoutWhatsAppTheStatusButtonStaysAndFallsBackToTheShareSheet() {
        val t = plan()
        assertEquals(listOf(ShareTargetKind.WHATSAPP_STATUS, ShareTargetKind.OTHER, ShareTargetKind.SAVE), kinds(t))
        assertNull(t[0].packageName)
    }

    @Test
    fun onlyWhatsAppBusinessTakesTheStatusButton() {
        val t = plan(ShareTargets.WHATSAPP_BUSINESS)
        assertEquals(listOf(ShareTargetKind.WHATSAPP_STATUS, ShareTargetKind.OTHER, ShareTargetKind.SAVE), kinds(t))
        assertEquals(ShareTargets.WHATSAPP_BUSINESS, t[0].packageName)
    }

    @Test
    fun bothWhatsAppsGetABusinessButtonToo() {
        val t = plan(ShareTargets.WHATSAPP, ShareTargets.WHATSAPP_BUSINESS)
        assertEquals(listOf(ShareTargetKind.WHATSAPP_STATUS, ShareTargetKind.WHATSAPP_BUSINESS_STATUS, ShareTargetKind.OTHER, ShareTargetKind.SAVE), kinds(t))
        assertEquals(ShareTargets.WHATSAPP, t[0].packageName)
        assertEquals(ShareTargets.WHATSAPP_BUSINESS, t[1].packageName)
    }

    @Test
    fun instagramShowsOnlyWhenInstalled() {
        val t = plan(ShareTargets.WHATSAPP, ShareTargets.INSTAGRAM)
        assertEquals(listOf(ShareTargetKind.WHATSAPP_STATUS, ShareTargetKind.INSTAGRAM_STORY, ShareTargetKind.OTHER, ShareTargetKind.SAVE), kinds(t))
        assertEquals(ShareTargets.INSTAGRAM, t[1].packageName)
    }

    @Test
    fun thePictureShareHasNoSaveButton() {
        assertEquals(listOf(ShareTargetKind.WHATSAPP_STATUS, ShareTargetKind.OTHER), kinds(plan(save = false)))
    }
}
