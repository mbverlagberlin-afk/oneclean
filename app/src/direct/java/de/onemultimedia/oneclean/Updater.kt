package de.onemultimedia.oneclean

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object Flavor { const val FULL_STORAGE = true }

/** Updates: fragt GitHub nach der neuesten Version, prüft die geladene APK und übergibt sie an Android. */
object Updater {
    const val ENABLED = true
    private const val WEB = "https://github.com/mbverlagberlin-afk/oneclean/releases/latest"

    class Update(val version: String, val url: String, val sha256: String?)

    /** Ergebnis der Installation: null = erfolgreich, sonst Fehlertext. */
    @Volatile var onResult: ((String?) -> Unit)? = null

    private fun open(url: String): HttpURLConnection {
        if (!url.startsWith("https://") && !BuildConfig.UPDATE_API.startsWith("http://")) throw IOException("https")
        return (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000 }
    }

    /** Neuere Version oder null, wenn die App aktuell ist. Wirft bei fehlender Verbindung. */
    fun check(ctx: Context): Update? {
        val u = try { fromApi() } catch (_: Exception) { fromWeb() }
        val current = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
        return if (isNewer(u.version, current)) u else null
    }

    private fun fromApi(): Update {
        val c = open(BuildConfig.UPDATE_API)
        c.setRequestProperty("Accept", "application/vnd.github+json")
        val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.first { it.getString("name").endsWith(".apk") }
        return Update(
            json.getString("tag_name").removePrefix("v"), apk.getString("browser_download_url"),
            apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
        )
    }

    /** Ersatzweg ohne API: GitHub begrenzt API-Anfragen pro Internetanschluss, die Weiterleitung auf die neueste Version nicht. */
    private fun fromWeb(): Update {
        val c = open(WEB).apply { instanceFollowRedirects = false; requestMethod = "HEAD" }
        val target = c.getHeaderField("Location") ?: throw IOException("HTTP ${c.responseCode}")
        val tag = target.substringAfter("/tag/", "")
        if (tag.isEmpty()) throw IOException(target)
        return Update(tag.removePrefix("v"), "$WEB/download/Blitzputz.apk", null)
    }

    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    fun allowed(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun askPermission(act: Activity) =
        act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))

    /** Lädt, prüft und installiert (nicht im UI-Thread aufrufen). */
    fun install(ctx: Context, u: Update, job: Job, result: (String?) -> Unit) {
        val dir = File(ctx.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "update.apk")
        val md = MessageDigest.getInstance("SHA-256")
        val c = open(u.url)
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        val total = c.contentLengthLong
        var done = 0L
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (job.cancelled) return
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    md.update(buf, 0, n)
                    done += n
                    if (total > 0) job.progress("${done * 100 / total} %")
                }
            }
        }
        if (total > 0 && done != total) throw IOException("$done/$total")
        val sha = md.digest().joinToString("") { "%02x".format(it) }
        if (u.sha256 != null && !u.sha256.equals(sha, ignoreCase = true)) throw IOException("SHA-256")
        verify(ctx, file)
        if (job.cancelled) return
        onResult = result
        commit(ctx, file)
    }

    /** Nur dieselbe App mit derselben Signatur und einer höheren Versionsnummer darf installiert werden. */
    @Suppress("DEPRECATION")
    private fun verify(ctx: Context, apk: File) {
        val pm = ctx.packageManager
        val flag = PackageManager.GET_SIGNATURES
        val new = pm.getPackageArchiveInfo(apk.path, flag) ?: throw IOException("APK")
        val cur = pm.getPackageInfo(ctx.packageName, flag)
        fun sig(p: PackageInfo) = p.signatures?.map { it.toCharsString() }?.toSet()
        if (new.packageName != ctx.packageName || new.versionCode <= cur.versionCode) throw IOException("Version")
        if (sig(new) != null && sig(new) != sig(cur)) throw IOException("Signatur")
    }

    private fun commit(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out -> input.copyTo(out); session.fsync(out) }
            }
            val intent = Intent(ctx, InstallResultReceiver::class.java).setPackage(ctx.packageName)
            // Android trägt das Ergebnis in den Intent ein, deshalb muss er veränderbar sein (ab 12 ausdrücklich)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }

    fun finished(error: String?) = Handler(Looper.getMainLooper()).post { onResult?.invoke(error); onResult = null }
}

/** Empfängt das Ergebnis der Installation und zeigt bei Bedarf Androids Bestätigungsfenster. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return Unit.also { Updater.finished("?") }
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.finished(null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.finished("")
            else -> Updater.finished(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Code $status")
        }
    }
}
