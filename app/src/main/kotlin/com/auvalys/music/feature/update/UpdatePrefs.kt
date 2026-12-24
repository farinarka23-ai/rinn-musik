package com.auvalys.music.feature.update

import com.auvalys.music.core.settings.Pref

/** The settings of the in-app updater. Key names are permanent. */
object UpdatePrefs {
    /** "Beri tahu saat ada pembaruan" (About > Pembaruan, default on): the background check and its notification. */
    val Notify = Pref.bool("update_notify", true)

    /** The newest version code the user was told about (alert or notification); the notification is not repeated for it. This phone only. */
    val NotifiedCode = Pref.long("update_notified_code", 0L)
}
