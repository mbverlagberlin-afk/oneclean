package de.onemultimedia.oneclean

import android.app.Activity
import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import java.util.concurrent.TimeUnit

object Flavor { const val FULL_STORAGE = true }

/** Updates in der Fassung für den Play Store: Gesucht wird in der App wie sonst auch, geladen und installiert wird über Googles eigene Update-Funktion. */
object Updater {
    const val ENABLED = true

    class Update(val version: String)

    private fun name(code: Int) = "${code / 10000}.${code / 100 % 100}.${code % 100}"

    private fun info(ctx: Context): AppUpdateInfo = Tasks.await(AppUpdateManagerFactory.create(ctx).appUpdateInfo, 20, TimeUnit.SECONDS)

    private fun newer(i: AppUpdateInfo) = i.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE || i.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS

    /** Neuere Version im Play Store oder null. Wirft bei fehlender Verbindung. Nicht im UI-Thread aufrufen. */
    fun check(ctx: Context): Update? = info(ctx).takeIf(::newer)?.let { Update(name(it.availableVersionCode())) }

    /** Öffnet Googles Update-Fenster. Google lädt, installiert und startet die App neu. */
    private fun flow(act: Activity, result: (String?) -> Unit) {
        val i = info(act)
        if (!newer(i)) { act.runOnUiThread { result(null) }; return }
        act.runOnUiThread {
            AppUpdateManagerFactory.create(act).startUpdateFlow(i, act, AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE)).addOnCompleteListener { t ->
                result(when {
                    !t.isSuccessful -> t.exception?.message ?: "Google Play"
                    t.result == Activity.RESULT_OK -> null
                    t.result == Activity.RESULT_CANCELED -> ""
                    else -> "Google Play ${t.result}"
                })
            }
        }
    }

    fun allowed(ctx: Context) = true
    fun askPermission(act: Activity) {}
    fun install(act: Activity, u: Update, job: Job, result: (String?) -> Unit) = flow(act, result)
}
