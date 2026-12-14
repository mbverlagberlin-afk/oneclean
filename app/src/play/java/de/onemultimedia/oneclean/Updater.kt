package de.onemultimedia.oneclean

import android.content.Context

/** Play-Variante: Updates laufen über Google Play, keine eigene Update-Funktion. */
object Updater {
    data class Update(val version: String, val url: String)

    fun currentVersion(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"

    fun check(ctx: Context): Update? = null

    fun begin(act: android.app.Activity, u: Update, status: (String) -> Unit, fail: () -> Unit) {}
}
