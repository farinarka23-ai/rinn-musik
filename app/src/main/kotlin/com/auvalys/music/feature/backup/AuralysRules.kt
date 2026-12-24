package com.auvalys.music.feature.backup

import com.auvalys.engine.lyrics.LrcFormat
import com.auvalys.engine.lyrics.SourceId
import com.auvalys.engine.lyrics.SourceNames
import com.auvalys.music.core.db.AlbumEntity
import com.auvalys.music.core.db.ArtistEntity
import com.auvalys.music.core.db.LyricsEntity
import com.auvalys.music.core.db.PodcastEntity
import com.auvalys.music.core.db.RecognitionEntity
import com.auvalys.music.core.db.SongEntity
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** The groups of data the user can move, each with its own switch (FEATURES 30.7). */
internal enum class MigrateGroup { PLAYLISTS, LIKED, LIBRARY, HISTORY, SAVED, LYRICS, SEARCHES, RECOGNIZED }

/**
 * How old rows become Auvalys rows (FEATURES 30.7). Pure functions over plain rows, so the rules are tested without a
 * phone. The one rule above all: nothing the user already has in Auvalys is replaced or deleted; only empty fields are
 * filled and missing rows added.
 */
internal object MigrateRules {
    /** Shorter listens are not plays in Auvalys (PlayTracker's 30 s rule, FEATURES 11.2). */
    const val MIN_PLAY_MS = 30_000L

    /** The lyrics timing range of Auvalys (FEATURES 16.7). */
    const val MAX_OFFSET_MS = 15_000

    /** YouTube's own lists (liked music, episodes for later, new episodes): never copied as playlists. */
    val SPECIAL_LISTS = setOf("LM", "SE", "RDPN")

    /** Added to the name of a moved playlist when the user already has a different one with that name. */
    const val SUFFIX = "Auralys"

    private const val DAY_MS = 86_400_000L

    /** A play longer than this is a broken row. */
    private const val MAX_PLAY_MS = 6L * 60 * 60 * 1000

    // ---- values

    /** A date in epoch ms; second-based values are converted, 0 and below mean none. */
    fun ms(v: Long?): Long? =
        when {
            v == null || v <= 0 -> null
            v < 100_000_000_000L -> v * 1000
            else -> v
        }

    /** Seconds; the old app wrote -1 for an unknown length, Auvalys stores null. */
    fun durationSec(v: Long?): Int? = v?.takeIf { it in 1..86_400 }?.toInt()

    fun earliest(a: Long?, b: Long?): Long? = if (a == null) b else if (b == null) a else minOf(a, b)

    /** Only web pictures move; files of the old app's storage cannot be opened here. */
    fun webUrl(u: String?): String? = u?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            .lowercase(Locale.ROOT)
            .split(' ', '\t', '\n')
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    // ---- songs

    /** What a song brings: a like (time), a library date, and whether it is needed at all. */
    class SongPlan(val like: Long?, val library: Long?, val needed: Boolean)

    /**
     * [inLocalPlaylist] = it sits in a moved playlist of the user's own (such songs belong to the library in Auvalys);
     * [inUse] = a moved online playlist or the moved history needs the song stored.
     */
    fun planSong(old: OldSong, groups: Set<MigrateGroup>, inLocalPlaylist: Boolean, inUse: Boolean, now: Long): SongPlan {
        val like = if (MigrateGroup.LIKED in groups && old.liked) old.likedAt ?: old.inLibraryAt ?: now else null
        var library: Long? = if (MigrateGroup.LIBRARY in groups) old.inLibraryAt else null
        // a liked song is in the library in Auvalys, and so is a song of the user's own playlist
        if (like != null) library = earliest(library, old.inLibraryAt ?: like)
        if (inLocalPlaylist) library = earliest(library, old.inLibraryAt ?: now)
        return SongPlan(like, library, like != null || library != null || inLocalPlaylist || inUse)
    }

