package com.auvalys.music.feature.library

import com.auvalys.music.core.settings.Pref

enum class LibTab { ALL, PLAYLISTS, SONGS, ALBUMS, ARTISTS, PODCASTS }

enum class AllSort { ADDED, NAME, UPDATED }

enum class PlaylistSort { ADDED, NAME, COUNT, UPDATED }

enum class SongSort { ADDED, NAME, ARTIST, PLAY_TIME }

enum class SongFilter { LIKED, LIBRARY, UPLOADED, DOWNLOADED }

enum class AlbumSort { ADDED, NAME, ARTIST, YEAR, COUNT, LENGTH, PLAY_TIME }

enum class AlbumFilter { LIKED, LIBRARY, UPLOADED }

enum class ArtistSort { ADDED, NAME, COUNT, PLAY_TIME }

enum class ArtistFilter { LIKED, LIBRARY }

enum class PodcastFilter { EPISODES, CHANNELS, DOWNLOADED }

enum class GridSize { BIG, SMALL }

/** Order of the songs inside a local playlist. */
enum class EntrySort { CUSTOM, ADDED, NAME, ARTIST, PLAY_TIME }

enum class AddPosition { BEGINNING, END }

/** Settings of the Library tab, playlists and lists. Key names are permanent. */
object LibraryPrefs {
    /** Which tab opens first ("default library chip"). */
    val DefaultTab = Pref.enum("library_default_tab", LibTab.ALL)

    val AllSortBy = Pref.enum("library_all_sort", AllSort.ADDED)
    val AllDesc = Pref.bool("library_all_desc", true)
    val AllGrid = Pref.bool("library_all_grid", true)

    val PlaylistSortBy = Pref.enum("library_playlists_sort", PlaylistSort.ADDED)
    val PlaylistDesc = Pref.bool("library_playlists_desc", true)
    val PlaylistGrid = Pref.bool("library_playlists_grid", true)

    /** Shared by the Songs tab, Liked / Downloaded / Uploaded, Cached and downloaded episodes. */
    val SongSortBy = Pref.enum("library_songs_sort", SongSort.ADDED)
    val SongDesc = Pref.bool("library_songs_desc", true)
    val SongFilterBy = Pref.enum("library_songs_filter", SongFilter.LIKED)

    val AlbumSortBy = Pref.enum("library_albums_sort", AlbumSort.ADDED)
    val AlbumDesc = Pref.bool("library_albums_desc", true)
    val AlbumFilterBy = Pref.enum("library_albums_filter", AlbumFilter.LIKED)
    val AlbumGrid = Pref.bool("library_albums_grid", true)

    val ArtistSortBy = Pref.enum("library_artists_sort", ArtistSort.ADDED)
    val ArtistDesc = Pref.bool("library_artists_desc", true)
    val ArtistFilterBy = Pref.enum("library_artists_filter", ArtistFilter.LIKED)
    val ArtistGrid = Pref.bool("library_artists_grid", true)

    val PodcastFilterBy = Pref.enum("library_podcasts_filter", PodcastFilter.EPISODES)

    val Grid = Pref.enum("library_grid_size", GridSize.SMALL)

    val EntrySortBy = Pref.enum("playlists_entry_sort", EntrySort.CUSTOM)
    val EntryDesc = Pref.bool("playlists_entry_desc", true)
    /** Local playlists start locked: no drag handles and no swipe to remove. */
    val EditLocked = Pref.bool("playlists_edit_locked", true)
    val SwipeToRemove = Pref.bool("playlists_swipe_to_remove", false)
    val AddAt = Pref.enum("playlists_add_position", AddPosition.BEGINNING)

    val AddDialogSort = Pref.enum("playlists_add_dialog_sort", PlaylistSort.ADDED)
    val AddDialogDesc = Pref.bool("playlists_add_dialog_desc", true)


    /** "My Top N": 1-100. */
    val TopLength = Pref.int("library_top_length", 50)

    /*
     * Content filters that several areas read (Home, Search, Library). They are declared here with the names the
     * Content settings page should use; if that page picks other names, point these at them.
     */
    val HideExplicit = Pref.bool("content_hide_explicit", false)
    val HideVideoSongs = Pref.bool("content_hide_video_songs", false)
    val HideShorts = Pref.bool("content_hide_shorts", false)
}
