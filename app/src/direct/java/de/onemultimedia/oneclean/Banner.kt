package de.onemultimedia.oneclean

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Werbebanner von oneberlinmedia.de. Welches läuft und wie es aussieht, entscheidet die Website, siehe [AdView].
 * Die Auswahl wird 10 Minuten auf dem Handy gemerkt. Übertragen werden keine Daten aus der App.
 */
object Banner {
    class Ad(val id: Int, val label: String, val title: String, val url: String, val page: String)

    private const val HOME = "https://oneberlinmedia.de/"
    private const val KEEP = 10 * 60_000L
    private var now: JSONObject? = null
    private var until = 0L
    private var windowFor = 0L
    private val counted = HashSet<Int>()

    private fun file(ctx: Context) = File(ctx.cacheDir, "werbung.json")

    /** Was noch gilt, sofort und ohne Internet. */
    @Synchronized fun cached(ctx: Context): Ad? {
        val time = System.currentTimeMillis()
        if (until == 0L) try {
            val age = time - file(ctx).lastModified()
            if (age in 0 until KEEP) { now = JSONObject(file(ctx).readText()); until = time + KEEP - age }
        } catch (_: Exception) {}
        return if (time < until) ad() else null
    }

    /** Fragt die Website, wenn nichts Gültiges da ist. Nicht im Hauptfaden aufrufen. */
    @Synchronized fun load(ctx: Context, token: String? = null): Ad? {
        cached(ctx)?.let { return it }
        if (System.currentTimeMillis() < until) return null
        now = null
        var keep = KEEP
        try {
            val j = JSONObject(post("holdir-plus/v1/banner", JSONObject().put("form", "handy").put("live", true), token))
            now = j; file(ctx).writeText(j.toString())
        } catch (_: Exception) { file(ctx).delete(); keep = 5 * 60_000L }
        until = System.currentTimeMillis() + keep
        return ad()
    }

    /** Popup, Einschub oder Leiste, falls gerade eins läuft. */
    @Synchronized fun window(a: Activity, open: (String) -> Unit) {
        val o = now?.optJSONObject("fenster") ?: return
        if (System.currentTimeMillis() >= until || windowFor == until) return
        windowFor = until
        AdView.window(a, o, open, ::seen)
    }

    /** Nach An- oder Abmelden neu fragen, denn mit HolDir Plus gibt es keine Werbung. */
    @Synchronized fun forget(ctx: Context) { now = null; until = 0; file(ctx).delete() }

    /** Das Banner selbst. Bis es geladen ist, bleibt der Platz leer. [ready] kommt einmal, wenn es zu sehen ist. */
    fun view(ctx: Context, a: Ad, open: (String) -> Unit, ready: () -> Unit): View {
        val box = FrameLayout(ctx); val dp = ctx.resources.displayMetrics.density
        var first = true
        val web = AdView.web(ctx, a.page, { open(a.url) }, { h ->
            box.getChildAt(0)?.let { v -> v.layoutParams = v.layoutParams.apply { height = maxOf(1, (h * dp).toInt()) } }
            if (h > 0 && first) { first = false; ready(); seen(a.id) }
        })
        box.contentDescription = a.title
        if (web != null) box.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        return box
    }

    /** Zählt die Einblendung, je Banner einmal pro Start der App. */
    private fun seen(id: Int) {
        if (!counted.add(id)) return
        Thread { try { post("onestream/v1/hit", JSONObject().put("kind", "view").put("id", id), null) } catch (_: Exception) {} }.start()
    }

    private fun ad(): Ad? = now?.optJSONObject("banner")?.run { Ad(optInt("ad"), optString("label", "Anzeige"), optString("title"), optString("url"), optString("seite")) }
        ?.takeIf { it.url.startsWith(HOME) && it.page.startsWith(HOME) }

    private fun post(path: String, body: JSONObject, token: String?): String {
        val c = URL(HOME + "wp-json/" + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 15000; c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("User-Agent", "Blitzputz/" + BuildConfig.VERSION_NAME)
            c.setRequestProperty("Content-Type", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
