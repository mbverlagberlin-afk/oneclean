package de.onemultimedia.oneclean

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Werbebanner von oneberlinmedia.de. Welches läuft, entscheidet die Website.
 * Es wird 30 Minuten auf dem Handy gemerkt, damit die Startseite beim nächsten Öffnen nicht springt. Übertragen werden keine Daten aus der App.
 */
object Banner {
    class Ad(val id: Int, val label: String, val title: String, val url: String, val picture: Bitmap)

    private const val API = "https://oneberlinmedia.de/wp-json/"
    private const val KEEP = 30 * 60_000L
    private var ad: Ad? = null
    private var until = 0L
    private var counted = 0

    private fun text(ctx: Context) = File(ctx.cacheDir, "banner.json")
    private fun image(ctx: Context) = File(ctx.cacheDir, "banner.img")

    /** Was noch gilt, sofort und ohne Internet. */
    @Synchronized fun cached(ctx: Context): Ad? {
        val now = System.currentTimeMillis()
        if (until == 0L) try {
            val age = now - text(ctx).lastModified()
            if (age in 0 until KEEP) { ad = parse(JSONObject(text(ctx).readText()), image(ctx).readBytes()); until = now + KEEP - age }
        } catch (_: Exception) {}
        return ad.takeIf { now < until }
    }

    /** Fragt die Website, wenn nichts Gültiges da ist. Nicht im Hauptfaden aufrufen. */
    @Synchronized fun load(ctx: Context, token: String? = null): Ad? {
        cached(ctx)?.let { return it }
        if (System.currentTimeMillis() < until) return null
        ad = null
        var keep = 5 * 60_000L
        try {
            val j = JSONObject(post("holdir-plus/v1/banner", JSONObject().put("form", "handy"), token)).optJSONObject("banner")
            keep = KEEP
            if (j != null) {
                val c = open(j.getString("image"))
                val bytes = try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
                ad = parse(j, bytes)
                if (ad != null) { image(ctx).writeBytes(bytes); text(ctx).writeText(j.toString()) }
            }
        } catch (_: Exception) {}
        if (ad == null) text(ctx).delete()
        until = System.currentTimeMillis() + keep
        return ad
    }

    /** Nach An- oder Abmelden neu fragen, denn mit HolDir Plus gibt es keine Werbung. */
    @Synchronized fun forget(ctx: Context) { ad = null; until = 0; text(ctx).delete() }

    /** Zählt die Einblendung, je Banner einmal pro Start der App. */
    fun seen(a: Ad) {
        if (counted == a.id) return
        counted = a.id
        Thread { try { post("onestream/v1/hit", JSONObject().put("kind", "view").put("id", a.id), null) } catch (_: Exception) {} }.start()
    }

    private fun parse(j: JSONObject, bytes: ByteArray): Ad? {
        val url = j.optString("url")
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        return if (b == null || !url.startsWith("https://")) null else Ad(j.optInt("ad"), j.optString("label", "Anzeige"), j.optString("title"), url, b)
    }

    private fun open(url: String): HttpURLConnection {
        require(url.startsWith("https://"))
        return (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 15000; setRequestProperty("User-Agent", "Blitzputz/" + BuildConfig.VERSION_NAME) }
    }

    private fun post(path: String, body: JSONObject, token: String?): String {
        val c = open(API + path)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
