package de.onemultimedia.oneclean

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Automatische Updates: prüft die neueste Version bei GitHub, lädt die APK und installiert sie. */
object Updater {
    private const val LATEST = "https://api.github.com/repos/mbverlagberlin-afk/oneclean/releases/latest"

    data class Update(val version: String, val url: String)

    fun currentVersion(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"

    /** Liefert ein Update, falls bei GitHub eine neuere Version liegt. */
    fun check(ctx: Context): Update? {
        return try {
            val c = URL(LATEST).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            val json = JSONObject(c.inputStream.bufferedReader().readText())
            val tag = json.getString("tag_name").removePrefix("v")
            val assets = json.getJSONArray("assets")
            var url: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) url = a.getString("browser_download_url")
            }
            if (url != null && isNewer(tag, currentVersion(ctx))) Update(tag, url) else null
        } catch (_: Exception) {
            null
        }
    }

    /** Startet das Update: erst Erlaubnis prüfen, dann laden und installieren. */
    fun begin(act: android.app.Activity, u: Update, status: (String) -> Unit, fail: () -> Unit) {
        if (!act.packageManager.canRequestPackageInstalls()) {
            android.widget.Toast.makeText(act, "Bitte erlaube OneClean einmalig, Updates zu installieren.", android.widget.Toast.LENGTH_LONG).show()
            act.startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:${act.packageName}"),
                ),
            )
            return
        }
        status("Update ${u.version} wird geladen … 0 %")
        Thread {
            try {
                downloadAndInstall(act, u) { p -> act.runOnUiThread { status("Update ${u.version} wird geladen … $p %") } }
            } catch (e: Exception) {
                act.runOnUiThread { fail() }
            }
        }.start()
    }

    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    /** Lädt die APK herunter und übergibt sie dem Android-Installer. */
    fun downloadAndInstall(ctx: Context, u: Update, progress: (Int) -> Unit) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "OneClean-${u.version}.apk")
        val c = URL(u.url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        val total = c.contentLength.toLong()
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) progress((done * 100 / total).toInt())
                }
            }
        }
        install(ctx, file)
    }

    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("oneclean", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(ctx, InstallResultReceiver::class.java).setPackage(ctx.packageName)
            val pi = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pi.intentSender)
        }
    }
}

/** Empfängt das Ergebnis der Installation und zeigt bei Bedarf Androids Bestätigungsfenster. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (confirm != null) context.startActivity(confirm)
        }
    }
}
