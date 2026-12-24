package com.auvalys.engine.lyrics.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Translation services (16.13). [models] are only suggestions; any model name can be typed. */
enum class TranslateProvider(val key: String, val displayName: String, val endpoint: String, val models: List<String>, val kind: Kind) {
    GOOGLE("google", "Google Translate", "https://translate.googleapis.com/translate_a/single", emptyList(), Kind.GOOGLE),
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1/chat/completions", listOf("google/gemini-2.5-flash-lite", "google/gemini-2.5-flash", "openai/gpt-5-mini", "anthropic/claude-haiku-5-5"), Kind.OPENAI),
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1/chat/completions", listOf("gpt-5-mini", "gpt-5", "gpt-5-nano"), Kind.OPENAI),
    PERPLEXITY("perplexity", "Perplexity", "https://api.perplexity.ai/chat/completions", listOf("sonar", "sonar-pro"), Kind.OPENAI),
    CLAUDE("claude", "Claude", "https://api.anthropic.com/v1/messages", listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"), Kind.ANTHROPIC),
    GEMINI("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", listOf("gemini-flash-latest", "gemini-pro-latest"), Kind.OPENAI),
    XAI("xai", "xAI", "https://api.x.ai/v1/chat/completions", listOf("grok-4", "grok-3-mini"), Kind.OPENAI),
    MISTRAL("mistral", "Mistral", "https://api.mistral.ai/v1/chat/completions", listOf("mistral-large-latest", "mistral-medium-latest", "mistral-small-latest", "mistral-tiny-latest"), Kind.OPENAI),
    INCEPTION("inception", "Inception", "https://api.inceptionlabs.ai/v1/chat/completions", listOf("mercury-2"), Kind.OPENAI),
    DEEPL("deepl", "DeepL", "https://api.deepl.com/v2/translate", emptyList(), Kind.DEEPL),
    CUSTOM("custom", "Custom", "", emptyList(), Kind.OPENAI),
    ;

    enum class Kind { GOOGLE, OPENAI, ANTHROPIC, DEEPL }

    val needsKey: Boolean get() = kind != Kind.GOOGLE

    companion object {
        fun ofKey(key: String?): TranslateProvider = entries.firstOrNull { it.key == key } ?: GOOGLE
    }
}

enum class TranslateMode { TRANSLATION, TRANSCRIPTION }

enum class DeepLFormality { DEFAULT, MORE, LESS }

enum class TranslateError { KEY_REQUIRED, NO_LYRICS, EMPTY, LANGUAGE_REQUIRED, FAILED, UNREACHABLE, UNKNOWN }

/** Which address a translation request may go to (security audit SEC-08). */
object TranslateEndpoint {
    /**
     * [url] trimmed when it is an https address, else null. A custom base URL (typed by hand, or carried by a restored
     * backup) that says `http://` is refused here, at the point of use, so the API key and the lyrics never go out in
     * clear text, whatever the platform's own cleartext policy says.
     */
    fun secure(url: String): String? {
        val u = url.trim()
        return u.takeIf { it.length > "https://".length && it.startsWith("https://", ignoreCase = true) && it.none(Char::isWhitespace) }
    }
}

data class TranslateRequest(
    val provider: TranslateProvider,
    val apiKey: String = "",
    /** Custom provider only. */
    val baseUrl: String = "",
    val model: String = "",
    /** Target language code ("id", "en", "ja", "zh-TW", ...). */
    val language: String,
    /** The language's name for AI prompts ("Bahasa Indonesia"). */
    val languageName: String,
    val mode: TranslateMode = TranslateMode.TRANSLATION,
    /** The user's system prompt; blank = the default. */
    val systemPrompt: String = "",
    val formality: DeepLFormality = DeepLFormality.DEFAULT,
)

sealed interface TranslateProgress {
    /** Lines so far, aligned with the input (null = not yet). */
    data class Partial(val lines: List<String?>) : TranslateProgress

    data class Done(val lines: List<String?>) : TranslateProgress

    data class Failed(val error: TranslateError) : TranslateProgress
}

/**
 * Translates lyrics line by line (16.13): Google's free endpoint, OpenAI-style chat completions (streamed), Anthropic's
 * own Messages API (streamed) and DeepL. Blank lines are skipped and the results mapped back to their lines.
 */
class LyricsTranslator(base: OkHttpClient, private val appName: String = APP_NAME, private val referer: String = REFERER) {
    companion object {
        /** The name the app gives itself to the translation services. */
        const val APP_NAME = "Auvalys"

        /** The app's site, sent as the referer to OpenAI-style services (auvalys.id, not bought yet). */
        const val REFERER = "https://auvalys.id/"
    }

