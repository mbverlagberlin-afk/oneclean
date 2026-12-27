package de.onemultimedia.oneclean

import android.app.Activity
import android.content.Context
import android.view.View

/** Die Fassung aus Google Play hat keinen Internetzugang und deshalb keine Werbung. */
object Banner {
    class Ad(val label: String)
    fun cached(ctx: Context): Ad? = null
    fun load(ctx: Context): Ad? = null
    fun window(a: Activity, open: (String) -> Unit) {}
    fun view(ctx: Context, a: Ad, open: (String) -> Unit, ready: () -> Unit) = View(ctx)
}
