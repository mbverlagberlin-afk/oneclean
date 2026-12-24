package de.onemultimedia.oneclean

import android.app.Activity
import android.content.Context

/** Play-Version: Google erlaubt Reinigungs-Apps den vollen Speicherzugriff nicht, Updates kommen über den Play Store. */
object Flavor { const val FULL_STORAGE = false }

object Updater {
    const val ENABLED = false

    class Update(val version: String)

    fun check(ctx: Context): Update? = null
    fun allowed(ctx: Context) = false
    fun askPermission(act: Activity) {}
    fun install(ctx: Context, u: Update, job: Job, result: (String?) -> Unit) {}
}