    /** A new Auvalys song from an old one; [artistIds] in the song's order, names from [artists]. */
    fun newSong(old: OldSong, artistIds: List<String>, artists: Map<String, OldArtist>, likedAt: Long?, addedAt: Long?): SongEntity {
        val refs = artistIds.mapNotNull { id -> artists[id]?.takeIf { it.name.isNotBlank() && !it.phone }?.let { id to it.name } }
        return SongEntity(
            id = old.id,
            title = old.title,
            artistNames = refs.joinToString(", ") { it.second },
            artistIds = refs.joinToString(",") { it.first },
            albumId = old.albumId,
            albumTitle = old.albumName,
            durationSec = old.durationSec,
            thumbnailUrl = webUrl(old.thumbnailUrl),
            explicit = old.explicit,
            isVideo = old.video,
            likedAt = likedAt,
            addedAt = addedAt,
            uploaded = old.uploaded,
            episode = old.episode,
        )
    }

    /**
     * An existing Auvalys song with what the old one adds: empty fields filled, the like kept when either side liked it
     * (earliest time), the library date the earliest one. The user's title, artists, cover and counts stay.
     */
    fun mergeSong(mine: SongEntity, fresh: SongEntity, like: Long?, library: Long?): SongEntity {
        val namesEmpty = mine.artistNames.isBlank()
        return mine.copy(
            title = mine.title.ifBlank { fresh.title },
            artistNames = if (namesEmpty) fresh.artistNames else mine.artistNames,
            artistIds = if (mine.artistIds.isEmpty() && (namesEmpty || mine.artistNames == fresh.artistNames)) fresh.artistIds else mine.artistIds,
            albumId = mine.albumId ?: fresh.albumId,
            albumTitle = mine.albumTitle ?: fresh.albumTitle,
            durationSec = mine.durationSec ?: fresh.durationSec,
            thumbnailUrl = mine.thumbnailUrl ?: fresh.thumbnailUrl,
            explicit = mine.explicit || fresh.explicit,
            likedAt = if (like != null) earliest(mine.likedAt, like) else mine.likedAt,
            addedAt = if (library != null) earliest(mine.addedAt, library) else mine.addedAt,
        )
    }

    /** A phone song of Auvalys keeps its own details (its scan owns them); only the like and library date come over. */
    fun mergePhoneSong(mine: SongEntity, like: Long?, library: Long?): SongEntity =
        mine.copy(
            likedAt = if (like != null) earliest(mine.likedAt, like) else mine.likedAt,
            addedAt = if (library != null) earliest(mine.addedAt, library) else mine.addedAt,
        )

    /**
     * The Auvalys phone song that is the old phone song: same title (case and accents ignored) and, when both lengths
     * are known, within 2 s. Only an unambiguous match counts.
     */
    fun matchPhoneSong(old: OldSong, byTitle: Map<String, List<SongEntity>>): String? = matchPhoneSong(old.title, old.durationSec, byTitle)

    /**
     * The same match for any phone song known by [title] and [durationSec] (also the account backup's restore, which
     * gets a phone song of another phone). [byTitle] = this phone's songs grouped by [fold] of their title.
     */
    fun matchPhoneSong(title: String, durationSec: Int?, byTitle: Map<String, List<SongEntity>>): String? {
        val list = byTitle[fold(title)] ?: return null
        val fits = list.filter { s -> durationSec == null || s.durationSec == null || abs(durationSec - s.durationSec) <= 2 }
        return fits.singleOrNull()?.id
    }

    /** Artist rows for the artists of moved songs (names and pictures for their pages); never followed by this. */
    fun artistRow(a: OldArtist): ArtistEntity = ArtistEntity(id = a.id, name = a.name, thumbnailUrl = webUrl(a.thumbnailUrl), isChannel = a.id.startsWith("UC"), podcastChannel = a.podcastChannel)

    // ---- saved albums, artists, podcasts

    fun mergeArtist(mine: ArtistEntity?, a: OldArtist): ArtistEntity =
        mine?.copy(name = mine.name.ifBlank { a.name }, thumbnailUrl = mine.thumbnailUrl ?: webUrl(a.thumbnailUrl), followedAt = mine.followedAt ?: a.savedAt)
            ?: artistRow(a).copy(followedAt = a.savedAt)