    private val googleClient = base.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val aiClient = base.newBuilder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS).build()
    private val streamClient = base.newBuilder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonType = "application/json".toMediaType()

    fun translate(lines: List<String>, req: TranslateRequest): Flow<TranslateProgress> =
        channelFlow {
            if (lines.isEmpty()) {
                send(TranslateProgress.Failed(TranslateError.NO_LYRICS))
                return@channelFlow
            }
            val wanted = lines.indices.filter { lines[it].isNotBlank() }
            if (wanted.isEmpty()) {
                send(TranslateProgress.Failed(TranslateError.EMPTY))
                return@channelFlow
            }
            if (req.language.isBlank()) {
                send(TranslateProgress.Failed(TranslateError.LANGUAGE_REQUIRED))
                return@channelFlow
            }
            if (req.provider.needsKey && req.apiKey.isBlank()) {
                send(TranslateProgress.Failed(TranslateError.KEY_REQUIRED))
                return@channelFlow
            }
            val texts = wanted.map { lines[it].trim() }
            fun mapBack(out: List<String?>): List<String?> {
                val full = arrayOfNulls<String>(lines.size)
                for ((k, i) in wanted.withIndex()) full[i] = out.getOrNull(k)
                return full.toList()
            }
            val result: Result =
                try {
                    when (req.provider.kind) {
                        TranslateProvider.Kind.GOOGLE -> google(texts, req)
                        TranslateProvider.Kind.DEEPL -> deepl(texts, req)
                        TranslateProvider.Kind.ANTHROPIC -> anthropic(texts, req) { partial -> send(TranslateProgress.Partial(mapBack(partial))) }
                        TranslateProvider.Kind.OPENAI -> openAi(texts, req) { partial -> send(TranslateProgress.Partial(mapBack(partial))) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Result.Fail(TranslateError.UNREACHABLE)
                } catch (e: Exception) {
                    Result.Fail(TranslateError.UNKNOWN)
                }
            when (result) {
                is Result.Ok -> send(TranslateProgress.Done(mapBack(result.lines)))
                is Result.Fail -> send(TranslateProgress.Failed(result.error))
            }
        }

    private sealed interface Result {
        data class Ok(val lines: List<String?>) : Result

        data class Fail(val error: TranslateError) : Result
    }

    // ---- Google (free) ---------------------------------------------------------------------------------------------

    private fun googleLang(code: String): String {
        val c = code.trim()
        return when {
            c.equals("zh", true) || c.equals("zh-CN", true) || c.equals("zh-Hans", true) -> "zh-CN"
            c.equals("zh-TW", true) || c.equals("zh-Hant", true) -> "zh-TW"
            c.equals("he", true) -> "iw"
            c.equals("in", true) -> "id"
            else -> c
        }
    }

    /** One request per line, 6 at a time, 3 tries each; a failed line keeps its original text. */
    private suspend fun google(texts: List<String>, req: TranslateRequest): Result {
        val sem = Semaphore(6)
        var failures = 0
        val out =
            coroutineScope {
                texts.map { line ->
                    async {
                        sem.withPermit {
                            val r = googleLine(line, googleLang(req.language), req.mode == TranslateMode.TRANSCRIPTION)
                            if (r == null) {
                                synchronized(this@LyricsTranslator) { failures++ }
                                line
                            } else {
                                r
                            }
                        }
                    }
                }.awaitAll()
            }
        if (failures == texts.size) return Result.Fail(TranslateError.UNREACHABLE)
        return Result.Ok(out)
    }

    private suspend fun googleLine(line: String, target: String, romanize: Boolean): String? {
        val url =
            "https://translate.googleapis.com/translate_a/single".toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("client", "gtx")
                .addQueryParameter("sl", "auto")
                .addQueryParameter("tl", target)
                .addQueryParameter("dt", if (romanize) "rm" else "t")
                .apply { if (romanize) addQueryParameter("dt", "t") }
                .addQueryParameter("q", line)
                .build()
        for (attempt in 0 until 3) {
            if (attempt > 0) delay(300L * attempt)
            val body =
                try {
                    get(googleClient, Request.Builder().url(url).header("User-Agent", "$appName (Android)").build())
                } catch (e: IOException) {
                    null
                } ?: continue
            val parsed = parseGoogle(body, romanize)
            if (parsed != null) return parsed
        }
        return null
    }

    /** Google's answer: [[["translated","original",...],...,[null,null,"target translit","source translit"]],...]. */
    internal fun parseGoogle(body: String, romanize: Boolean): String? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: return null
        val sentences = root.getOrNull(0) as? JsonArray ?: return null
        if (romanize) {
            for (s in sentences) {
                val a = s as? JsonArray ?: continue
                val first = a.getOrNull(0)
                if (first is JsonPrimitive && first.contentOrNull == null || first == null || first.toString() == "null") {
                    (a.getOrNull(3) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
            return null
        }
        val sb = StringBuilder()
        for (s in sentences) {
            val a = s as? JsonArray ?: continue
            val t = (a.getOrNull(0) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: continue
            sb.append(t)
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }

    // ---- DeepL -------------------------------------------------------------------------------------------------------

    private fun deeplLang(code: String): String {
        val c = code.trim().uppercase()
        return when {
            c == "EN" -> "EN-US"
            c == "EN-GB" || c == "EN-US" -> c
            c == "PT" || c == "PT-BR" -> "PT-BR"
            c == "PT-PT" -> "PT-PT"
            c.startsWith("ZH") -> "ZH"
            c == "IN" -> "ID"
            else -> c.substringBefore('-')
        }
    }

    private suspend fun deepl(texts: List<String>, req: TranslateRequest): Result {
        val host = if (req.apiKey.trim().endsWith(":fx")) "https://api-free.deepl.com/v2/translate" else "https://api.deepl.com/v2/translate"
        val body =
            buildJsonObject {
                putJsonArray("text") { texts.forEach { add(it) } }
                put("target_lang", deeplLang(req.language))
                put("preserve_formatting", true)
                when (req.formality) {
                    DeepLFormality.MORE -> put("formality", "prefer_more")
                    DeepLFormality.LESS -> put("formality", "prefer_less")
                    DeepLFormality.DEFAULT -> {}
                }
            }
        for (attempt in 0 until 3) {
            if (attempt > 0) delay(1000L * attempt)
            val request =
                Request.Builder().url(host).post(body.toString().toRequestBody(jsonType))
                    .header("Authorization", "DeepL-Auth-Key " + req.apiKey.trim())
                    .header("User-Agent", "$appName (Android)")
                    .build()
            val text =
                try {
                    post(aiClient, request)
                } catch (e: HttpError) {
                    if (e.code == 401 || e.code == 403) return Result.Fail(TranslateError.KEY_REQUIRED)
                    if (e.code in 400..499 && e.code != 429) return Result.Fail(TranslateError.FAILED)
                    null
                } catch (e: IOException) {
                    null
                } ?: continue
            val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: continue
            val list = (root["translations"] as? JsonArray)?.map { (it as? JsonObject)?.get("text")?.let { t -> (t as? JsonPrimitive)?.contentOrNull } }
            if (list != null) return Result.Ok(pad(list, texts.size))
        }
        return Result.Fail(TranslateError.UNREACHABLE)
    }

    // ---- AI providers ------------------------------------------------------------------------------------------------

    fun defaultPrompt(mode: TranslateMode): String =
        if (mode == TranslateMode.TRANSLATION) {
            "You translate song lyrics into {language}.\n" +
                "Translate every line so it reads naturally and could be sung, keeping the meaning, the mood and the images.\n" +
                "Keep names, places and made-up words as they are.\n" +
                "Line N of your answer is the translation of line N of the input.\n" +
                "Return exactly {count} lines, never merge or split lines, and add no notes.\n" +
                "Answer only with JSON: {\"lines\": [\"...\"]}."
        } else {
            "You write how song lyrics are pronounced, using the script of {language}.\n" +
                "Do not translate: write the sound of each line as a speaker of {language} would spell it.\n" +
                "Line N of your answer is the pronunciation of line N of the input.\n" +
                "Return exactly {count} lines, never merge or split lines, and add no notes.\n" +
                "Answer only with JSON: {\"lines\": [\"...\"]}."
        }

    private fun systemPrompt(req: TranslateRequest, count: Int): String {
        val base = req.systemPrompt.takeIf { it.isNotBlank() } ?: defaultPrompt(req.mode)
        return base.replace("{language}", req.languageName.ifBlank { req.language }).replace("{count}", count.toString())
    }

    private fun userText(texts: List<String>): String = buildJsonObject { putJsonArray("lines") { texts.forEach { add(it) } } }.toString()

    private val schema =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") { putJsonObject("lines") { put("type", "array"); putJsonObject("items") { put("type", "string") } } }
            putJsonArray("required") { add("lines") }
            put("additionalProperties", false)
        }

    private suspend fun openAi(texts: List<String>, req: TranslateRequest, partial: suspend (List<String?>) -> Unit): Result {
        // https only, also for a custom base URL (SEC-08): the key and the lyrics never go out in clear text
        val url = TranslateEndpoint.secure(if (req.provider == TranslateProvider.CUSTOM) req.baseUrl else req.provider.endpoint)
            ?: return Result.Fail(TranslateError.FAILED)
        val streaming = req.provider != TranslateProvider.CUSTOM
        val isOpenAi = url.contains("api.openai.com")
        fun body(withFormat: Boolean) =
            buildJsonObject {
                put("model", req.model.ifBlank { req.provider.models.firstOrNull().orEmpty() })
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", systemPrompt(req, texts.size))
                    }
                    addJsonObject {
                        put("role", "user")
                        put("content", userText(texts))
                    }
                }
                if (!isOpenAi) {
                    put("temperature", 0.3)
                    put("max_tokens", texts.size * 100)
                }
                if (withFormat) {
                    putJsonObject("response_format") {
                        put("type", "json_schema")
                        putJsonObject("json_schema") {
                            put("name", "lyrics_translation")
                            put("strict", true)
                            put("schema", schema)
                        }
                    }
                }
                if (streaming) put("stream", true)
            }
        fun request(b: JsonObject) =
            Request.Builder().url(url).post(b.toString().toRequestBody(jsonType))
                .header("Authorization", "Bearer " + req.apiKey.trim())
                .header("HTTP-Referer", referer)
                .header("X-Title", appName)
                .header("User-Agent", "$appName (Android)")
                .build()
        var withFormat = true
        val attempts = if (streaming) 2 else 3
        for (attempt in 0 until attempts) {
            if (attempt > 0 && !streaming) delay(1000L * attempt)
            try {
                val text =
                    if (streaming) {
                        val sb = StringBuilder()
                        sse(streamClient, request(body(withFormat))) { data ->
                            if (data == "[DONE]") return@sse
                            val o = runCatching { json.parseToJsonElement(data) }.getOrNull() as? JsonObject ?: return@sse
                            val delta = ((o["choices"] as? JsonArray)?.getOrNull(0) as? JsonObject)?.get("delta") as? JsonObject
                            val piece = (delta?.get("content") as? JsonPrimitive)?.contentOrNull ?: return@sse
                            sb.append(piece)
                            partial(pad(partialLines(sb.toString()), texts.size))
                        }
                        sb.toString()
                    } else {
                        val raw = post(aiClient, request(body(withFormat)))
                        val o = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
                        val msg = ((o?.get("choices") as? JsonArray)?.getOrNull(0) as? JsonObject)?.get("message") as? JsonObject
                        (msg?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty()
                    }
                val lines = parseLines(text) ?: continue
                return Result.Ok(pad(lines, texts.size))
            } catch (e: HttpError) {
                when {
                    e.code == 401 || e.code == 403 -> return Result.Fail(TranslateError.KEY_REQUIRED)
                    // some services do not know structured answers: ask again without them
                    e.code == 400 && withFormat -> withFormat = false
                    e.code in 400..499 && e.code != 429 -> return Result.Fail(TranslateError.FAILED)
                }
            } catch (e: IOException) {
                if (attempt == attempts - 1) return Result.Fail(TranslateError.UNREACHABLE)
            }
        }
        return Result.Fail(TranslateError.FAILED)
    }

    /** Anthropic's own Messages API, streamed. */
    private suspend fun anthropic(texts: List<String>, req: TranslateRequest, partial: suspend (List<String?>) -> Unit): Result {
        val model = req.model.ifBlank { req.provider.models.first() }
        // refusals fall back on the server for the models that support it
        val fallbacks = model == "claude-opus-5-5" || model == "claude-sonnet-5-5" || model.startsWith("claude-fable-")
        fun body(structured: Boolean) =
            buildJsonObject {
                put("model", model)
                put("max_tokens", (texts.size * 100).coerceIn(1024, 16_000))
                put("system", systemPrompt(req, texts.size))
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "user")
                        put("content", userText(texts))
                    }
                }
                put("stream", true)
                if (structured) {
                    putJsonObject("output_config") {
                        put("effort", "low")
                        putJsonObject("format") {
                            put("type", "json_schema")
                            put("schema", schema)
                        }
                    }
                }
                if (fallbacks) put("fallbacks", "default")
            }
        var structured = true
        for (attempt in 0 until 2) {
            val request =
                Request.Builder().url(TranslateProvider.CLAUDE.endpoint).post(body(structured).toString().toRequestBody(jsonType))
                    .header("x-api-key", req.apiKey.trim())
                    .header("anthropic-version", "2026-10-21")
                    .header("User-Agent", "$appName (Android)")
                    .apply { if (fallbacks) header("anthropic-beta", "server-side-fallback-2026-07-01") }
                    .build()
            try {
                val sb = StringBuilder()
                var refused = false
                sse(streamClient, request) { data ->
                    val o = runCatching { json.parseToJsonElement(data) }.getOrNull() as? JsonObject ?: return@sse
                    when ((o["type"] as? JsonPrimitive)?.contentOrNull) {
                        "content_block_delta" -> {
                            val d = o["delta"] as? JsonObject ?: return@sse
                            if ((d["type"] as? JsonPrimitive)?.contentOrNull != "text_delta") return@sse
                            sb.append((d["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                            partial(pad(partialLines(sb.toString()), texts.size))
                        }
                        "message_delta" -> {
                            val stop = ((o["delta"] as? JsonObject)?.get("stop_reason") as? JsonPrimitive)?.contentOrNull
                            if (stop == "refusal") refused = true
                        }
                        "error" -> throw IOException("stream error")
                    }
                }
                if (refused && sb.isEmpty()) return Result.Fail(TranslateError.FAILED)
                val lines = parseLines(sb.toString()) ?: return Result.Fail(TranslateError.FAILED)
                return Result.Ok(pad(lines, texts.size))
            } catch (e: HttpError) {
                when {
                    e.code == 401 || e.code == 403 -> return Result.Fail(TranslateError.KEY_REQUIRED)
                    // a model typed by hand may not know effort or structured answers
                    e.code == 400 && structured -> structured = false
                    else -> return Result.Fail(if (e.code >= 500 || e.code == 429) TranslateError.UNREACHABLE else TranslateError.FAILED)
                }
            }
        }
        return Result.Fail(TranslateError.FAILED)
    }

    // ---- parsing -----------------------------------------------------------------------------------------------------

    /** The object {"lines": [...]}, a bare array, code-fenced JSON, else plain lines. */
    internal fun parseLines(text: String): List<String?>? {
        var t = text.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("```")) {
            t = t.substringAfter('\n').substringBeforeLast("```").trim()
        }
        val el = runCatching { json.parseToJsonElement(t) }.getOrNull()
        val arr: JsonArray? =
            when (el) {
                is JsonObject -> el["lines"] as? JsonArray ?: el.values.firstOrNull { it is JsonArray } as? JsonArray
                is JsonArray -> el
                else -> null
            }
        if (arr != null) return arr.map { (it as? JsonPrimitive)?.contentOrNull }
        return t.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
    }

    /** The strings of a JSON answer that is still arriving ({"lines": ["a", "b", "c...). */
    internal fun partialLines(text: String): List<String?> {
        val start = text.indexOf('[')
        if (start < 0) return emptyList()
        val out = ArrayList<String?>()
        var i = start + 1
        val sb = StringBuilder()
        var inString = false
        while (i < text.length) {
            val c = text[i]
            if (!inString) {
                if (c == '"') {
                    inString = true
                    sb.setLength(0)
                } else if (c == ']') {
                    break
                }
            } else {
                when (c) {
                    '\\' -> {
                        if (i + 1 >= text.length) break
                        when (val n = text[i + 1]) {
                            'n' -> sb.append(' ')
                            't' -> sb.append(' ')
                            'u' -> if (i + 5 < text.length) {
                                text.substring(i + 2, i + 6).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                i += 4
                            }
                            else -> sb.append(n)
                        }
                        i++
                    }
                    '"' -> {
                        out += sb.toString()
                        inString = false
                    }
                    else -> sb.append(c)
                }
            }
            i++
        }
        return out
    }

    private fun pad(lines: List<String?>, n: Int): List<String?> = List(n) { lines.getOrNull(it)?.takeIf { s -> s.isNotBlank() } }

    // ---- http --------------------------------------------------------------------------------------------------------

    private class HttpError(val code: Int) : IOException("HTTP $code")

    private suspend fun get(client: OkHttpClient, request: Request): String? = post(client, request)

    private suspend fun post(client: OkHttpClient, request: Request): String =
        withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw HttpError(r.code)
                r.body?.string().orEmpty()
            }
        }

    /** Reads a server-sent event stream; [onData] gets each "data:" payload. */
    private suspend fun sse(client: OkHttpClient, request: Request, onData: suspend (String) -> Unit) {
        val call = client.newCall(request)
        val response = withContext(Dispatchers.IO) { call.execute() }
        response.use { r ->
            if (!r.isSuccessful) throw HttpError(r.code)
            val source = r.body?.source() ?: return
            while (true) {
                val line = withContext(Dispatchers.IO) { source.readUtf8Line() } ?: break
                if (line.startsWith("data:")) onData(line.removePrefix("data:").trim())
            }
        }
    }
}

/** Target languages: code and name in its own script (default the phone's language, "in" read as "id"). */
object TranslateLanguages {
    val all: List<Pair<String, String>> =
        listOf(
            "af" to "Afrikaans", "sq" to "Shqip", "am" to "አማርኛ", "ar" to "العربية", "hy" to "Հայերեն", "az" to "Azərbaycan", "eu" to "Euskara",
            "be" to "Беларуская", "bn" to "বাংলা", "bs" to "Bosanski", "bg" to "Български", "my" to "မြန်မာ", "ca" to "Català", "zh-CN" to "简体中文",
            "zh-TW" to "繁體中文", "hr" to "Hrvatski", "cs" to "Čeština", "da" to "Dansk", "nl" to "Nederlands", "en" to "English", "et" to "Eesti",
            "fil" to "Filipino", "fi" to "Suomi", "fr" to "Français", "gl" to "Galego", "ka" to "ქართული", "de" to "Deutsch", "el" to "Ελληνικά",
            "gu" to "ગુજરાતી", "he" to "עברית", "hi" to "हिन्दी", "hu" to "Magyar", "is" to "Íslenska", "id" to "Bahasa Indonesia", "ga" to "Gaeilge",
            "it" to "Italiano", "ja" to "日本語", "jv" to "Basa Jawa", "kn" to "ಕನ್ನಡ", "kk" to "Қазақ", "km" to "ខ្មែរ", "ko" to "한국어", "ky" to "Кыргызча",
            "lo" to "ລາວ", "lv" to "Latviešu", "lt" to "Lietuvių", "mk" to "Македонски", "ms" to "Bahasa Melayu", "ml" to "മലയാളം", "mr" to "मराठी",
            "mn" to "Монгол", "ne" to "नेपाली", "no" to "Norsk", "fa" to "فارسی", "pl" to "Polski", "pt" to "Português", "pa" to "ਪੰਜਾਬੀ",
            "ro" to "Română", "ru" to "Русский", "sr" to "Српски", "si" to "සිංහල", "sk" to "Slovenčina", "sl" to "Slovenščina", "es" to "Español",
            "su" to "Basa Sunda", "sw" to "Kiswahili", "sv" to "Svenska", "ta" to "தமிழ்", "te" to "తెలుగు", "th" to "ไทย", "tr" to "Türkçe",
            "uk" to "Українська", "ur" to "اردو", "uz" to "Oʻzbek", "vi" to "Tiếng Việt", "cy" to "Cymraeg",
        ).sortedBy { it.second.lowercase() }

    fun nameOf(code: String): String = all.firstOrNull { it.first.equals(code, true) }?.second ?: code

    /** The phone's language as a code of this list. */
    fun fromLocale(language: String, country: String): String {
        val l = if (language == "in") "id" else if (language == "iw") "he" else language
        if (l == "zh") return if (country == "TW" || country == "HK" || country == "MO") "zh-TW" else "zh-CN"
        return all.firstOrNull { it.first == l }?.first ?: "en"
    }
}
