package com.auvalys.music.feature.lyrics.translate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.auvalys.music.R
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.graph
import com.auvalys.music.ui.icons.AuIcons
import com.auvalys.music.ui.settings.AuAlert
import com.auvalys.music.ui.settings.ChoiceDialog
import com.auvalys.music.ui.settings.DialogAction
import com.auvalys.music.ui.settings.InfoRow
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.TextInputDialog
import com.auvalys.music.ui.theme.Au
import com.auvalys.engine.lyrics.translate.DeepLFormality
import com.auvalys.engine.lyrics.translate.LyricsTranslator
import com.auvalys.engine.lyrics.translate.TranslateLanguages
import com.auvalys.engine.lyrics.translate.TranslateMode
import com.auvalys.engine.lyrics.translate.TranslateProvider
import java.util.Locale

/**
 * "Terjemahan lirik AI" (hub row "Lirik dan terjemahan"; spec settings.md 4.3): groups Penyedia, Kredensial API and
 * Mode terjemahan; info buttons on "Penyedia" and "Mode terjemahan".
 */
@Composable
internal fun TranslationSettings(scope: SettingsScope) {
    val context = LocalContext.current
    val graph = context.graph
    val prefs = graph.prefs
    val providerKey by prefs.state(TranslationPrefs.Provider)
    val provider = TranslateProvider.ofKey(providerKey)
    val baseUrl by prefs.state(TranslationPrefs.BaseUrl)
    val models by prefs.state(TranslationPrefs.Models)
    val mode by prefs.state(TranslationPrefs.Mode)
    val prompt by prefs.state(TranslationPrefs.Prompt)
    val language by prefs.state(TranslationPrefs.Language)
    val formality by prefs.state(TranslationPrefs.Formality)
    var keyVersion by remember { mutableIntStateOf(0) }
    val key = remember(provider, keyVersion) { TranslationKeys.get(context, provider) }
    val model = models.split('\n').firstOrNull { it.startsWith(provider.key + "=") }?.substringAfter('=') ?: provider.models.firstOrNull().orEmpty()
    var dialog by remember { mutableStateOf<String?>(null) }
    val notSet = stringResource(R.string.lyrics_tr_not_set)

    fun saveModel(m: String) {
        val others = models.split('\n').filter { it.isNotBlank() && !it.startsWith(provider.key + "=") }
        prefs.put(TranslationPrefs.Models, (others + (provider.key + "=" + m.trim())).joinToString("\n"))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(scope.screen.bottomPadding)) {
        SettingsSection(R.string.lyrics_tr_group_provider) {
            SettingsRow(
                stringResource(R.string.lyrics_tr_provider),
                providerName(provider),
                AuIcons.Explore,
                onClick = { dialog = "provider" },
                trailing = { InfoButton { dialog = "keys" } },
            )
            if (provider == TranslateProvider.CUSTOM) SettingsRow(stringResource(R.string.lyrics_tr_base_url), baseUrl.ifBlank { notSet }, AuIcons.Link, onClick = { dialog = "url" })
        }
        SettingsSection(R.string.lyrics_tr_group_key) {
            val bullets = if (key.isBlank()) notSet else "•".repeat(key.length.coerceAtMost(8))
            when {
                !provider.needsKey -> InfoRow(stringResource(R.string.lyrics_tr_ready), stringResource(R.string.lyrics_tr_google_ready), AuIcons.Check)
                provider == TranslateProvider.DEEPL -> {
                    SettingsRow(stringResource(R.string.lyrics_tr_deepl_key), icon = AuIcons.Key, onClick = { dialog = "key" }, value = bullets)
                    SettingsRow(stringResource(R.string.lyrics_tr_formality), icon = AuIcons.Tune, onClick = { dialog = "formality" }, value = formalityName(formality))
                }
                else -> {
                    SettingsRow(stringResource(R.string.lyrics_tr_key), icon = AuIcons.Key, onClick = { dialog = "key" }, value = bullets)
                    SettingsRow(stringResource(R.string.lyrics_tr_model), model.ifBlank { notSet }, AuIcons.DiscoverTune, onClick = { dialog = "model" })
                }
            }
        }
        SettingsSection(R.string.lyrics_tr_group_mode) {
            if (provider != TranslateProvider.DEEPL) {
                SettingsRow(
                    stringResource(R.string.lyrics_tr_mode),
                    stringResource(if (mode == TranslateMode.TRANSCRIPTION) R.string.lyrics_tr_mode_transcription else R.string.lyrics_tr_mode_translation),
                    AuIcons.Language,
                    onClick = { dialog = "mode" },
                    trailing = { InfoButton { dialog = "mode_info" } },
                )
                SettingsRow(
                    stringResource(R.string.lyrics_tr_prompt),
                    if (prompt.isBlank()) stringResource(R.string.lyrics_tr_prompt_default) else prompt.replace('\n', ' ').let { if (it.length > 60) it.take(60) + "…" else it },
                    AuIcons.Edit,
                    onClick = { dialog = "prompt" },
                )
            }
            val shownLang = language.ifBlank { TranslateLanguages.fromLocale(Locale.getDefault().language, Locale.getDefault().country) }
            SettingsRow(stringResource(R.string.lyrics_tr_language), icon = AuIcons.Globe, onClick = { dialog = "language" }, value = TranslateLanguages.nameOf(shownLang))
        }
        Spacer(Modifier.height(16.dp))
    }

    val close = { dialog = null }
    when (dialog) {
        "provider" ->
            ChoiceDialog(stringResource(R.string.lyrics_tr_provider), TranslateProvider.entries.toList(), provider, { providerName(it) }, onPick = {
                prefs.put(TranslationPrefs.Provider, it.key)
                // a new provider starts with its first model
                val others = models.split('\n').filter { l -> l.isNotBlank() && !l.startsWith(it.key + "=") }
                prefs.put(TranslationPrefs.Models, (others + (it.key + "=" + it.models.firstOrNull().orEmpty())).joinToString("\n"))
            }, onDismiss = close)
        "keys" -> KeysDialog(close)
        "url" ->
            TextInputDialog(stringResource(R.string.lyrics_tr_base_url), baseUrl, { prefs.put(TranslationPrefs.BaseUrl, it.trim()) }, close, icon = AuIcons.Link, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
        "key" ->
            TextInputDialog(
                stringResource(if (provider == TranslateProvider.DEEPL) R.string.lyrics_tr_deepl_key else R.string.lyrics_tr_key),
                key,
                {
                    TranslationKeys.set(context, provider, it.trim())
                    keyVersion++
                },
                close,
                icon = AuIcons.Key,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
        "model" -> {
            val custom = stringResource(R.string.lyrics_tr_custom)
            ChoiceDialog(stringResource(R.string.lyrics_tr_model), provider.models + custom, model.takeIf { it in provider.models } ?: custom, { it }, onPick = {
                if (it == custom) dialog = "model_custom" else saveModel(it)
            }, onDismiss = { if (dialog == "model") dialog = null })
        }
        "model_custom" -> TextInputDialog(stringResource(R.string.lyrics_tr_model), model, { if (it.isNotBlank()) saveModel(it) }, close, icon = AuIcons.DiscoverTune)
        "formality" ->
            ChoiceDialog(stringResource(R.string.lyrics_tr_formality), DeepLFormality.entries.toList(), formality, { formalityName(it) }, onPick = { prefs.put(TranslationPrefs.Formality, it) }, onDismiss = close)
        "mode" ->
            ChoiceDialog(stringResource(R.string.lyrics_tr_mode), listOf(TranslateMode.TRANSLATION, TranslateMode.TRANSCRIPTION), mode, {
                stringResource(if (it == TranslateMode.TRANSCRIPTION) R.string.lyrics_tr_mode_transcription else R.string.lyrics_tr_mode_translation)
            }, onPick = { prefs.put(TranslationPrefs.Mode, it) }, onDismiss = close)
        "mode_info" -> ModeInfoDialog(close)
        "prompt" -> {
            val default = remember(mode) { LyricsTranslator(graph.http).defaultPrompt(mode) }
            TextInputDialog(
                stringResource(R.string.lyrics_tr_prompt),
                prompt.ifBlank { default },
                { p -> prefs.put(TranslationPrefs.Prompt, if (p.trim() == default.trim()) "" else p) },
                close,
                icon = AuIcons.Edit,
                singleLine = false,
                maxLines = 12,
                extraReset = if (prompt.isNotBlank()) ({ prefs.put(TranslationPrefs.Prompt, ""); dialog = null }) else null,
            )
        }
        "language" ->
            ChoiceDialog(stringResource(R.string.lyrics_tr_language), TranslateLanguages.all.map { it.first }, language.ifBlank { TranslateLanguages.fromLocale(Locale.getDefault().language, Locale.getDefault().country) }, {
                TranslateLanguages.nameOf(it)
            }, onPick = { prefs.put(TranslationPrefs.Language, it) }, onDismiss = close)
    }
}

/** The small 20 dp info button that sits at the right of a row instead of the chevron. */
@Composable
private fun InfoButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) { Icon(AuIcons.Info, null, tint = Au.colors.muted, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun providerName(p: TranslateProvider): String =
    when (p) {
        TranslateProvider.GOOGLE -> stringResource(R.string.lyrics_tr_google_name)
        TranslateProvider.XAI -> "XAi"
        TranslateProvider.CUSTOM -> stringResource(R.string.lyrics_tr_custom)
        else -> p.displayName
    }

@Composable
private fun formalityName(f: DeepLFormality): String =
    stringResource(
        when (f) {
            DeepLFormality.DEFAULT -> R.string.lyrics_tr_formality_default
            DeepLFormality.MORE -> R.string.lyrics_tr_formality_more
            DeepLFormality.LESS -> R.string.lyrics_tr_formality_less
        },
    )

/** "Dapatkan kunci API": one paragraph per provider with its web address as an underlined link. */
@Composable
private fun KeysDialog(onDismiss: () -> Unit) {
    val c = Au.colors
    val google = stringResource(R.string.lyrics_tr_keys_google)
    val links =
        listOf(
            "OpenRouter" to "https://openrouter.ai/keys",
            "OpenAI" to "https://platform.openai.com/api-keys",
            "Perplexity" to "https://www.perplexity.ai/settings/api",
            "Claude" to "https://console.anthropic.com/settings/keys",
            "Gemini" to "https://aistudio.google.com/apikey",
            "XAi" to "https://console.x.ai",
            "Mistral" to "https://console.mistral.ai/api-keys",
            "Inception" to "https://platform.inceptionlabs.ai",
            "DeepL" to "https://www.deepl.com/pro-api",
        )
    val keyText = stringResource(R.string.lyrics_tr_keys_line)
    AuAlert(stringResource(R.string.lyrics_tr_where_keys), null, listOf(DialogAction(stringResource(R.string.look_ok), main = true) {}), onDismiss, icon = AuIcons.Info) {
        // the alert already scrolls its content: no scroll of its own here (nested scrolling crashes)
        Column {
            Text(google, style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = c.text)
            for ((name, url) in links) {
                Spacer(Modifier.height(8.dp))
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("$name: ") }
                        append(keyText.format(name) + " ")
                        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = c.accent, textDecoration = TextDecoration.Underline)))) {
                            append(url.removePrefix("https://"))
                        }
                    },
                    style = Au.type.small.copy(fontWeight = FontWeight.Normal),
                    color = c.text,
                )
            }
        }
    }
}

/** "Mode terjemahan" info: two short headed paragraphs. */
@Composable
private fun ModeInfoDialog(onDismiss: () -> Unit) {
    val c = Au.colors
    AuAlert(stringResource(R.string.lyrics_tr_mode), null, listOf(DialogAction(stringResource(R.string.look_ok), main = true) {}), onDismiss, icon = AuIcons.Info) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(stringResource(R.string.lyrics_tr_mode_translation) + ": ") }
                append(stringResource(R.string.lyrics_tr_mode_info_translation))
            },
            style = Au.type.small.copy(fontWeight = FontWeight.Normal),
            color = c.text,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(stringResource(R.string.lyrics_tr_mode_transcription) + ": ") }
                append(stringResource(R.string.lyrics_tr_mode_info_transcription))
            },
            style = Au.type.small.copy(fontWeight = FontWeight.Normal),
            color = c.text,
        )
    }
}
