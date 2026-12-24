package de.onemultimedia.oneclean

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.CalendarContract.Events
import android.provider.CallLog
import android.provider.DocumentsContract
import android.provider.Telephony
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

/** Kalender: doppelte und alte Termine. Serientermine und schreibgeschützte Kalender (Feiertage) bleiben unberührt. */
object CalendarCleaner {
    class Result(val groups: List<Group>, val total: Int)

    fun scan(ctx: Context): Result? {
        val cols = arrayOf(
            Events._ID, Events.TITLE, Events.DTSTART, Events.DTEND, Events.ALL_DAY, Events.RRULE, Events.RDATE,
            Events.ORIGINAL_ID, Events.CALENDAR_ID, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.CALENDAR_DISPLAY_NAME,
        )
        val limit = System.currentTimeMillis() - 365L * 86400_000
        val seen = HashMap<String, Entry>()
        val dups = ArrayList<Entry>()
        val old = ArrayList<Entry>()
        var total = 0
        val cursor = ctx.contentResolver.query(
            Events.CONTENT_URI, cols, "${Events.DELETED}=0 AND ${Events.CALENDAR_ACCESS_LEVEL}>=${Events.CAL_ACCESS_CONTRIBUTOR}",
            null, "${Events.DTSTART} ASC, ${Events._ID} ASC",
        ) ?: return null
        cursor.use { c ->
            while (c.moveToNext()) {
                total++
                if (!c.getString(5).isNullOrEmpty() || !c.getString(6).isNullOrEmpty() || !c.isNull(7)) continue
                val title = c.getString(1)?.trim().orEmpty()
                val start = c.getLong(2)
                val end = if (c.isNull(3)) start else c.getLong(3)
                val allDay = c.getInt(4) == 1
                val fmt = if (allDay) DateFormat.getDateInstance(DateFormat.MEDIUM).apply { timeZone = TimeZone.getTimeZone("UTC") }
                else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                val uri = ContentUris.withAppendedId(Events.CONTENT_URI, c.getLong(0))
                val info = fmt.format(Date(start)) + " · " + c.getString(11).orEmpty()
                val key = listOf(c.getLong(8), title.lowercase(), start, end, allDay, c.getString(9).orEmpty().trim(), c.getString(10).orEmpty().trim()).joinToString("\u0001")
                val name = title.ifEmpty { tr("Ohne Titel") }
                val original = seen[key]
                val e = Entry(name, 0, start, Kind.EVENT, uri, info = info, keep = original)
                if (original != null) dups.add(e) else {
                    seen[key] = e
                    if (end < limit) old.add(e)
                }
            }
        }
        return Result(
            listOf(
                Group(Icons.copies, tr("Doppelte Termine"), tr("Das älteste Exemplar bleibt erhalten."), dups, safe = true),
                Group(Icons.old, tr("Alte Termine (älter als 1 Jahr)"), tr("Du entscheidest, was gelöscht wird."), old),
            ).filter { it.entries.isNotEmpty() }, total,
        )
    }
}

/** Löscht ausgewählte Einträge und meldet nur zurück, was wirklich weg ist. */
object Deleter {
    /** Kopien nur löschen, solange ihr Original noch da ist und nicht im selben Durchgang mitgelöscht wird. */
    fun protectOriginals(ctx: Context, items: List<Entry>): List<Entry> {
        val unique = items.distinctBy { it.key }
        val keys = unique.mapTo(HashSet()) { it.key }
        return unique.filter { it.keep == null || (it.keep.key !in keys && exists(ctx, it.keep)) }
    }

    private fun exists(ctx: Context, e: Entry): Boolean = try {
        when {
            e.kind == Kind.EVENT -> ctx.contentResolver.query(e.uri!!, arrayOf(Events.DELETED), null, null, null)?.use { it.moveToFirst() && it.getInt(0) == 0 } == true
            e.uri != null -> ctx.contentResolver.openFileDescriptor(e.uri, "r")?.use { true } == true
            else -> File(e.path!!).exists()
        }
    } catch (_: Exception) { false }

