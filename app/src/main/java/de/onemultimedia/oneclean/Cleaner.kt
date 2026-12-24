package de.onemultimedia.oneclean

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.provider.CallLog
import android.provider.DocumentsContract
import android.provider.Telephony
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

/**
 * Kalender: vergangene und doppelte Termine. Zukünftige Termine, laufende Serien und schreibgeschützte Kalender
 * (Feiertage) bleiben unberührt. Eine Serie gilt als vergangen, wenn auch ihr letzter Termin vorbei ist.
 */
object CalendarCleaner {
    class Result(val groups: List<Group>, val total: Int)

    fun scan(ctx: Context): Result? {
        val cols = arrayOf(
            Events._ID, Events.TITLE, Events.DTSTART, Events.DTEND, Events.ALL_DAY, Events.RRULE, Events.RDATE,
            Events.ORIGINAL_ID, Events.CALENDAR_ID, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.CALENDAR_DISPLAY_NAME, Events.LAST_DATE,
        )
        val now = System.currentTimeMillis()
        val day = 86400_000L
        val seen = HashMap<String, Entry>()
        val dups = ArrayList<Entry>()
        val past = ArrayList<Pair<Entry, Long>>()
        val alive = HashSet<Long>()
        var total = 0
        val cursor = ctx.contentResolver.query(
            Events.CONTENT_URI, cols, "${Events.DELETED}=0 AND ${Events.CALENDAR_ACCESS_LEVEL}>=${Events.CAL_ACCESS_CONTRIBUTOR}",
            null, "${Events.DTSTART} ASC, ${Events._ID} ASC",
        ) ?: return null
        cursor.use { c ->
            while (c.moveToNext()) {
                total++
                if (!c.isNull(7)) { // einzelner verschobener Termin einer Serie: liegt er in der Zukunft, bleibt die ganze Serie
                    if (maxOf(c.getLong(2), c.getLong(3)) >= now - day) alive.add(c.getLong(7))
                    continue
                }
                val series = !c.getString(5).isNullOrEmpty() || !c.getString(6).isNullOrEmpty()
                val title = c.getString(1)?.trim().orEmpty()
                val start = c.getLong(2)
                val end = if (c.isNull(3)) start else c.getLong(3)
                val allDay = c.getInt(4) == 1
                val last = if (c.isNull(12)) 0L else c.getLong(12)
                if (series && last <= 0) continue // endlose Serie
                var over = if (series) maxOf(last, end) else end
                // Ganztägige Termine stehen in UTC und enden erst um Mitternacht in der Zeitzone des Handys
                if (allDay) over = maxOf(over, start + day).let { it - TimeZone.getDefault().getOffset(it) }
                val fmt = if (allDay) DateFormat.getDateInstance(DateFormat.MEDIUM).apply { timeZone = TimeZone.getTimeZone("UTC") }
                else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                val uri = ContentUris.withAppendedId(Events.CONTENT_URI, c.getLong(0))
                val info = fmt.format(Date(start)) + " · " + c.getString(11).orEmpty()
                val key = listOf(c.getLong(8), title.lowercase(), start, end, allDay, c.getString(9).orEmpty().trim(), c.getString(10).orEmpty().trim()).joinToString("\u0001")
                val name = title.ifEmpty { tr("Ohne Titel") }
                if (over < now) past.add(Entry(name, 0, start, Kind.EVENT, uri, info = info) to over)
                if (series) continue
                val original = seen[key]
                val e = Entry(name, 0, start, Kind.EVENT, uri, info = info, keep = original)
                if (original != null) dups.add(e) else seen[key] = e
            }
        }
        past.removeAll { ContentUris.parseId(it.first.uri!!) in alive }
        past.reverse() // neueste zuerst
        // Jede Gruppe bekommt eigene Einträge, damit die Auswahl in einer Gruppe die anderen nicht verändert
        fun older(title: String, days: Int) = Group(
            Icons.old, title,
            tr("Alle sind ausgewählt. Tippe Termine an, die du behalten willst. Ist dein Kalender mit einem Konto verbunden, verschwinden die Termine auch auf deinen anderen Geräten."),
            past.filter { it.second < now - days * day }.map { (e, _) -> Entry(e.name, 0, e.date, e.kind, e.uri, info = e.info) }, selectOnOpen = true,
        )
        return Result(
            listOf(
                older(tr("Alle vergangenen Termine"), 0),
                older(tr("Vergangene Termine (älter als 1 Monat)"), 30),
                older(tr("Vergangene Termine (älter als 6 Monate)"), 182),
                older(tr("Vergangene Termine (älter als 1 Jahr)"), 365),
                Group(Icons.copies, tr("Doppelte Termine"), tr("Das älteste Exemplar bleibt erhalten."), dups, safe = true),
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
        val (rows, others) = items.partition { it.kind == Kind.CALL || it.kind == Kind.SMS }
        val (events, items) = others.partition { it.kind == Kind.EVENT }
        deleteEvents(ctx, events, job, done)
        rows.groupBy { it.kind }.forEach { (kind, list) ->
            deleteRows(ctx, if (kind == Kind.CALL) CallLog.Calls.CONTENT_URI else Telephony.Sms.CONTENT_URI, list, job, done)
        }
        items.forEachIndexed { i, e ->
            val ok = try {
                when (e.kind) {
                    Kind.IMAGE, Kind.VIDEO -> ctx.contentResolver.delete(e.uri!!, null, null) > 0
                    Kind.DOC -> DocumentsContract.deleteDocument(ctx.contentResolver, e.uri!!)
                    Kind.FILE -> File(e.path!!).delete()
                    Kind.FOLDER -> deleteEmpty(File(e.path!!))
                    Kind.EVENT, Kind.CALL, Kind.SMS -> false // schon oben erledigt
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

    /** Termine in Blöcken löschen, das geht bei vielen hundert Terminen deutlich schneller als einzeln. */
    private fun deleteEvents(ctx: Context, items: List<Entry>, job: Job, done: ArrayList<Entry>) {
        items.chunked(50).forEachIndexed { i, chunk ->
            val gone = try {
                val ops = chunk.mapTo(ArrayList()) { ContentProviderOperation.newDelete(it.uri!!).build() }
                val r = ctx.contentResolver.applyBatch(CalendarContract.AUTHORITY, ops)
                chunk.filterIndexed { n, _ -> (r[n].count ?: 0) > 0 }
            } catch (_: Exception) {
                chunk.filter { e -> try { ctx.contentResolver.delete(e.uri!!, null, null) > 0 } catch (_: Exception) { false } }
            }
            done.addAll(gone)
            job.progress("${minOf(items.size, (i + 1) * 50) * 100 / items.size} %")
        }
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
