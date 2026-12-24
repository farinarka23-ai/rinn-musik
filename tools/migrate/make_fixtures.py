"""Builds the test databases of "Pindahkan dari Auralys" (FEATURES 30.7).

usage: python -I tools/migrate/make_fixtures.py app/src/test/resources/migrate

Writes two old-Auralys song databases with FAKE rows only (made-up titles and ids; nothing from a real backup):
  v38/song.db + song.db-wal + song.db-shm   the newest layout (user_version 38). Part of the rows sit only in the
                                            write-ahead log, as in real backups, so a reader that ignores the log
                                            misses them.
  old/song.db                               an older, smaller layout (user_version 20) with fewer tables and columns.
The table definitions of v38 are the ones a real old backup's sqlite_master lists (structure only). There is no
settings store in the fixtures: the old app's settings hold its YouTube sign-in and never go anywhere.
"""
import os
import shutil
import sqlite3
import sys

V38_SCHEMA = [
    "CREATE TABLE `song` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `duration` INTEGER NOT NULL, `thumbnailUrl` TEXT, `albumId` TEXT, `albumName` TEXT, `explicit` INTEGER NOT NULL DEFAULT 0, `year` INTEGER, `date` INTEGER, `dateModified` INTEGER, `liked` INTEGER NOT NULL, `likedDate` INTEGER, `totalPlayTime` INTEGER NOT NULL, `inLibrary` INTEGER, `dateDownload` INTEGER, `isLocal` INTEGER NOT NULL DEFAULT false, `libraryAddToken` TEXT, `libraryRemoveToken` TEXT, `lyricsOffset` INTEGER NOT NULL DEFAULT 0, `romanizeLyrics` INTEGER NOT NULL DEFAULT true, `isDownloaded` INTEGER NOT NULL DEFAULT 0, `isUploaded` INTEGER NOT NULL DEFAULT false, `isVideo` INTEGER NOT NULL DEFAULT false, `isEpisode` INTEGER NOT NULL DEFAULT false, `playbackPosition` INTEGER DEFAULT NULL, `uploadEntityId` TEXT DEFAULT NULL, `isCached` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
    "CREATE TABLE `artist` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbnailUrl` TEXT, `channelId` TEXT, `lastUpdateTime` INTEGER NOT NULL, `bookmarkedAt` INTEGER, `isLocal` INTEGER NOT NULL DEFAULT false, `isPodcastChannel` INTEGER NOT NULL DEFAULT false, `cachedPageJson` TEXT, PRIMARY KEY(`id`))",
    "CREATE TABLE `album` (`id` TEXT NOT NULL, `playlistId` TEXT, `title` TEXT NOT NULL, `year` INTEGER, `thumbnailUrl` TEXT, `themeColor` INTEGER, `songCount` INTEGER NOT NULL, `duration` INTEGER NOT NULL, `explicit` INTEGER NOT NULL DEFAULT 0, `lastUpdateTime` INTEGER NOT NULL, `bookmarkedAt` INTEGER, `likedDate` INTEGER, `inLibrary` INTEGER, `isLocal` INTEGER NOT NULL DEFAULT false, `isUploaded` INTEGER NOT NULL DEFAULT false, PRIMARY KEY(`id`))",
    "CREATE TABLE `album_artist_map` (`albumId` TEXT NOT NULL, `artistId` TEXT NOT NULL, `order` INTEGER NOT NULL, PRIMARY KEY(`albumId`, `artistId`), FOREIGN KEY(`albumId`) REFERENCES `album`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`artistId`) REFERENCES `artist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE `song_artist_map` (`songId` TEXT NOT NULL, `artistId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`songId`, `artistId`), FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`artistId`) REFERENCES `artist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE `song_album_map` (`songId` TEXT NOT NULL, `albumId` TEXT NOT NULL, `index` INTEGER NOT NULL, PRIMARY KEY(`songId`, `albumId`), FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`albumId`) REFERENCES `album`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE `playlist` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `browseId` TEXT, `createdAt` INTEGER, `lastUpdateTime` INTEGER, `isEditable` INTEGER NOT NULL DEFAULT true, `bookmarkedAt` INTEGER, `remoteSongCount` INTEGER, `playEndpointParams` TEXT, `thumbnailUrl` TEXT, `shuffleEndpointParams` TEXT, `radioEndpointParams` TEXT, `isLocal` INTEGER NOT NULL DEFAULT false, `isAutoSync` INTEGER NOT NULL DEFAULT false, PRIMARY KEY(`id`))",
    "CREATE TABLE `playlist_song_map` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` TEXT NOT NULL, `songId` TEXT NOT NULL, `position` INTEGER NOT NULL, `setVideoId` TEXT, FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE `event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `songId` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `playTime` INTEGER NOT NULL, FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE `playCount` (`song` TEXT NOT NULL, `year` INTEGER NOT NULL, `month` INTEGER NOT NULL, `count` INTEGER NOT NULL, PRIMARY KEY(`song`, `year`, `month`))",
    "CREATE TABLE `lyrics` (`id` TEXT NOT NULL, `lyrics` TEXT NOT NULL, `provider` TEXT NOT NULL DEFAULT 'Unknown', `translatedLyrics` TEXT NOT NULL DEFAULT '', `translationLanguage` TEXT NOT NULL DEFAULT '', `translationMode` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`id`))",
    "CREATE TABLE `search_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `query` TEXT NOT NULL)",
    "CREATE UNIQUE INDEX `index_search_history_query` ON `search_history` (`query`)",
    "CREATE TABLE `recognition_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackId` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT, `coverArtUrl` TEXT, `coverArtHqUrl` TEXT, `genre` TEXT, `releaseDate` TEXT, `label` TEXT, `shazamUrl` TEXT, `appleMusicUrl` TEXT, `spotifyUrl` TEXT, `isrc` TEXT, `youtubeVideoId` TEXT, `recognizedAt` INTEGER NOT NULL, `liked` INTEGER NOT NULL)",
    "CREATE TABLE `podcast` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `thumbnailUrl` TEXT, `channelId` TEXT, `bookmarkedAt` INTEGER, `lastUpdateTime` INTEGER NOT NULL, `libraryAddToken` TEXT, `libraryRemoveToken` TEXT, PRIMARY KEY(`id`))",
    "CREATE TABLE `format` (`id` TEXT NOT NULL, `itag` INTEGER NOT NULL, `mimeType` TEXT NOT NULL, `codecs` TEXT NOT NULL, `bitrate` INTEGER NOT NULL, `sampleRate` INTEGER, `contentLength` INTEGER NOT NULL, `loudnessDb` REAL, `perceptualLoudnessDb` REAL, `playbackUrl` TEXT, PRIMARY KEY(`id`))",
    "CREATE TABLE `set_video_id` (`videoId` TEXT NOT NULL, `setVideoId` TEXT, PRIMARY KEY(`videoId`))",
    "CREATE TABLE android_metadata (locale TEXT)",
    "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
]

