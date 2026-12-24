package com.auvalys.music.feature.profile

import com.auvalys.music.core.settings.Pref

/** Settings of the profile (DENGAR-BERSAMA-2.md 3.1). */
internal object ProfilePrefs {
    /** "Tampilkan statistik di profil": others see the streak, the minutes and the top songs and artists. */
    val ShareStats = Pref.bool("profile_share_stats", true)
}
