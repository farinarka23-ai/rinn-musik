package com.auvalys.music.feature.poster

import kotlinx.serialization.Serializable

/*
 * The poster document (FEATURES.md 22). Everything the user can change is in [PosterDoc]; it is immutable, so undo keeps
 * whole snapshots, and it is stored as JSON in the session folder so the editor survives the app being killed. All
 * positions are in poster pixels of the current shape (1080 x 1920 for 9:16).
 */

@Serializable
enum class PosterShape(val w: Int, val h: Int, val ratio: String) {
    R9x16(1080, 1920, "9:16"),
    R16x9(1920, 1080, "16:9"),
    R4x5(1080, 1350, "4:5"),
    R1x1(1080, 1080, "1:1"),
    R3x4(1080, 1440, "3:4"),
    R4x3(1440, 1080, "4:3"),
    R2x3(1080, 1620, "2:3"),
    R3x2(1620, 1080, "3:2");

    val aspect: Float get() = w.toFloat() / h

    /** Height of the band at the bottom that belongs to the Auvalys mark (no card or glint goes there). */
    val markBand: Int get() = if (h == 1920) 260 else 190

    /** Where the darker bottom band starts. */
    val bandStart: Float get() = if (this == R9x16) h * 0.8f else (h - 300f)
}

@Serializable
data class PosterSong(
    val id: String,
    val title: String,
    val artist: String,
    val coverUrl: String? = null,
    val durationSec: Int? = null,
)

@Serializable
enum class Arrangement { ORBIT, STACK, ROW, COLUMN, COLLAGE, ONE_LARGE }

@Serializable
data class CardState(
    val x: Float,
    val y: Float,
    val scale: Float,
    /** Turn in the poster plane, -45..45 degrees. */
    val turn: Float = 0f,
    /** Tilt sideways (around the vertical axis), -60..60 degrees. */
    val tiltSide: Float = 0f,
    /** Tilt forward (around the horizontal axis), -45..45 degrees. */
    val tiltForward: Float = 0f,
    /** How high the card floats over the background, 0..1. */
    val lift: Float = 0.5f,
    /** The user moved or changed it: a new arrangement or shape keeps its place. */
    val moved: Boolean = false,
)

@Serializable
enum class ShadowTone { NEUTRAL, WARM, COVER }

@Serializable
data class GlassStyle(
    val perspective: Float = 0.5f,
    val thickness: Float = 0.4f,
    val frost: Float = 0.6f,
    val opacity: Float = 0.85f,
    val corners: Float = 0.5f,
    val reflection: Float = 0.5f,
    val depthOfField: Float = 0.25f,
    val shadowStrength: Float = 0.6f,
    val shadowBlur: Float = 0.5f,
    val shadowDistance: Float = 0.5f,
    /** The direction shadows fall, in degrees (0 = right, 90 = down). */
    val shadowDirection: Float = 115f,
    val shadowTone: ShadowTone = ShadowTone.NEUTRAL,
    /** The user changed the direction by hand (then the light probe of a cut-out no longer moves it). */
    val directionTouched: Boolean = false,
)

enum class GlassPreset(val frost: Float, val opacity: Float, val reflection: Float) {
    SMOKED(0.6f, 0.85f, 0.5f),
    CLEAR(0.35f, 0.45f, 0.7f),
    MILK(0.8f, 0.7f, 0.4f),
    DARK(0.1f, 0.97f, 0.3f),
}

@Serializable
enum class Background { ORIGINAL, BLURRED_COVER, GRADIENT, PLAIN }

@Serializable
enum class LightColor(val argb: Long?) {
    AUTO(null),
    WARM_WHITE(0xFFFFE9C9),
    GOLD(0xFFFFC857),
    ORANGE(0xFFFF9248),
    PINK(0xFFFF7BA3),
    COOL_WHITE(0xFFDDE3F0),
}

@Serializable
data class PhotoState(
    /** 1 = the photo just covers the poster. 0.3..3. */
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    /** 0, 90, 180 or 270. */
    val rotation: Int = 0,
    val mirror: Boolean = false,
    val dim: Float = 0.12f,
    val blur: Float = 0f,
    val cardLight: Float = 0.35f,
    val lightColor: LightColor = LightColor.AUTO,
    /** The photo or video breathes in the moving poster ("Bergerak", 22.12); false = "Diam", it stays still. */
    val moves: Boolean = true,
    /** Mati, Tajam or HD (FEATURES.md 22.13). */
    val enhance: com.auvalys.music.feature.poster.enhance.EnhanceLevel = com.auvalys.music.feature.poster.enhance.EnhanceLevel.OFF,
)

@Serializable
enum class Grade { ORIGINAL, WARM, COOL, NEON, FILM }