    fun mergeAlbum(mine: AlbumEntity?, a: OldAlbum, artistIds: List<String>, artists: Map<String, OldArtist>): AlbumEntity {
        val refs = artistIds.mapNotNull { id -> artists[id]?.takeIf { it.name.isNotBlank() }?.let { id to it.name } }
        val names = refs.joinToString(", ") { it.second }
        val ids = refs.joinToString(",") { it.first }
        if (mine == null) {
            return AlbumEntity(
                id = a.id,
                title = a.title,
                artistNames = names,
                artistIds = ids,
                year = a.year,
                thumbnailUrl = webUrl(a.thumbnailUrl),
                playlistId = a.playlistId,
                songCount = a.songCount,
                savedAt = a.savedAt,
                uploaded = a.uploaded,
            )
        }
        val namesEmpty = mine.artistNames.isBlank()
        return mine.copy(
            title = mine.title.ifBlank { a.title },
            artistNames = if (namesEmpty) names else mine.artistNames,
            artistIds = if (mine.artistIds.isEmpty() && (namesEmpty || mine.artistNames == names)) ids else mine.artistIds,
            year = mine.year ?: a.year,
            thumbnailUrl = mine.thumbnailUrl ?: webUrl(a.thumbnailUrl),
            playlistId = mine.playlistId ?: a.playlistId,
            songCount = mine.songCount ?: a.songCount,
            savedAt = mine.savedAt ?: a.savedAt,
        )
    }

    /** Podcast shows are kept by their YouTube browse id ("MPSP..."); other ids cannot be opened in Auvalys. */
    fun movablePodcast(p: OldPodcast): Boolean = p.id.startsWith("MPSP") && p.title.isNotBlank() && p.savedAt != null

    fun mergePodcast(mine: PodcastEntity?, p: OldPodcast): PodcastEntity =
        mine?.copy(
            title = mine.title.ifBlank { p.title },
            author = mine.author ?: p.author,
            thumbnailUrl = mine.thumbnailUrl ?: webUrl(p.thumbnailUrl),
            channelId = mine.channelId ?: p.channelId,
            savedAt = mine.savedAt ?: p.savedAt,
        ) ?: PodcastEntity(id = p.id, title = p.title, author = p.author, thumbnailUrl = webUrl(p.thumbnailUrl), channelId = p.channelId, savedAt = p.savedAt)

    // ---- playlists

    /** Lists that move: the user's own (no YouTube id), and YouTube lists that were saved or are the user's own. */
    fun movable(p: OldPlaylist): Boolean {
        val remote = p.remoteId ?: return true
        if (remote in SPECIAL_LISTS) return false
        return p.savedAt != null || p.editable
    }

    sealed interface NameChoice {
        /** The user already has this list (same name, same songs): nothing to do. */
        data object Same : NameChoice

        data class New(val name: String) : NameChoice
    }

    /** The names a moved list may get, in order: its own, then "<name> (Auralys)", "<name> (Auralys 2)", ... */
    fun candidateNames(name: String): Sequence<String> = sequenceOf(name) + (1..999).asSequence().map { if (it == 1) "$name ($SUFFIX)" else "$name ($SUFFIX $it)" }

    /**
     * The name for a moved list of the user's own. [existing] gives the song lists of the user's playlists with a
     * name (case ignored). A list with the same name and the same songs (in any order) is already there; a name taken
     * by other songs moves on to the next candidate, so moving the same backup again finds its own earlier copy.
     */
    fun chooseName(name: String, songIds: List<String>, existing: (String) -> List<List<String>>): NameChoice = chooseName(name, songIds, candidateNames(name), existing)

    /** [chooseName] over other [candidates], in order (the account restore numbers them instead of naming the old app). */
    fun chooseName(name: String, songIds: List<String>, candidates: Sequence<String>, existing: (String) -> List<List<String>>): NameChoice {
        val want = songIds.sorted()
        for (candidate in candidates) {
            val lists = existing(candidate)
            if (lists.isEmpty()) return NameChoice.New(candidate)
            if (lists.any { it.size == want.size && it.sorted() == want }) return NameChoice.Same
        }
        return NameChoice.New(candidates.drop(1).firstOrNull() ?: name)
    }

    fun titleKey(title: String): String = title.trim().lowercase(Locale.ROOT)

    // ---- history

    /** One old play as Auvalys stores it (start in ms, played ms), or null: no date, in the future, or under 30 s. */
    fun play(e: OldEvent, seconds: Boolean, now: Long): Pair<Long, Long>? {
        val at = ms(e.timestamp) ?: return null
        if (at > now + DAY_MS) return null
        val played = if (seconds) e.playTime * 1000 else e.playTime
        if (played < MIN_PLAY_MS) return null
        return at to played.coerceAtMost(MAX_PLAY_MS)
    }

