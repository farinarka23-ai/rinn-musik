package com.auvalys.music.feature.performance

/**
 * The levels of "Mode performa" (FEATURES 25.8). Stored by name in `perf_level`; never rename an entry.
 * AUTO picks SAVER, BALANCED or MAX from the phone; CUSTOM uses the nine switches the user set.
 */
enum class PerfLevel { AUTO, SAVER, BALANCED, MAX, CUSTOM }

/**
 * What the phone is, read once at start. Plain values only, so the rules below run in unit tests.
 * [maxRefreshHz] is the fastest mode of the screen; [mediaPerfClass] is Android's media performance class (Android 12+,
 * 0 when the maker declared none).
 */
data class DeviceProfile(
    val sdk: Int,
    val lowRam: Boolean,
    val memoryClassMb: Int,
    val totalRamMb: Long,
    val cores: Int,
    val maxRefreshHz: Float,
    val mediaPerfClass: Int = 0,
) {
    companion object {
        /** Used before the phone was read (another process, early start): a mid phone of today. */
        val Unknown = DeviceProfile(sdk = 33, lowRam = false, memoryClassMb = 256, totalRamMb = 4_096, cores = 8, maxRefreshHz = 60f)
    }
}

/**
 * The nine switches of the performance mode. Every effect asks for its own one through [PerfMode.current].
 * [smoothMotion] false = simple motion; [fullImages] false = smaller pictures and a smaller picture memory;
 * [prepareScreens] false = nothing built ahead or kept composed in the background; [video1080] false = 720p share videos.
 */
data class PerfChoices(
    val glassBlur: Boolean,
    val glassLens: Boolean,
    val lyricBlur: Boolean,
    val animatedCovers: Boolean,
    val smoothMotion: Boolean,
    val highRefresh: Boolean,
    val fullImages: Boolean,
    val prepareScreens: Boolean,
    val video1080: Boolean,
) {
    /** The switches in the order of the page and of the meter. */
    fun toList(): List<Boolean> = listOf(glassBlur, glassLens, lyricBlur, animatedCovers, smoothMotion, highRefresh, fullImages, prepareScreens, video1080)

    val onCount: Int get() = toList().count { it }

    companion object {
        const val COUNT = 9
        val AllOn = PerfChoices(true, true, true, true, true, true, true, true, true)
        val AllOff = PerfChoices(false, false, false, false, false, false, false, false, false)
    }
}

/**
 * The four switches that lived on other pages before the performance mode (Look: glass blur, glass lens, high refresh
 * rate; animated covers), as stored; null = never stored. Read once by [PerfRules.migrate].
 */
data class OldSwitches(val glassBlur: Boolean?, val glassLens: Boolean?, val animatedCovers: Boolean?, val highRefresh: Boolean?) {
    val any: Boolean get() = glassBlur != null || glassLens != null || animatedCovers != null || highRefresh != null
}

/** One Tes HP run: frame times measured while the test animation played. */
data class FrameStats(
    /** Frames shown during the measured part. */
    val frames: Int,
    /** The display's frame budget during the test (16.7 ms at 60 Hz). */
    val budgetMs: Float,
    /** The work of a frame (the system's frame metrics; the frame interval where they are missing), median and 90 %. */
    val p50Ms: Float,
    val p90Ms: Float,
    /** Share of frames that came more than 1.5 budgets after the one before (dropped frames, 0..1). */
    val slowShare: Float,
    val fps: Float,
) {
    companion object {
        /**
         * Stats from the frame intervals [deltasNs] (vsync to vsync of the frames drawn), the frames' work [workNs]
         * (may be empty) and the budget [budgetNs].
         */
        fun of(deltasNs: List<Long>, workNs: List<Long>, budgetNs: Long): FrameStats {
            val work = workNs.ifEmpty { deltasNs }.sorted()
            fun pct(p: Float): Float = if (work.isEmpty()) 0f else work[((work.size - 1) * p).toInt().coerceIn(0, work.size - 1)] / 1e6f
            val slow = if (deltasNs.isEmpty()) 0f else deltasNs.count { it > budgetNs * 3 / 2 }.toFloat() / deltasNs.size
            val span = deltasNs.sum()
            val fps = if (span <= 0) 0f else deltasNs.size * 1e9f / span
            return FrameStats(deltasNs.size, budgetNs / 1e6f, pct(0.5f), pct(0.9f), slow, fps)
        }
    }
}

