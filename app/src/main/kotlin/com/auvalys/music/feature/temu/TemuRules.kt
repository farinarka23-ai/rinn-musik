package com.auvalys.music.feature.temu

import com.auvalys.engine.temu.TasteJson
import com.auvalys.engine.temu.TasteSnapshot
import com.auvalys.engine.temu.TastePlay
import com.auvalys.music.R
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.you.SongStat
import java.security.MessageDigest

/** Why the taste snapshot may be uploaded now. */
enum class UploadReason {
    /** Right after creating or joining a Titik Temu: always built. */
    JOINED,

    /** About 20 s after the app started: only for members of a Titik Temu, at most every 20 hours. */
    START,

    /** A Titik Temu page was opened or refreshed: at most every 6 hours. */
    PAGE,
}

/** When the snapshot is built and sent (battery and quota friendly; TITIK-TEMU.md and the app contract). Pure. */
object UploadRules {
    const val HOUR = 60L * 60 * 1000
    const val START_AGE = 20 * HOUR
    const val PAGE_AGE = 6 * HOUR

    /**
     * Whether to build a snapshot for [reason]. [lastAt] = when the last one was built and found sent (null = never);
     * [groups] = how many Titik Temu the user is in. A [lastAt] in the future (the clock was changed) counts as old.
     */
    fun due(reason: UploadReason, now: Long, lastAt: Long?, groups: Int): Boolean {
        val age = if (lastAt == null || lastAt > now + HOUR) Long.MAX_VALUE else now - lastAt
        return when (reason) {
            UploadReason.JOINED -> true
            UploadReason.START -> groups >= 1 && age > START_AGE
            UploadReason.PAGE -> age > PAGE_AGE
        }
    }

    /** Whether a built snapshot with [hash] has to be sent: not when the server already has the same one. */
    fun send(hash: String, lastHash: String?): Boolean = hash != lastHash

    /** The snapshot's content hash: the time it was built is left out, so an unchanged taste is not sent again. */
    fun hash(s: TasteSnapshot): String = sha256(TasteJson.write(s.copy(at = 0L)))

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** The server takes at most 128 KB of snapshot. */
    const val MAX_BYTES = 128 * 1024
}

/** The phone's listening as the engine's [TastePlay]s. Pure, tested with fake rows. */
object TastePlays {
    const val DAY = 24L * 60 * 60 * 1000

    /** The two windows of the contract: [now - 30 d, now] and [now - 180 d, now - 30 d]. */
    class Windows(val recentFrom: Long, val olderFrom: Long, val to: Long)

    fun windows(now: Long): Windows = Windows(now - 30 * DAY, now - 180 * DAY, now)

    /**
     * Merges the stats of the recent window ([recent]) and the older one ([older]) per song. Songs on the phone, podcast
     * episodes, the user's own uploads and blocked songs are left out (the other members could never play them).
     * [energy] = the measured energy 0..1 of a song, or null.
     */
    fun assemble(recent: List<SongStat>, older: List<SongStat>, energy: (String) -> Float?): List<TastePlay> {
        class Acc(val stat: SongStat) {
            var recentMs = 0L
            var olderMs = 0L
        }
        val byId = LinkedHashMap<String, Acc>()
        for (s in recent) if (usable(s)) byId.getOrPut(s.song.id) { Acc(s) }.recentMs += s.ms.coerceAtLeast(0L)
        for (s in older) if (usable(s)) byId.getOrPut(s.song.id) { Acc(s) }.olderMs += s.ms.coerceAtLeast(0L)
        return byId.values.map { a ->
            val song = a.stat.song
            TastePlay(
                id = song.id,
                title = song.title.trim(),
                artists = artistsOf(song.artistNames),
                durationSec = song.durationSec?.takeIf { it > 0 },
                thumbnail = song.thumbnailUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                recentMs = a.recentMs,
                olderMs = a.olderMs,
                liked = song.likedAt != null,
                energy = energy(song.id)?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f),
            )
        }
    }

    private fun usable(s: SongStat): Boolean {
        val song = s.song
        return !song.id.startsWith("local:") && song.id.isNotBlank() && !song.episode && !song.uploaded && !song.blocked && song.title.isNotBlank()
    }

    /** The app stores artist names joined with ", ". */
    fun artistsOf(joined: String): List<String> = joined.split(", ").map { it.trim().removeSuffix(" - Topic") }.filter { it.isNotEmpty() }
}

/** Member names as one line: "Rizal", "Rizal dan Dapz", "Rizal, Dapz, +2". Pure. */
object TemuNames {
    fun join(names: List<String>, two: (String, String) -> String, more: (String, String, Int) -> String): String =
        when (names.size) {
            0 -> ""
            1 -> names[0]
            2 -> two(names[0], names[1])
            else -> more(names[0], names[1], names.size - 2)
        }

    /** The first letter of a name for its circle ("dapz" -> "D"); "?" for a name without one. */
    fun initial(name: String): String {
        val t = name.trim()
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase(java.util.Locale.ROOT)
            i += Character.charCount(cp)
        }
        return "?"
    }
}

/** Where a failure happened, for the right words ("Kode tidak ditemukan" only where a code was used). */
enum class TemuPlace { CODE, PAGE, OTHER }

/** The short Indonesian/English message of a failed call (TITIK-TEMU.md; pure, tested). */
object TemuMessages {
    fun of(p: SocialProblem, place: TemuPlace): Int =
        when {
            p == SocialProblem.NOT_FOUND && place == TemuPlace.CODE -> R.string.temu_err_code
            (p == SocialProblem.NOT_FOUND || p == SocialProblem.FORBIDDEN) && place == TemuPlace.PAGE -> R.string.temu_err_gone
            p == SocialProblem.FULL -> R.string.temu_err_full
            p == SocialProblem.TOO_MANY -> R.string.temu_err_too_many
            p == SocialProblem.BAD_REQUEST && place == TemuPlace.CODE -> R.string.temu_err_code
            else -> SocialErrors.message(p)
        }
}
