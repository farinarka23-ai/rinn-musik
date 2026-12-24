package com.auvalys.music.feature.appearance

import org.junit.Assert.assertEquals
import org.junit.Test

/** The slider style starts as iOS: a thin bar without a thumb that thickens while held (owner, 1 Dec 2026). */
class DefaultSliderTest {
    @Test
    fun theSliderStartsAsIos() {
        assertEquals(SliderStyle.IOS, LookPrefs.Slider.default)
    }
}
