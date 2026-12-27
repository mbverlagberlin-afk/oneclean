package de.onemultimedia.oneclean

import android.content.Context
import android.graphics.Bitmap

/** Die Fassung aus Google Play hat keinen Internetzugang und deshalb keine Werbung. */
object Banner {
    class Ad(val label: String, val title: String, val url: String, val picture: Bitmap)
    fun cached(ctx: Context): Ad? = null
    fun load(ctx: Context): Ad? = null
    fun seen(a: Ad) {}
}