@Serializable
data class Look(
    val grade: Grade = Grade.ORIGINAL,
    val glow: Float = 0.15f,
    val keyLight: Float = 0.3f,
    val streak: Float = 0f,
    val sparkle: Float = 0.45f,
    val grain: Float = 0f,
    val rim: Float = 0.5f,
)

enum class LookPreset(val look: Look) {
    CLEAN(Look(Grade.ORIGINAL, 0.15f, 0.3f, 0f, 0.45f, 0f, 0.5f)),
    CINEMA(Look(Grade.WARM, 0.35f, 0.5f, 0.35f, 0.7f, 0f, 0.6f)),
    OLD_FILM(Look(Grade.FILM, 0.25f, 0.35f, 0f, 0.4f, 0.5f, 0.35f)),
}

@Serializable
enum class StickerKind { BIRD, SPARKLE, USER }

@Serializable
data class StickerItem(
    val uid: String,
    val kind: StickerKind,
    /** The My stickers id for user stickers. */
    val userId: String? = null,
    val x: Float,
    val y: Float,
    /** 0.25..4 times the base size of 240 px. */
    val size: Float = 1f,
    val turn: Float = 0f,
    val mirror: Boolean = false,
)

@Serializable
enum class TextStyle { CLEAN, BOLD, SERIF, HIGHLIGHT, OUTLINE }

@Serializable
data class TextItem(
    val uid: String,
    val text: String,
    val style: TextStyle = TextStyle.CLEAN,
    /** -1 = white, -2 = ink, -3 = gold, 0..4 = that song's cover colour. */
    val color: Int = -1,
    val x: Float,
    val y: Float,
    /** 0.3..4 times the base height of 104 px. */
    val size: Float = 1f,
    val turn: Float = 0f,
)

@Serializable
enum class ExportFormat { PNG, JPEG }

/** What the share sheet makes (FEATURES.md 22.12). */
@Serializable
enum class MotionOutput { VIDEO, MOTION_PHOTO, PICTURE }

/** The sound of a moving poster: a part of a song on the poster, the video's own sound, or none. */
@Serializable
enum class PosterSound { SONG, VIDEO, NONE }

/** The share sheet's choices for a moving poster. */
@Serializable
data class MotionChoice(
    val output: MotionOutput = MotionOutput.VIDEO,
    /** The loop length in seconds (8, 10, 12 or 15; a short video's own length). */
    val lengthSec: Int = 10,
    val sound: PosterSound = PosterSound.SONG,
    /** Which song of the poster plays. */
    val songIndex: Int = 0,
    /** Where its part starts in the song (ms); -1 = not chosen yet (where it plays now, or 30 % in). */
    val songStartMs: Long = -1,
)

/**
 * A video from the gallery as the poster's background (instead of a photo): its address, size (upright), length and
 * whether it has sound, and where the poster's part starts ([startMs]).
 */
@Serializable
data class PosterVideo(
    val uri: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val startMs: Long = 0,
)

@Serializable
data class PosterDoc(
    val shape: PosterShape = PosterShape.R9x16,
    val songs: List<PosterSong> = emptyList(),
    val cards: List<CardState> = emptyList(),
    val arrangement: Arrangement = Arrangement.ORBIT,
    val glass: GlassStyle = GlassStyle(),
    val background: Background = Background.ORIGINAL,
    val vignette: Float = 0.5f,
    val photo: PhotoState = PhotoState(),
    val look: Look = Look(),
    val stickers: List<StickerItem> = emptyList(),
    val texts: List<TextItem> = emptyList(),
    val format: ExportFormat = ExportFormat.PNG,
    val jpegQuality: Int = 92,
    /** A video instead of a photo (the photo layer then holds its frame at [PosterVideo.startMs]). */
    val video: PosterVideo? = null,
    val motion: MotionChoice = MotionChoice(),
) {
    val w: Int get() = shape.w
    val h: Int get() = shape.h
}

/** Fixed per song: where its progress and volume bars stand and how long it pretends to be. */
class SongFacts(val progress: Float, val volume: Float, val durationSec: Int) {
    companion object {
        fun of(song: PosterSong): SongFacts {
            var h = 1125899906842597L
            for (ch in song.id) h = 31 * h + ch.code
            val r1 = ((h ushr 11) and 0xFFFF) / 65535f
            val r2 = ((h ushr 27) and 0xFFFF) / 65535f
            val r3 = ((h ushr 43) and 0xFFFF) / 65535f
            val dur = song.durationSec?.takeIf { it in 20..3600 } ?: (160 + (r3 * 90).toInt())
            return SongFacts(0.2f + 0.5f * r1, 0.42f + 0.4f * r2, dur)
        }
    }
}

const val CARD_W = 440f
const val CARD_H = 660f
const val MAX_SONGS = 5
const val MAX_STICKERS = 30
const val MAX_TEXTS = 6
const val STICKER_BASE = 240f
const val TEXT_BASE = 104f