# fake times (ms) around the end of November 2026
T = 1_795_900_000_000
MIN = 60_000

SONG_COLS = "id,title,duration,thumbnailUrl,albumId,albumName,explicit,liked,likedDate,totalPlayTime,inLibrary,dateDownload,isLocal,lyricsOffset,romanizeLyrics,isDownloaded,isUploaded,isVideo,isEpisode"


def song(con, sid, title, duration, liked=0, liked_date=None, in_library=None, downloaded=0, date_download=None, local=0,
         offset=0, romanize=1, album=None, explicit=0, video=0):
    con.execute(
        f"INSERT INTO song ({SONG_COLS}) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        (sid, title, duration, f"https://example.invalid/cover/{sid}.jpg", album[0] if album else None, album[1] if album else None,
         explicit, liked, liked_date, 0, in_library, date_download, local, offset, romanize, downloaded, 0, video, 0),
    )


def artist(con, aid, name, saved=None, local=0):
    con.execute("INSERT INTO artist (id,name,thumbnailUrl,channelId,lastUpdateTime,bookmarkedAt,isLocal,isPodcastChannel,cachedPageJson) VALUES (?,?,?,?,?,?,?,?,?)",
                (aid, name, None, aid if not local else None, T, saved, local, 0, '{"fake":true}'))


def link(con, sid, *artist_ids):
    for i, a in enumerate(artist_ids):
        con.execute("INSERT INTO song_artist_map (songId,artistId,position) VALUES (?,?,?)", (sid, a, i))


