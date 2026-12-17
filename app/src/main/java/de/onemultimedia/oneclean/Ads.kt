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

    /** Banner-Liste der OneBerlin-Website (wird wöchentlich mit Awin abgeglichen) – so sind alle Partner dabei. */
    private const val BANNERS = "https://raw.githubusercontent.com/mbverlagberlin-afk/oneberlin-banner-sync/main/data/banners.txt"
    private const val PUBLISHER = "3101188"

    data class Ad(val image: String, val click: String, val alt: String, val tall: Boolean = false)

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
    @Volatile private var byAdvertiser: Map<String, List<Ad>> = emptyMap()
    private val bitmaps = HashMap<String, Bitmap>()

    /** Lädt die aktuelle Werbeliste (im Hintergrund aufrufen). Bei Fehlern bleibt die letzte Liste. */
    fun refresh(ctx: Context) {
        val prefs = ctx.getSharedPreferences("oneclean", Context.MODE_PRIVATE)
        parse(prefs.getString("ads_json", null))?.let { ads = it }
        parseBanners(prefs.getString("banners_txt", null))?.let { byAdvertiser = it }
        try {
            val b = URL(BANNERS).openConnection() as HttpURLConnection
            b.connectTimeout = 8000; b.readTimeout = 8000
            val bt = b.inputStream.bufferedReader().readText()
            parseBanners(bt)?.let {
                byAdvertiser = it
                prefs.edit().putString("banners_txt", bt).apply()
            }
        } catch (_: Exception) {
        }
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
                    out.add(Ad(img, click, o.optString("alt", tr("Anzeige"))))
                }
            }
            if (out.isEmpty()) null else out
        } catch (_: Exception) {
            null
        }
    }

    /** Zeilenformat: id|anbieter|breite|höhe|bild|titel|ziel – Kopfzeilen beginnen mit #. Nur 300x250 passt in den Anzeigenplatz. */
    private fun parseBanners(text: String?): Map<String, List<Ad>>? {
        if (text.isNullOrBlank()) return null
        val out = HashMap<String, MutableList<Ad>>()
        for (line in text.lines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split("|")
            if (p.size < 7) continue
            val dim = p[2].trim() + "x" + p[3].trim()
            if (dim != "300x250" && dim != "300x600") continue
            val adv = p[1].trim().toIntOrNull() ?: continue
            val img = if (p[4].startsWith("http")) p[4] else "https://a1.awin1.com/ads/awin/" + p[4]
            if (!img.startsWith("https://")) continue
            val click = "https://www.awin1.com/cread.php?awinmid=$adv&awinaffid=$PUBLISHER&clickref=oneclean&ued=" +
                java.net.URLEncoder.encode("https://" + p[6].trim(), "UTF-8")
            out.getOrPut(adv.toString()) { ArrayList() }.add(Ad(img, click, p[5].trim(), dim == "300x600"))
        }
        return if (out.isEmpty()) null else out
    }

    /** Zufälliger Partner, dann zufälliges Banner dieses Partners: jeder Partner hat die gleiche Chance. */
    fun pick(): Ad {
        val m = byAdvertiser
        if (m.isNotEmpty()) {
            val small = m.mapValues { e -> e.value.filter { !it.tall } }.values.filter { it.isNotEmpty() }
            if (small.isNotEmpty()) return small.random().random()
        }
        return ads.random()
    }

    /** Anzeige für den Vollbild-Moment: Partnerbanner (300x600 bevorzugt), sonst normale Anzeige. */
    fun pickBig(): Ad {
        val all = byAdvertiser.values.flatten()
        val tall = all.filter { it.tall }
        return if (tall.isNotEmpty()) tall.random() else pick()
    }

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
