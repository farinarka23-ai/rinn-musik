package com.auvalys.music.playback

/** Auvalys API quality tiers (b59): above YouTube's Tinggi. */
enum class HifiQuality {
    /** MP3 320 kbps */
    VERY_HIGH,

    /** FLAC 16-bit */
    LOSSLESS,

    /** FLAC 24-bit, up to 192 kHz */
    HIRES;

    fun queryParam(): String =
        when (this) {
            VERY_HIGH -> "very_high"
            LOSSLESS -> "lossless"
            HIRES -> "hires"
        }

    /**
     * The format number of this tier. Negative so it can never collide with a YouTube itag: the player cache marks its
     * bytes with it, so bytes of one tier are never mistaken for another tier's or for YouTube's.
     */
    val itag: Int
        get() =
            when (this) {
                VERY_HIGH -> -101
                LOSSLESS -> -102
                HIRES -> -103
            }

    val mimeType: String
        get() = if (this == VERY_HIGH) "audio/mpeg" else "audio/flac"

    /** Nominal bits per second; the real rate of a playing file is measured instead where it is known. */
    val bitrate: Int
        get() =
            when (this) {
                VERY_HIGH -> 320_000
                LOSSLESS -> 1_411_200
                HIRES -> 4_608_000
            }

    /** Nominal sample rate; the decoder's own value wins when it reports one. */
    val sampleRate: Int
        get() = if (this == HIRES) 192_000 else 44_100

    /** Nominal bits per sample for the two lossless tiers, else null (a lossy codec has none). */
    val bitDepth: Int?
        get() =
            when (this) {
                VERY_HIGH -> null
                LOSSLESS -> 16
                HIRES -> 24
            }

    /** What the player cache adds to a song's key, so this tier's bytes get their own entry. */
    val cacheVariant: String
        get() = queryParam()

    companion object {
        /** The tier a stored format number stands for, or null when the number is not one of ours. */
        fun fromItag(itag: Int): HifiQuality? = entries.firstOrNull { it.itag == itag }
    }
}
