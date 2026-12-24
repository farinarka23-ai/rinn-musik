package com.auvalys.music.feature.lyrics.translate

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.settings.Pref
import com.auvalys.music.feature.lyrics.LyricsIcons
import com.auvalys.music.feature.lyrics.LyricsRepository
import com.auvalys.music.feature.lyrics.SongLyrics
import com.auvalys.engine.lyrics.translate.DeepLFormality
import com.auvalys.engine.lyrics.translate.LyricsTranslator
import com.auvalys.engine.lyrics.translate.TranslateError
import com.auvalys.engine.lyrics.translate.TranslateLanguages
import com.auvalys.engine.lyrics.translate.TranslateMode
import com.auvalys.engine.lyrics.translate.TranslateProgress
import com.auvalys.engine.lyrics.translate.TranslateProvider
import com.auvalys.engine.lyrics.translate.TranslateRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.Locale

/** Progress of a lyrics translation; line lists are aligned with the lines of the lyrics document. */
sealed interface TranslationEvent {
    /** Lines that arrived so far (AI providers stream; null = not yet). */
    data class Partial(val lines: List<String?>) : TranslationEvent

    /** Finished and stored with the song. */
    data class Done(val lines: List<String?>) : TranslationEvent

    data class Failed(val error: TranslationError) : TranslationEvent
}

enum class TranslationError { KEY_REQUIRED, NO_LYRICS, EMPTY, LANGUAGE_REQUIRED, FAILED, UNREACHABLE, UNKNOWN }

/** The translation target the user chose: language code and "translation" / "transcription". */
data class TranslationTarget(val language: String, val mode: String)

/** Translation settings (26.4). API keys are not here: they stay in a private store outside the backup. */
object TranslationPrefs {
    val Provider = Pref.string("lyrics_tr_provider", TranslateProvider.GOOGLE.key)
    val BaseUrl = Pref.string("lyrics_tr_base_url", "")

    /** Model per provider, "provider=model" joined with "\n". */
    val Models = Pref.string("lyrics_tr_models", "")
    val Mode = Pref.enum("lyrics_tr_mode", TranslateMode.TRANSLATION)
    val Prompt = Pref.string("lyrics_tr_prompt", "")

    /** Empty = the phone's language. */
    val Language = Pref.string("lyrics_tr_language", "")
    val Formality = Pref.enum("lyrics_tr_deepl_formality", DeepLFormality.DEFAULT)
}

/** API keys of the translation services, in their own private file (never in backups, DECISIONS 2). */
object TranslationKeys {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("lyrics_secrets", Context.MODE_PRIVATE)

    fun get(context: Context, provider: TranslateProvider): String = prefs(context).getString("key_" + provider.key, "").orEmpty()

    fun set(context: Context, provider: TranslateProvider, key: String) {
        prefs(context).edit().putString("key_" + provider.key, key.trim()).apply()
    }
}

/** AI lyrics translation (16.13, settings 26.4). Used by the lyrics menu switch and the lyrics view. */
object LyricsTranslation {
    @Volatile private var translator: LyricsTranslator? = null

    private fun translator(graph: AppGraph): LyricsTranslator =
        translator ?: synchronized(this) { translator ?: LyricsTranslator(graph.http).also { translator = it } }

    fun provider(graph: AppGraph): TranslateProvider = TranslateProvider.ofKey(graph.prefs.now(TranslationPrefs.Provider))

    fun model(graph: AppGraph, provider: TranslateProvider): String =
        graph.prefs.now(TranslationPrefs.Models).split('\n').firstOrNull { it.startsWith(provider.key + "=") }?.substringAfter('=')
            ?: provider.models.firstOrNull().orEmpty()

    fun language(graph: AppGraph): String =
        graph.prefs.now(TranslationPrefs.Language).ifBlank { TranslateLanguages.fromLocale(Locale.getDefault().language, Locale.getDefault().country) }

    /** True when the chosen provider can be used (Google needs nothing; the others need a key). */
    fun ready(graph: AppGraph): Boolean {
        val p = provider(graph)
        return !p.needsKey || TranslationKeys.get(graph.app, p).isNotBlank()
    }

    fun target(graph: AppGraph): TranslationTarget {
        val p = provider(graph)
        val mode = if (p == TranslateProvider.DEEPL) TranslateMode.TRANSLATION else graph.prefs.now(TranslationPrefs.Mode)
        return TranslationTarget(language(graph), mode.name.lowercase())
    }

    /** Translates [lyrics] and stores the result with the song (blank lines skipped, mapped back line by line). */
    fun translate(graph: AppGraph, lyrics: SongLyrics): Flow<TranslationEvent> =
        flow {
            val p = provider(graph)
            val target = target(graph)
            val lang = target.language
            val req =
                TranslateRequest(
                    provider = p,
                    apiKey = TranslationKeys.get(graph.app, p),
                    baseUrl = graph.prefs.now(TranslationPrefs.BaseUrl),
                    model = model(graph, p),
                    language = lang,
                    languageName = TranslateLanguages.nameOf(lang),
                    mode = if (target.mode == "transcription") TranslateMode.TRANSCRIPTION else TranslateMode.TRANSLATION,
                    systemPrompt = graph.prefs.now(TranslationPrefs.Prompt),
                    formality = graph.prefs.now(TranslationPrefs.Formality),
                )
            val texts = lyrics.doc.lines.map { if (it.background) "" else it.text }
            translator(graph).translate(texts, req).collect { e ->
                when (e) {
                    is TranslateProgress.Partial -> emit(TranslationEvent.Partial(e.lines))
                    is TranslateProgress.Done -> {
                        LyricsRepository.get(graph).setTranslation(lyrics.songId, e.lines.map { it.orEmpty() }, target.language, target.mode)
                        emit(TranslationEvent.Done(e.lines))
                    }
                    is TranslateProgress.Failed -> emit(TranslationEvent.Failed(e.error.toApp()))
                }
            }
        }

    private fun TranslateError.toApp(): TranslationError =
        when (this) {
            TranslateError.KEY_REQUIRED -> TranslationError.KEY_REQUIRED
            TranslateError.NO_LYRICS -> TranslationError.NO_LYRICS
            TranslateError.EMPTY -> TranslationError.EMPTY
            TranslateError.LANGUAGE_REQUIRED -> TranslationError.LANGUAGE_REQUIRED
            TranslateError.FAILED -> TranslationError.FAILED
            TranslateError.UNREACHABLE -> TranslationError.UNREACHABLE
            TranslateError.UNKNOWN -> TranslationError.UNKNOWN
        }

    const val PAGE_ID = "lyrics_translation"

    /** The "Terjemahan lirik AI" settings page. */
    fun settingsPage(): SettingsPage =
        SettingsPage(
            id = PAGE_ID,
            group = SettingsGroup.LYRICS,
            title = R.string.lyrics_tr_title,
            icon = LyricsIcons.Translate,
            order = 20,
            entries =
                com.auvalys.music.core.feature.settingsEntries {
                    group(R.string.lyrics_tr_group_provider) {
                        row(R.string.lyrics_tr_provider)
                        row(R.string.lyrics_tr_base_url)
                    }
                    group(R.string.lyrics_tr_group_key) {
                        row(R.string.lyrics_tr_key)
                        row(R.string.lyrics_tr_model)
                        row(R.string.lyrics_tr_formality)
                    }
                    group(R.string.lyrics_tr_group_mode) {
                        row(R.string.lyrics_tr_mode)
                        row(R.string.lyrics_tr_prompt)
                        row(R.string.lyrics_tr_language)
                    }
                },
        ) { scope -> TranslationSettings(scope) }
}
