package com.auvalys.music.ui.player

/**
 * What a finger on the mini player means for the full player and for the glass of the bars (spec 6.8.1, 7A.6, 4.12.1),
 * as pure rules so they can be tested without a phone.
 *
 * The lens of the bars drops to the blur level only for a touch that is really about to move the player sheet. A touch
 * on one of the capsule's buttons (play or pause, like, next, the room pill) belongs to that button, and a swipe that
 * changes the song never opens the sheet: neither may change the look of the glass (before beta 53, every tap on play
 * or pause made both capsules go flat for 1.7 s: 1.5 s until the prepared player was released plus 200 ms of settling).
 */
internal object SheetTouch {
    /**
     * A finger that goes down on the capsule's own surface drops the lens only after it has rested this long without
     * the gesture being decided: a swipe crosses the touch slop sooner, a tap that opens the player drops it at once
     * through the sheet's own motion. Most taps last longer, so the first frames of the opening still start at the blur
     * level, as 7A.6 wants.
     */
    const val LENS_ARM_MS: Long = 60L

    /** The prepared (invisibly composed) full player is released again this long after a touch that opened nothing. */
    const val PREPARE_MS: Long = 1_500L

    /** The lens comes back this long after the sheet is back at rest collapsed. */
    const val SETTLE_MS: Long = 200L

    /**
     * Whether a finger-down belongs to the capsule itself and so may prepare the full player: false when a button
     * under the finger already took it ([downConsumed], the same flag that keeps the capsule's own press ripple away).
     */
    fun belongsToCapsule(downConsumed: Boolean): Boolean = !downConsumed

    /**
     * Whether a prepared player is given back when the touch turns out to be a horizontal swipe ([axis] 1: changes the
     * song) or ends without a tap; a vertical drag ([axis] 2) goes on to move the sheet and keeps it.
     */
    fun givesBackPrepare(prepared: Boolean, axis: Int): Boolean = prepared && axis != 2
}
