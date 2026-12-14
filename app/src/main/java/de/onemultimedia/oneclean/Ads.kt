package de.onemultimedia.oneclean

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Awin-Partnerwerbung (Originalbanner der Partner). Die Liste kommt aus ads.json im Repo
 * und kann ohne App-Update gepflegt werden. Nur https-Adressen werden verwendet.
 * Mit Pro wird keine Werbung geladen oder angezeigt.
 */
object Ads {
    private const val FEED = "https://raw.githubusercontent.com/mbverlagberlin-afk/oneclean/main/ads.json"

    data class Ad(val image: String, val click: String, val alt: String)

    private val fallback = listOf(
        Ad(
            "https://www.awin1.com/cshow.php?s=4892291&v=128051&q=608963&r=3101188",
            "https://www.awin1.com/cread.php?s=4892291&v=128051&q=608963&r=3101188",
            "Hollyland LARK M2 – Funkmikrofon",
        ),
        Ad(
            "https://www.awin1.com/cshow.php?s=4954965&v=127821&q=609020&r=3101188",
            "https://www.awin1.com/cread.php?s=4954965&v=127821&q=609020&r=3101188",
            "Outin Grind & Brew – Espresso-Geschenkset",
        ),
        Ad(
            "https://www.awin1.com/cshow.php?s=2481979&v=13737&q=372932&r=3101188",
            "https://www.awin1.com/cread.php?s=2481979&v=13737&q=372932&r=3101188",
            "MacTrade – Apple Store",
        ),
    )

    @Volatile private var ads: List<Ad> = fallback
    private val bitmaps = HashMap<String, Bitmap>()

    /** Lädt die aktuelle Werbeliste (im Hintergrund aufrufen). Bei Fehlern bleibt die letzte Liste. */
    fun refresh(ctx: Context) {
        val prefs = ctx.getSharedPreferences("oneclean", Context.MODE_PRIVATE)
        parse(prefs.getString("ads_json", null))?.let { ads = it }
        try {
            val c = URL(FEED).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            val text = c.inputStream.bufferedReader().readText()
            parse(text)?.let {
                ads = it
                prefs.edit().putString("ads_json", text).apply()
            }
        } catch (_: Exception) {
        }
    }

    private fun parse(text: String?): List<Ad>? {
        if (text.isNullOrBlank()) return null
        return try {
            val arr: JSONArray = JSONObject(text).getJSONArray("ads")
            val out = ArrayList<Ad>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val img = o.getString("image"); val click = o.getString("click")
                if (img.startsWith("https://") && click.startsWith("https://")) {
                    out.add(Ad(img, click, o.optString("alt", "Anzeige")))
                }
            }
            if (out.isEmpty()) null else out
        } catch (_: Exception) {
            null
        }
    }

    fun pick(): Ad = ads.random()

    /** Lädt das Bild einer Anzeige (nicht im UI-Thread aufrufen). */
    fun bitmap(ad: Ad): Bitmap? {
        synchronized(bitmaps) { bitmaps[ad.image]?.let { return it } }
        return try {
            val c = URL(ad.image).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            val bmp = c.inputStream.use { BitmapFactory.decodeStream(it) }
            if (bmp != null) synchronized(bitmaps) { bitmaps[ad.image] = bmp }
            bmp
        } catch (_: Exception) {
            null
        }
    }
}