    fun delete(ctx: Context, items: List<Entry>, job: Job): List<Entry> {
        val done = ArrayList<Entry>()
        val (rows, items) = items.partition { it.kind == Kind.CALL || it.kind == Kind.SMS }
        rows.groupBy { it.kind }.forEach { (kind, list) ->
            deleteRows(ctx, if (kind == Kind.CALL) CallLog.Calls.CONTENT_URI else Telephony.Sms.CONTENT_URI, list, job, done)
        }
        items.forEachIndexed { i, e ->
            val ok = try {
                when (e.kind) {
                    Kind.IMAGE, Kind.VIDEO, Kind.EVENT -> ctx.contentResolver.delete(e.uri!!, null, null) > 0
                    Kind.DOC -> DocumentsContract.deleteDocument(ctx.contentResolver, e.uri!!)
                    Kind.FILE -> File(e.path!!).delete()
                    Kind.FOLDER -> deleteEmpty(File(e.path!!))
                    Kind.CALL, Kind.SMS -> false // schon oben erledigt
                }
            } catch (_: Exception) { false }
            if (ok) done.add(e)
            if (i % 20 == 0) job.progress("${(i + 1) * 100 / items.size} %")
        }
        if (Build.VERSION.SDK_INT < 30) {
            val paths = done.filter { it.kind == Kind.FILE }.mapNotNull { it.path }
            if (paths.isNotEmpty()) MediaScannerConnection.scanFile(ctx, paths.toTypedArray(), null, null)
        }
        return done
    }

    /** Anrufe und SMS in Blöcken löschen und danach nachsehen, was wirklich weg ist. */
    private fun deleteRows(ctx: Context, table: Uri, items: List<Entry>, job: Job, done: ArrayList<Entry>) {
        items.chunked(200).forEachIndexed { i, chunk ->
            val where = "_id IN (${chunk.joinToString(",") { ContentUris.parseId(it.uri!!).toString() }})"
            try {
                ctx.contentResolver.delete(table, where, null)
                val left = HashSet<Long>()
                ctx.contentResolver.query(table, arrayOf("_id"), where, null, null)!!.use { c -> while (c.moveToNext()) left.add(c.getLong(0)) }
                done.addAll(chunk.filter { ContentUris.parseId(it.uri!!) !in left })
            } catch (_: Exception) {}
            job.progress("${minOf(items.size, (i + 1) * 200) * 100 / items.size} %")
        }
    }

    /** Entfernt nur Ordner. Liegt inzwischen doch eine Datei darin, schlägt delete() fehl und sie bleibt erhalten. */
    private fun deleteEmpty(dir: File): Boolean {
        dir.listFiles()?.forEach { if (it.isDirectory) deleteEmpty(it) }
        return dir.delete()
    }
}

/** Installierte Apps: Größe, letzte Nutzung und Zwischenspeicher. Braucht den Zugriff auf Nutzungsdaten. */
object AppCleaner {
    class App(val pkg: String, val label: String, val size: Long, val cache: Long, val daysUnused: Int, val system: Boolean)

    @Suppress("DEPRECATION")
    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun scan(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val ssm = ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val now = System.currentTimeMillis()
        val used = usm.queryAndAggregateUsageStats(now - 365L * 86400_000, now)
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launch, 0).map { it.activityInfo.packageName }.distinct().filter { it != ctx.packageName }.mapNotNull { p ->
            try {
                val pi = pm.getPackageInfo(p, 0)
                val ai = pi.applicationInfo ?: return@mapNotNull null
                val st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, p, Process.myUserHandle())
                // Frisch installierte Apps gelten nicht als ungenutzt
                val last = maxOf(used[p]?.lastTimeUsed ?: 0L, pi.firstInstallTime)
                val days = ((now - last) / 86400_000L).toInt().coerceIn(0, 365)
                App(p, pm.getApplicationLabel(ai).toString(), st.appBytes + st.dataBytes, st.cacheBytes, days, ai.flags and ApplicationInfo.FLAG_SYSTEM != 0)
            } catch (_: Exception) { null }
        }
    }

    /** Zwischenspeicher aller Apps zusammen; -1, wenn unbekannt. */
    fun totalCache(ctx: Context): Long = try {
        if (!hasUsageAccess(ctx)) -1 else (ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager)
            .queryStatsForUser(StorageManager.UUID_DEFAULT, Process.myUserHandle()).cacheBytes
    } catch (_: Exception) { -1 }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
