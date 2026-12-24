package de.onemultimedia.oneclean

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Übersetzungen: Der Quelltext im Code ist Deutsch. Für jede andere Sprache liegt unter
 * assets/i18n/<sprache>.json eine Zuordnung "deutscher Text" -> "Übersetzung".
 * Die Sprache richtet sich nach den Spracheinstellungen des Handys; ohne passende Übersetzung wird Englisch gezeigt.
 */
object I18n {
    private var map: Map<String, String> = emptyMap()
    private var english: Map<String, String> = emptyMap()
    @Volatile private var locale: Locale = Locale.GERMAN
    @Volatile var rtl: Boolean = false
        private set

    private val RTL = setOf("ar", "fa", "he", "ur")

    private fun norm(l: Locale): String = when (val c = l.language) {
        "iw" -> "he"
        "in" -> "id"
        "nn", "no" -> "nb"
        "zh" -> if (l.country == "TW" || l.country == "HK" || l.script == "Hant") "zh-TW" else "zh"
        "pt" -> "pt"
        else -> c
    }

    /** Auswahl in der App: Kennung -> Name in der jeweiligen Sprache. */
    val LANGS: List<Pair<String, String>> = listOf(
        "de" to "Deutsch", "en" to "English", "tr" to "Türkçe", "ar" to "العربية", "ru" to "Русский",
        "uk" to "Українська", "pl" to "Polski", "es" to "Español", "fr" to "Français", "it" to "Italiano",
        "pt" to "Português", "nl" to "Nederlands", "ro" to "Română", "el" to "Ελληνικά", "fa" to "فارسی",
        "hi" to "हिन्दी", "zh" to "中文", "ja" to "日本語", "ko" to "한국어", "vi" to "Tiếng Việt",
        "id" to "Bahasa Indonesia", "bg" to "Български", "hr" to "Hrvatski", "cs" to "Čeština", "hu" to "Magyar",
    )

    fun choice(ctx: Context): String =
        ctx.getSharedPreferences("oneclean", Context.MODE_PRIVATE).getString("lang", "auto") ?: "auto"

    fun setChoice(ctx: Context, code: String) {
        ctx.getSharedPreferences("oneclean", Context.MODE_PRIVATE).edit().putString("lang", code).apply()
    }

    fun init(ctx: Context) {
        english = load(ctx, "en") ?: emptyMap()
        select(ctx)
        // Zahlen und Daten passend zur gewählten Sprache („4,3 GB“)
        Locale.setDefault(if (choice(ctx) == "auto") ctx.resources.configuration.locales[0] else locale)
        if (map.isEmpty()) english = emptyMap() // Deutsch: der Schlüssel ist schon der Text
    }

    private fun select(ctx: Context) {
        val forced = choice(ctx)
        if (forced != "auto" && LANGS.any { it.first == forced }) {
            locale = Locale.forLanguageTag(forced)
            rtl = forced in RTL
            map = if (forced == "de") emptyMap() else load(ctx, forced) ?: load(ctx, "en") ?: emptyMap()
            return
        }
        val list = ctx.resources.configuration.locales
        var chosen: Locale? = null
        var code = "en"
        for (i in 0 until list.size()) {
            val l = list[i]
            val c = norm(l)
            if (c == "de") { chosen = l; code = "de"; break }
            if (has(ctx, c)) { chosen = l; code = c; break }
        }
        locale = chosen ?: Locale.ENGLISH
        rtl = code in RTL
        map = if (code == "de") emptyMap() else load(ctx, code) ?: load(ctx, "en") ?: emptyMap()
    }

    private fun has(ctx: Context, c: String) =
        try { ctx.assets.list("i18n")?.contains("$c.json") == true } catch (_: Exception) { false }

    private fun load(ctx: Context, c: String): Map<String, String>? = try {
        val o = JSONObject(ctx.assets.open("i18n/$c.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        val m = HashMap<String, String>(o.length() * 2)
        for (k in o.keys()) m[k] = o.getString(k)
        m
    } catch (_: Exception) { null }

    fun t(key: String, vararg a: Any?): String {
        val s = map[key] ?: english[key] ?: key
        return if (a.isEmpty()) s else try { String.format(locale, s, *a) } catch (_: Exception) { String.format(Locale.GERMAN, key, *a) }
    }
}

fun tr(key: String, vararg a: Any?): String = I18n.t(key, *a)