def playlist(con, pid, name, browse=None, editable=1, saved=None, created=None, count=None):
    con.execute("INSERT INTO playlist (id,name,browseId,createdAt,lastUpdateTime,isEditable,bookmarkedAt,remoteSongCount,thumbnailUrl,isLocal,isAutoSync) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                (pid, name, browse, created, created, editable, saved, count, None, 0, 0))


def entries(con, pid, positions):
    for sid, pos in positions:
        con.execute("INSERT INTO playlist_song_map (playlistId,songId,position,setVideoId) VALUES (?,?,?,?)", (pid, sid, pos, None))


def event(con, sid, ts, ms):
    con.execute("INSERT INTO event (songId,timestamp,playTime) VALUES (?,?,?)", (sid, ts, ms))


SYNCED = "\n".join([
    "[00:01.00]Baris satu palsu",
    "<Baris:1.000:1.400|satu:1.400:1.800|palsu:1.800:2.600>",
    "[00:03.00]Baris dua palsu",
    "<Baris:3.000:3.400|dua:3.400:3.800|palsu:3.800:4.600>",
    "[00:05.00]Baris tiga palsu",
])
PLAIN = "Teks palsu baris pertama\nTeks palsu baris kedua"


def build_v38(out):
    work = os.path.join(out, "_work")
    shutil.rmtree(work, ignore_errors=True)
    os.makedirs(work)
    path = os.path.join(work, "song.db")
    con = sqlite3.connect(path, isolation_level=None)
    con.execute("PRAGMA journal_mode=WAL")
    con.execute("PRAGMA wal_autocheckpoint=0")
    for ddl in V38_SCHEMA:
        con.execute(ddl)
    con.execute("PRAGMA user_version=38")
    con.execute("BEGIN")
    con.execute("INSERT INTO android_metadata VALUES ('id_ID')")
    con.execute("INSERT INTO room_master_table VALUES (42, 'fakefakefakefakefakefakefakefake')")
    artist(con, "UCfake00000000000000001", "Artis Satu", saved=T + 1 * MIN)
    artist(con, "UCfake00000000000000002", "Artis Dua")
    artist(con, "UCfake00000000000000003", "Artis Tiga")
    artist(con, "LAfakelocal1", "Penyanyi HP", local=1)
    song(con, "fakeSong001", "Lagu Satu", 200, liked=1, liked_date=T + 10 * MIN, in_library=T + 9 * MIN, album=("MPREb_fake01", "Album Palsu"))
    song(con, "fakeSong002", "Lagu Dua", -1, in_library=T + 20 * MIN)
    song(con, "fakeSong003", "Lagu Tiga", 180, in_library=T + 30 * MIN, downloaded=1, date_download=T + 31 * MIN)
    song(con, "fakeSong004", "Lagu Empat", 240)
    song(con, "fakeSong005", "Lagu Lima", 210, offset=300, romanize=0, explicit=1)
    song(con, "fakeSong007", "Lagu Tujuh", 150)
    song(con, "localfile01", "Rekaman Rumah", 95, liked=1, liked_date=T + 40 * MIN, in_library=T + 40 * MIN, local=1)
    link(con, "fakeSong001", "UCfake00000000000000001", "UCfake00000000000000002")
    link(con, "fakeSong002", "UCfake00000000000000002")
    link(con, "fakeSong003", "UCfake00000000000000003")
    link(con, "fakeSong004", "UCfake00000000000000001")
    link(con, "fakeSong005", "UCfake00000000000000003")
    link(con, "fakeSong007", "UCfake00000000000000002")
    link(con, "localfile01", "LAfakelocal1")
    con.execute("COMMIT")
    # the part above goes into the database file itself
    con.execute("PRAGMA wal_checkpoint(TRUNCATE)")

    # everything below stays in the write-ahead log only
    con.execute("BEGIN")
    song(con, "fakeSong006", "Lagu Enam", 199, liked=1, liked_date=T + 50 * MIN, in_library=T + 50 * MIN)
    link(con, "fakeSong006", "UCfake00000000000000001")
    con.execute("INSERT INTO album (id,playlistId,title,year,thumbnailUrl,themeColor,songCount,duration,explicit,lastUpdateTime,bookmarkedAt,likedDate,inLibrary,isLocal,isUploaded) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                ("MPREb_fake01", "OLAK5uy_fake01", "Album Palsu", 2025, "https://example.invalid/album/1.jpg", None, 10, 2000, 0, T, T + 2 * MIN, None, None, 0, 0))
    con.execute("INSERT INTO album (id,playlistId,title,year,thumbnailUrl,themeColor,songCount,duration,explicit,lastUpdateTime,bookmarkedAt,likedDate,inLibrary,isLocal,isUploaded) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                ("MPREb_fake02", None, "Album Tidak Disimpan", None, None, None, 5, 900, 0, T, None, None, None, 0, 0))
    con.execute("INSERT INTO album_artist_map (albumId,artistId,`order`) VALUES (?,?,?)", ("MPREb_fake01", "UCfake00000000000000001", 0))
    playlist(con, "LPfakeLocal1", "Favorit", saved=T + 3 * MIN, created=T + 3 * MIN)
    entries(con, "LPfakeLocal1", [("fakeSong003", 1), ("fakeSong001", 0), ("localfile01", 2)])
    playlist(con, "LPfakeLocal2", "Kosong", saved=T + 4 * MIN, created=T + 4 * MIN)
    playlist(con, "PLfakeOnline1", "Daftar Online", browse="VLPLfakeOnline1", editable=0, saved=T + 5 * MIN, created=T + 5 * MIN, count=40)
    entries(con, "PLfakeOnline1", [("fakeSong004", 0), ("fakeSong001", 1)])
    playlist(con, "PLfakeSeen", "Pernah Dilihat", browse="PLfakeSeen", editable=0)
    entries(con, "PLfakeSeen", [("fakeSong007", 0)])
    playlist(con, "LMfake", "Liked Music", browse="LM", editable=0, saved=T)
    event(con, "fakeSong005", T + 60 * MIN, 45_000)
    event(con, "fakeSong005", T + 70 * MIN, 200_000)
    event(con, "fakeSong005", T + 80 * MIN, 31_000)
    event(con, "fakeSong001", T + 90 * MIN, 120_000)
    event(con, "fakeSong001", T + 95 * MIN, 10_000)  # too short to be a play
    event(con, "localfile01", T + 100 * MIN, 60_000)
    con.execute("INSERT INTO playCount (song,year,month,count) VALUES (?,?,?,?)", ("fakeSong005", 2026, 11, 3))
    con.execute("INSERT INTO lyrics (id,lyrics,provider) VALUES (?,?,?)", ("fakeSong005", SYNCED, "BiniLyrics"))
    con.execute("INSERT INTO lyrics (id,lyrics,provider) VALUES (?,?,?)", ("fakeSong001", PLAIN, "LrcLib"))
    con.execute("INSERT INTO lyrics (id,lyrics,provider) VALUES (?,?,?)", ("fakeSong009", PLAIN, "Something Else"))
    con.execute("INSERT INTO search_history (query) VALUES ('cari palsu satu')")
    con.execute("INSERT INTO search_history (query) VALUES ('cari palsu dua')")
    con.execute("INSERT INTO recognition_history (trackId,title,artist,album,coverArtUrl,coverArtHqUrl,genre,releaseDate,label,shazamUrl,appleMusicUrl,spotifyUrl,isrc,youtubeVideoId,recognizedAt,liked) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                ("fake1", "Lagu Dikenali", "Artis Dua", None, "https://example.invalid/r.jpg", None, "Pop", "2025", None, None, None, None, "XX0000000001", "fakeSong007", T + 110 * MIN, 0))
    con.execute("INSERT INTO podcast (id,title,author,thumbnailUrl,channelId,bookmarkedAt,lastUpdateTime) VALUES (?,?,?,?,?,?,?)",
                ("MPSPfakePodcast1", "Siniar Palsu", "Penyiar", None, "UCfake00000000000000003", T + 6 * MIN, T))
    con.execute("INSERT INTO format (id,itag,mimeType,codecs,bitrate,sampleRate,contentLength,loudnessDb,perceptualLoudnessDb,playbackUrl) VALUES (?,?,?,?,?,?,?,?,?,?)",
                ("fakeSong001", 251, "audio/webm", "opus", 128000, 48000, 1000, 1.0, -8.0, None))
    con.execute("COMMIT")

    dest = os.path.join(out, "v38")
    shutil.rmtree(dest, ignore_errors=True)
    os.makedirs(dest)
    for suffix in ("", "-wal", "-shm"):
        shutil.copyfile(path + suffix, os.path.join(dest, "song.db" + suffix))
    con.close()
    shutil.rmtree(work, ignore_errors=True)

    # check: without its log the database file lacks the newer rows, with it they are there
    check = os.path.join(out, "_check")
    shutil.rmtree(check, ignore_errors=True)
    os.makedirs(check)
    shutil.copyfile(os.path.join(dest, "song.db"), os.path.join(check, "song.db"))
    c = sqlite3.connect(os.path.join(check, "song.db"))
    assert c.execute("SELECT COUNT(*) FROM song WHERE id = 'fakeSong006'").fetchone()[0] == 0
    assert c.execute("SELECT COUNT(*) FROM playlist").fetchone()[0] == 0
    c.close()
    for suffix in ("-wal", "-shm"):
        shutil.copyfile(os.path.join(dest, "song.db" + suffix), os.path.join(check, "song.db" + suffix))
    c = sqlite3.connect(os.path.join(check, "song.db"))
    assert c.execute("SELECT COUNT(*) FROM song WHERE id = 'fakeSong006'").fetchone()[0] == 1
    assert c.execute("SELECT COUNT(*) FROM playlist").fetchone()[0] == 5
    c.close()
    shutil.rmtree(check, ignore_errors=True)


OLD_SCHEMA = [
    "CREATE TABLE `song` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `duration` INTEGER NOT NULL, `thumbnailUrl` TEXT, `albumId` TEXT, `albumName` TEXT, `liked` INTEGER NOT NULL, `totalPlayTime` INTEGER NOT NULL, `inLibrary` INTEGER, PRIMARY KEY(`id`))",
    "CREATE TABLE `artist` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbnailUrl` TEXT, `bookmarkedAt` INTEGER, PRIMARY KEY(`id`))",
    "CREATE TABLE `song_artist_map` (`songId` TEXT NOT NULL, `artistId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`songId`, `artistId`))",
    "CREATE TABLE `playlist` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `browseId` TEXT, PRIMARY KEY(`id`))",
    "CREATE TABLE `playlist_song_map` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` TEXT NOT NULL, `songId` TEXT NOT NULL, `position` INTEGER NOT NULL)",
    "CREATE TABLE `event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `songId` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `playTime` INTEGER NOT NULL)",
    "CREATE TABLE `search_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `query` TEXT NOT NULL)",
]


def build_old(out):
    dest = os.path.join(out, "old")
    shutil.rmtree(dest, ignore_errors=True)
    os.makedirs(dest)
    con = sqlite3.connect(os.path.join(dest, "song.db"), isolation_level=None)
    con.execute("PRAGMA journal_mode=DELETE")
    for ddl in OLD_SCHEMA:
        con.execute(ddl)
    con.execute("PRAGMA user_version=20")
    con.execute("BEGIN")
    con.execute("INSERT INTO artist VALUES ('UCfakeOld000000000000001', 'Artis Lama', NULL, ?)", (T,))
    con.execute("INSERT INTO song VALUES ('fakeOld0001', 'Lagu Lama Satu', 190, NULL, NULL, NULL, 1, 0, ?)", (T + MIN,))
    # liked stored as text, as old releases did for flags added later
    con.execute("INSERT INTO song VALUES ('fakeOld0002', 'Lagu Lama Dua', -1, NULL, NULL, NULL, 'false', 0, NULL)")
    con.execute("INSERT INTO song_artist_map VALUES ('fakeOld0001', 'UCfakeOld000000000000001', 0)")
    con.execute("INSERT INTO song_artist_map VALUES ('fakeOld0002', 'UCfakeOld000000000000001', 0)")
    con.execute("INSERT INTO playlist VALUES ('LPfakeOld1', 'Daftar Lama', NULL)")
    con.execute("INSERT INTO playlist_song_map (playlistId,songId,position) VALUES ('LPfakeOld1', 'fakeOld0002', 0)")
    con.execute("INSERT INTO playlist_song_map (playlistId,songId,position) VALUES ('LPfakeOld1', 'fakeOld0001', 1)")
    # play times in seconds here (every value under an hour)
    con.execute("INSERT INTO event (songId,timestamp,playTime) VALUES ('fakeOld0001', ?, 95)", (T + 2 * MIN,))
    con.execute("INSERT INTO event (songId,timestamp,playTime) VALUES ('fakeOld0002', ?, 12)", (T + 3 * MIN,))
    con.execute("INSERT INTO search_history (query) VALUES ('cari lama')")
    con.execute("COMMIT")
    con.close()


def main():
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    build_v38(out)
    build_old(out)
    print("fixtures written to", out)


if __name__ == "__main__":
    main()
