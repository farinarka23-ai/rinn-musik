package com.auvalys.music.feature.appearance

import java.util.Locale

/**
 * The languages of the old content-language list ("hl" codes), in YouTube's own order and named in their own language
 * the way YouTube writes them: Latin-script names first, then Cyrillic, Greek, Armenian, Hebrew, Arabic, Indic and other
 * scripts, ending with Chinese, Japanese and Korean. Also used by "Bahasa aplikasi" (Android 12 and older) and by the
 * target language of the lyrics translation.
 */
object YtLanguages {
    val all: List<Pair<String, String>> =
        listOf(
            "af" to "Afrikaans",
            "az" to "Azərbaycan",
            "id" to "Bahasa Indonesia",
            "ms" to "Bahasa Malaysia",
            "ca" to "Català",
            "cs" to "Čeština",
            "da" to "Dansk",
            "de" to "Deutsch",
            "et" to "Eesti",
            "en-GB" to "English (UK)",
            "en" to "English (US)",
            "es" to "Español (España)",
            "es-419" to "Español (Latinoamérica)",
            "eu" to "Euskara",
            "fil" to "Filipino",
            "fr" to "Français",
            "fr-CA" to "Français (Canada)",
            "gl" to "Galego",
            "hr" to "Hrvatski",
            "zu" to "IsiZulu",
            "is" to "Íslenska",
            "it" to "Italiano",
            "sw" to "Kiswahili",
            "lv" to "Latviešu valoda",
            "lt" to "Lietuvių",
            "hu" to "Magyar",
            "nl" to "Nederlands",
            "no" to "Norsk",
            "uz" to "O‘zbek",
            "pl" to "Polski",
            "pt-PT" to "Português",
            "pt" to "Português (Brasil)",
            "ro" to "Română",
            "sq" to "Shqip",
            "sk" to "Slovenčina",
            "sl" to "Slovenščina",
            "sr-Latn" to "Srpski",
            "fi" to "Suomi",
            "sv" to "Svenska",
            "vi" to "Tiếng Việt",
            "tr" to "Türkçe",
            "be" to "Беларуская",
            "bg" to "Български",
            "ky" to "Кыргызча",
            "kk" to "Қазақ Тілі",
            "mk" to "Македонски",
            "mn" to "Монгол",
            "ru" to "Русский",
            "sr" to "Српски",
            "uk" to "Українська",
            "el" to "Ελληνικά",
            "hy" to "Հայերեն",
            "iw" to "עברית",
            "ur" to "اردو",
            "ar" to "العربية",
            "fa" to "فارسی",
            "ne" to "नेपाली",
            "mr" to "मराठी",
            "hi" to "हिन्दी",
            "as" to "অসমীয়া",
            "bn" to "বাংলা",
            "pa" to "ਪੰਜਾਬੀ",
            "gu" to "ગુજરાતી",
            "or" to "ଓଡ଼ିଆ",
            "ta" to "தமிழ்",
            "te" to "తెలుగు",
            "kn" to "ಕನ್ನಡ",
            "ml" to "മലയാളം",
            "si" to "සිංහල",
            "th" to "ภาษาไทย",
            "lo" to "ລາວ",
            "my" to "ဗမာ",
            "ka" to "ქართული",
            "am" to "አማርኛ",
            "km" to "ខ្មែរ",
            "zh-CN" to "中文 (简体)",
            "zh-TW" to "中文 (繁體)",
            "zh-HK" to "中文 (香港)",
            "ja" to "日本語",
            "ko" to "한국어",
        )

    private val byCode = all.toMap()

    val codes: List<String> = all.map { it.first }

    /** The native name of [code], or the phone's name for an unknown code. */
    fun name(code: String): String =
        byCode[code] ?: Locale.forLanguageTag(if (code == "iw") "he" else code).let { l -> l.getDisplayName(l).replaceFirstChar { it.titlecase(l) } }

    /** The content countries ("gl"), named in English and sorted by that name (the old list). */
    val countries: List<String> =
        listOf(
            "DZ", "AR", "AU", "AT", "AZ", "BH", "BD", "BY", "BE", "BO", "BA", "BR", "BG", "KH", "CA", "CL", "HK", "CO", "CR", "HR", "CY", "CZ", "DK",
            "DO", "EC", "EG", "SV", "EE", "FI", "FR", "GE", "DE", "GH", "GR", "GT", "HN", "HU", "IS", "IN", "ID", "IQ", "IE", "IL", "IT", "JM", "JP",
            "JO", "KZ", "KE", "KW", "KG", "LA", "LV", "LB", "LY", "LI", "LT", "LU", "MY", "MT", "MX", "ME", "MA", "NP", "NL", "NZ", "NI", "NG", "MK",
            "NO", "OM", "PK", "PA", "PG", "PY", "PE", "PH", "PL", "PT", "PR", "QA", "RO", "RU", "SA", "SN", "RS", "SG", "SK", "SI", "ZA", "KR", "ES",
            "LK", "SE", "CH", "TW", "TZ", "TH", "TN", "TR", "UG", "UA", "AE", "GB", "US", "UY", "UZ", "VE", "VN", "YE", "ZW",
        ).sortedBy { countryName(it) }

    fun countryName(code: String): String = Locale("", code).getDisplayCountry(Locale.ENGLISH)
}