/** The rules of the performance mode (FEATURES 25.8). Pure: no Android, so every rule is unit-tested. */
object PerfRules {
    /** Under this much memory (a "3 GB" phone reports about 2.8 GB) Otomatis picks Hemat. */
    const val SAVER_RAM_MB = 3_300L

    /** An app heap class under this picks Hemat (Android Go and 1-2 GB phones). */
    const val SAVER_HEAP_MB = 128

    /** Otomatis picks Maksimal only from this much memory and heap (an "8 GB" phone reports about 7.3 GB). */
    const val MAX_RAM_MB = 7_000L
    const val MAX_HEAP_MB = 256

    /** Tes HP may promote to Maksimal from this much memory when the frames were smooth. */
    const val TEST_MAX_RAM_MB = 5_500L

    /** The old weak-phone rule of animated covers and share videos: under 3 GB, Android 9 or older, or low-RAM. */
    const val WEAK_RAM_MB = 3_072L

    /** The old first-start rule of the glass blur: at least this heap class (with Android 13+, not low-RAM). */
    const val BLUR_HEAP_MB = 192

    /** Fewer frames than this and a test says nothing. */
    const val MIN_FRAMES = 40

    fun canBlur(d: DeviceProfile): Boolean = d.sdk >= 31

    fun canLens(d: DeviceProfile): Boolean = d.sdk >= 33 && !d.lowRam

    fun canHighRefresh(d: DeviceProfile): Boolean = d.maxRefreshHz > 61f

    /** The rule that wrote the glass blur's value at first start before the performance mode existed. */
    fun oldBlurDefault(d: DeviceProfile): Boolean = d.sdk >= 33 && !d.lowRam && d.memoryClassMb >= BLUR_HEAP_MB

    /** The old weak-phone rule (animated covers note, 720p share video). */
    fun oldWeak(d: DeviceProfile): Boolean = d.sdk < 29 || d.lowRam || d.totalRamMb in 1 until WEAK_RAM_MB

    /** What Otomatis picks: Hemat for weak phones and while battery saver is on, Maksimal for strong ones, else Seimbang. */
    fun autoLevel(d: DeviceProfile, powerSave: Boolean): PerfLevel =
        when {
            powerSave -> PerfLevel.SAVER
            d.lowRam || d.sdk < 29 || d.totalRamMb in 1 until SAVER_RAM_MB || d.memoryClassMb in 1 until SAVER_HEAP_MB -> PerfLevel.SAVER
            d.sdk >= 33 && d.memoryClassMb >= MAX_HEAP_MB &&
                (d.mediaPerfClass >= 31 || (d.totalRamMb >= MAX_RAM_MB && d.cores >= 8 && d.maxRefreshHz >= 89f)) -> PerfLevel.MAX
            else -> PerfLevel.BALANCED
        }

    /**
     * The switches of a fixed level (AUTO resolves first; CUSTOM is not a fixed level and gives Seimbang's).
     * Hemat: everything light. Seimbang: today's rules for this phone (the glass blur from Android 13 with 192 MB of heap,
     * animated covers and 1080p videos from 3 GB). Maksimal: everything the Android version allows.
     */
    fun choicesFor(level: PerfLevel, d: DeviceProfile, powerSave: Boolean = false): PerfChoices =
        when (level) {
            PerfLevel.AUTO -> choicesFor(autoLevel(d, powerSave), d)
            PerfLevel.SAVER -> PerfChoices.AllOff
            PerfLevel.MAX ->
                limit(PerfChoices.AllOn, d)
            PerfLevel.BALANCED, PerfLevel.CUSTOM -> {
                val blur = oldBlurDefault(d)
                limit(
                    PerfChoices(
                        glassBlur = blur,
                        glassLens = blur,
                        lyricBlur = !d.lowRam,
                        animatedCovers = !oldWeak(d),
                        smoothMotion = true,
                        highRefresh = true,
                        fullImages = true,
                        prepareScreens = true,
                        video1080 = !oldWeak(d),
                    ),
                    d,
                )
            }
        }