    // ---- lyrics

    /**
     * Old lyrics in the stored form of Auvalys, or null when there is nothing to keep. The old word lines
     * `<word:start:end|...>` become Auvalys's word blocks `{...}`; the text then goes through Auvalys's own reader and
     * writer, so it is stored exactly as lyrics found by Auvalys are.
     */
    fun lyricsText(raw: String): Pair<String, Boolean>? {
        val t = raw.trim()
        if (t.isEmpty() || isMarker(t)) return null
        val converted = t.split('\n').joinToString("\n") { line -> wordBlock(line.trimEnd('\r')) ?: line.trimEnd('\r') }
        val doc = LrcFormat.parse(converted)
        if (doc.isEmpty) return null
        val text = LrcFormat.write(doc)
        if (text.isBlank()) return null
        return text to doc.synced
    }

    fun lyricsEntity(songId: String, l: OldLyrics, offsetMs: Int, romanize: Boolean, now: Long): LyricsEntity? {
        val (text, synced) = lyricsText(l.text) ?: return null
        return LyricsEntity(
            songId = songId,
            source = lyricsSource(l.provider),
            synced = if (synced) text else null,
            plain = if (synced) null else text,
            offsetMs = offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS),
            fetchedAt = now,
            romanize = romanize,
        )
    }

    /** The Auvalys source key for an old provider name; unknown ones count as hand-made text. */
    fun lyricsSource(provider: String?): String {
        val p = provider.orEmpty().lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        if (p.isEmpty() || p == "unknown") return SourceNames.MANUAL
        SourceId.entries.firstOrNull { s -> s.key.filter { it.isLetterOrDigit() } == p || s.displayName.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() } == p }?.let { return it.key }
        return when {
            "subtitle" in p || "transcript" in p -> SourceId.YT_SUBTITLES.key
            "youtube" in p -> SourceId.YT_MUSIC.key
            "paxsenix" in p || "apple" in p -> SourceId.PAXSENIX.key
            "lrclib" in p -> SourceId.LRCLIB.key
            "kugou" in p -> SourceId.KUGOU.key
            "betterlyrics" in p -> SourceId.BETTER_LYRICS.key
            else -> SourceNames.MANUAL
        }
    }

    /** "<word:1.2:1.6|word:1.6:2.0>" -> "{word:1.2:1.6|word:1.6:2.0}"; null for any other line. */
    private fun wordBlock(line: String): String? {
        val s = line.trim()
        if (s.length < 3 || !s.startsWith("<") || !s.endsWith(">")) return null
        val inside = s.substring(1, s.length - 1)
        if (inside.any { it == '<' || it == '>' }) return null
        var pieces = 0
        for (part in inside.split('|')) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val b = p.lastIndexOf(':')
            val a = if (b > 0) p.lastIndexOf(':', b - 1) else -1
            if (a <= 0) return null
            if (p.substring(a + 1, b).toDoubleOrNull() == null || p.substring(b + 1).toDoubleOrNull() == null) return null
            pieces++
        }
        return if (pieces > 0) "{$inside}" else null
    }

    /** A placeholder text such as "LYRICS_NOT_FOUND" (upper-case letters and underscores only). */
    private fun isMarker(t: String): Boolean = t.length <= 40 && '_' in t && t.all { it.isUpperCase() || it == '_' }

    // ---- recognition

    fun recognition(r: OldRecognition): RecognitionEntity? {
        val at = r.recognizedAt ?: return null
        return RecognitionEntity(
            recognizedAt = at,
            title = r.title,
            artist = r.artist,
            album = r.album,
            matchedVideoId = r.videoId,
            artworkUrl = webUrl(r.coverUrl),
            artworkLargeUrl = webUrl(r.coverLargeUrl),
            recordLabel = r.label,
            released = r.released,
            genreName = r.genre,
            isrcCode = r.isrc,
            appleLink = webUrl(r.appleUrl),
            spotifyLink = webUrl(r.spotifyUrl),
            shazamLink = webUrl(r.shazamUrl),
        )
    }

    fun recognitionKey(at: Long, title: String): String = at.toString() + "|" + fold(title)
}
