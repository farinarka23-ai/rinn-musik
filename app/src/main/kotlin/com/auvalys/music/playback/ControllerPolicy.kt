package com.auvalys.music.playback

/**
 * Who may use the custom commands of the playback service (security audit SEC-02). The service is exported so that
 * Bluetooth headsets, car stereos, other apps' media controls and Android Auto can play, pause, skip and read the song that
 * plays. Its custom commands (like or unlike on the user's YouTube account, library, the system volume, queue changes,
 * sleep timer, radio) are for the app itself, its own media notification, and the car (Android Auto and Android
 * Automotive show the custom buttons). Any other controller gets the default player commands only.
 *
 * Pure: the service reads the facts from media3 and asks here.
 */
internal object ControllerPolicy {
    enum class Role {
        /** A controller of this app (same user id): the screens, the widgets, the lock screen. */
        OWN_APP,

        /** The controller of the app's own media notification (and the system media card it feeds). */
        MEDIA_NOTIFICATION,

        /** Android Auto (on the phone) or Android Automotive: they show the custom buttons. */
        CAR,

        /** Anything else: a Bluetooth headset, another app's controls, a stranger. */
        OTHER,
    }

    fun roleOf(sameUid: Boolean, mediaNotification: Boolean, automotive: Boolean, autoCompanion: Boolean): Role =
        when {
            sameUid -> Role.OWN_APP
            mediaNotification -> Role.MEDIA_NOTIFICATION
            automotive || autoCompanion -> Role.CAR
            else -> Role.OTHER
        }

    /** The custom commands and the custom buttons. */
    fun allowsCustomCommands(role: Role): Boolean = role != Role.OTHER
}