    /** [c] limited to what the phone can do: blur from Android 12, the lens from 13 (with the blur), high refresh only on a fast screen. */
    fun limit(c: PerfChoices, d: DeviceProfile): PerfChoices {
        val blur = c.glassBlur && canBlur(d)
        return c.copy(
            glassBlur = blur,
            glassLens = c.glassLens && blur && canLens(d),
            lyricBlur = c.lyricBlur && canBlur(d),
            highRefresh = c.highRefresh && canHighRefresh(d),
        )
    }

    /** The level shown as picked by Otomatis, or the stored level itself. */
    fun shownLevel(stored: PerfLevel, d: DeviceProfile, powerSave: Boolean): PerfLevel =
        if (stored == PerfLevel.AUTO) autoLevel(d, powerSave) else stored

    /** The switches in effect: the level's, or Kustom's own; always limited to what the phone can do. */
    fun effective(stored: PerfLevel, custom: PerfChoices, d: DeviceProfile, powerSave: Boolean): PerfChoices =
        if (stored == PerfLevel.CUSTOM) limit(custom, d) else choicesFor(stored, d, powerSave)

    /**
     * Carries the old switches into the performance mode. A stored off of the lens, animated covers or high refresh rate
     * was the user's (their default was on); the glass blur was written at first start by [oldBlurDefault], so only an
     * off where that rule said on, or an on where it said off, was the user's. Returns the Kustom switches that keep
     * those choices (Otomatis's for the rest), or null when Otomatis already gives the same.
     */
    fun migrate(old: OldSwitches, d: DeviceProfile): PerfChoices? {
        if (!old.any) return null
        val auto = choicesFor(autoLevel(d, powerSave = false), d)
        val byRule = oldBlurDefault(d)
        val blur =
            when {
                old.glassBlur == false && byRule -> false
                old.glassBlur == true && !byRule -> true
                else -> auto.glassBlur
            }
        val kept =
            auto.copy(
                glassBlur = blur,
                // the lens was drawn only with the blur on; a phone that gets the blur back also gets the lens unless it was off
                glassLens = if (old.glassLens == false) false else if (blur && !auto.glassBlur) true else auto.glassLens,
                animatedCovers = auto.animatedCovers && old.animatedCovers != false,
                highRefresh = auto.highRefresh && old.highRefresh != false,
            )
        return if (limit(kept, d) == limit(auto, d)) null else kept
    }

    /** May Tes HP say Maksimal: Android 12+, not low-RAM, 256 MB of heap and about 6 GB of memory. */
    fun maxAllowed(d: DeviceProfile): Boolean = d.sdk >= 31 && !d.lowRam && d.memoryClassMb >= MAX_HEAP_MB && d.totalRamMb >= TEST_MAX_RAM_MB

    /**
     * Tes HP's advice. The phone's memory decides first (a phone Otomatis calls weak stays Hemat whatever the frames);
     * then the dropped frames, the measure the eye sees: a fifth of them late, or a tenth late with the slowest tenth of
     * the frames' work over 25 ms (late even at 60 Hz) = Hemat; at most 5 % late with the slowest tenth of the work
     * inside two budgets (frames are pipelined, so work a little over one budget drops nothing) on a phone with room
     * for it = Maksimal; otherwise Seimbang.
     */
    fun recommend(d: DeviceProfile, s: FrameStats): PerfLevel {
        val byPhone = autoLevel(d, powerSave = false)
        if (byPhone == PerfLevel.SAVER) return PerfLevel.SAVER
        if (s.frames < MIN_FRAMES) return byPhone
        val heavy = s.slowShare >= 0.20f || (s.slowShare >= 0.10f && s.p90Ms >= 25f)
        val smooth = s.slowShare <= 0.05f && s.p90Ms <= s.budgetMs * 2f
        return when {
            heavy -> PerfLevel.SAVER
            smooth && maxAllowed(d) -> PerfLevel.MAX
            else -> PerfLevel.BALANCED
        }
    }
}
