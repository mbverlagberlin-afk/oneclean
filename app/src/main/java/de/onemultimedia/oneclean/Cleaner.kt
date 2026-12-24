package de.onemultimedia.oneclean

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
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
import android.provider.CalendarContract.Instances
import android.provider.CallLog
import android.provider.DocumentsContract
import android.provider.Telephony
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Kalender: vergangene und doppelte Termine. Zukünftige Termine und schreibgeschützte Kalender (Feiertage) bleiben unberührt.
 * Läuft eine Serie noch, wird ihr Anfang auf den nächsten Termin verschoben: Alles davor ist weg, alles danach bleibt.
 */
object CalendarCleaner {
    /** [invited] = Serien, die nur der Einladende ändern darf. */
    class Result(val groups: List<Group>, val total: Int, val invited: Int)

    private class Row(val e: Entry, val id: Long, val start: Long, val over: Long, val allDay: Boolean, val series: Boolean, val fixed: Boolean, val original: Long, val originalTime: Long)
    private class Instance(val begin: Long, val end: Long)

    private const val DAY = 86400_000L

    /** Ganztägige Termine stehen in UTC, gelten aber für den Tag in der Zeitzone des Handys. */
    private fun wall(t: Long, allDay: Boolean) = if (allDay) t + TimeZone.getDefault().getOffset(t) else t

    fun scan(ctx: Context): Result? {
        val cols = arrayOf(
            Events._ID, Events.TITLE, Events.DTSTART, Events.DTEND, Events.ALL_DAY, Events.RRULE, Events.RDATE,
            Events.ORIGINAL_ID, Events.CALENDAR_ID, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.CALENDAR_DISPLAY_NAME, Events.LAST_DATE,
            Events.ORIGINAL_INSTANCE_TIME, Events.STATUS, Events.ORGANIZER, Events.OWNER_ACCOUNT, Events.GUESTS_CAN_MODIFY,
        )
        val now = System.currentTimeMillis()
        val seen = HashMap<String, Entry>()
        val dups = ArrayList<Entry>()
        val rows = ArrayList<Row>()
        val cursor = ctx.contentResolver.query(
            Events.CONTENT_URI, cols, "${Events.DELETED}=0 AND ${Events.CALENDAR_ACCESS_LEVEL}>=${Events.CAL_ACCESS_CONTRIBUTOR}",
            null, "${Events.DTSTART} ASC, ${Events._ID} ASC",
        ) ?: return null
        cursor.use { c ->
            while (c.moveToNext()) {
                if (!c.isNull(7) && c.getInt(14) == Events.STATUS_CANCELED) continue // schon gelöschter Einzeltermin einer Serie
                val series = !c.getString(5).isNullOrEmpty() || !c.getString(6).isNullOrEmpty()
                val title = c.getString(1)?.trim().orEmpty()
                val start = c.getLong(2)
                val allDay = c.getInt(4) == 1
                var end = if (c.isNull(3)) start else c.getLong(3)
                if (allDay) end = maxOf(end, start + DAY)
                val last = if (c.isNull(12)) 0L else c.getLong(12)
                val over = if (!series) end else if (last <= 0) Long.MAX_VALUE else maxOf(last, end)
                val fmt = if (allDay) DateFormat.getDateInstance(DateFormat.MEDIUM).apply { timeZone = TimeZone.getTimeZone("UTC") }
                else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                val uri = ContentUris.withAppendedId(Events.CONTENT_URI, c.getLong(0))
                val info = fmt.format(Date(start)) + " · " + c.getString(11).orEmpty()
                val name = title.ifEmpty { tr("Ohne Titel") }
                val from = c.getString(15).orEmpty()
                val own = c.getString(16).orEmpty()
                val invited = '@' in from && '@' in own && !from.equals(own, true) && c.getInt(17) == 0
                rows += Row(
                    Entry(name, 0, start, Kind.EVENT, uri, info = info), c.getLong(0), start, over, allDay, series, invited,
                    if (c.isNull(7)) 0 else c.getLong(7), c.getLong(13),
                )
                if (series || !c.isNull(7)) continue
                val key = listOf(c.getLong(8), title.lowercase(), start, end, allDay, c.getString(9).orEmpty().trim(), c.getString(10).orEmpty().trim()).joinToString("\u0001")
                val original = seen[key]
                if (original != null) dups.add(Entry(name, 0, start, Kind.EVENT, uri, info = info, keep = original)) else seen[key] = rows.last().e
            }
        }
        val starts = rows.filter { it.series }.associate { it.id to it.start }
        // Ein Einzeltermin wurde in die Zukunft verschoben: Dann darf die sonst beendete Serie nicht ganz verschwinden
        val alive = rows.filter { it.original != 0L && it.over >= wall(now, it.allDay) }.mapTo(HashSet()) { it.original }
        val invited = HashSet<Long>()

        // Jede Gruppe bekommt eigene Einträge, damit die Auswahl in einer Gruppe die anderen nicht verändert
        fun older(title: String, days: Int): Group {
            val cut = now - days * DAY
            val running = rows.filter { it.series && it.start < wall(cut, it.allDay) && it.over >= wall(cut, it.allDay) }
            val next = if (running.isEmpty()) emptyMap() else nextInstances(ctx, cut, running)
            val list = rows.mapNotNull { r ->
                val limit = wall(cut, r.allDay)
                val whole = Entry(r.e.name, 0, r.start, Kind.EVENT, r.e.uri, info = r.e.info)
                when {
                    // Geänderter Einzeltermin: Solange die Serie noch bis dahin zurückreicht, wird er mit ihr zusammen entfernt
                    r.original != 0L -> whole.takeIf { r.over < limit && r.originalTime < (starts[r.original] ?: Long.MAX_VALUE) }
                    !r.series -> whole.takeIf { r.over < limit }
                    r.over < limit -> whole.takeIf { r.id !in alive }
                    (next[r.id] ?: 0L) <= r.start -> null
                    r.fixed -> { invited += r.id; null }
                    else -> Entry(r.e.name, 0, r.start, Kind.EVENT, r.e.uri, info = tr("Serie: nur die vergangenen Termine") + " · " + r.e.info, trim = cut)
                }
            }
            return Group(
                Icons.old, title,
                tr("Alle sind ausgewählt. Tippe Termine an, die du behalten willst. Ist dein Kalender mit einem Konto verbunden, verschwinden die Termine auch auf deinen anderen Geräten."),
                list.reversed(), selectOnOpen = true, // neueste zuerst
            )
        }
        return Result(
            listOf(
                older(tr("Alle vergangenen Termine"), 0),
                older(tr("Vergangene Termine (älter als 1 Monat)"), 30),
                older(tr("Vergangene Termine (älter als 6 Monate)"), 182),
                older(tr("Vergangene Termine (älter als 1 Jahr)"), 365),
                Group(Icons.copies, tr("Doppelte Termine"), tr("Das älteste Exemplar bleibt erhalten."), dups, safe = true),
            ).filter { it.entries.isNotEmpty() }, rows.size, invited.size,
        )
    }

    /** Beginn des ersten Termins jeder Serie, der bei [cut] noch nicht vorbei ist. Android rechnet die Wiederholungen selbst aus. */
    private fun nextInstances(ctx: Context, cut: Long, series: List<Row>): Map<Long, Long> {
        val allDay = series.associate { it.id to it.allDay }
        val next = HashMap<Long, Long>()
        for (days in listOf(400, 3000)) { // seltene Termine, zum Beispiel alle zwei Jahre, brauchen einen längeren Blick
            query(ctx, cut - DAY, cut + days * DAY, null) { id, x ->
                val a = allDay[id]
                if (a != null && x.end > wall(cut, a) && id !in next) next[id] = x.begin
            }
            if (next.size == series.size) break
        }
        return next
    }

    private fun query(ctx: Context, from: Long, to: Long, event: Long?, found: (Long, Instance) -> Unit) {
        val uri = Instances.CONTENT_URI.buildUpon().apply { ContentUris.appendId(this, from); ContentUris.appendId(this, to) }.build()
        ctx.contentResolver.query(uri, arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.END), event?.let { "${Instances.EVENT_ID}=$it" }, null, "${Instances.BEGIN} ASC")
            ?.use { c -> while (c.moveToNext()) found(c.getLong(0), Instance(c.getLong(1), c.getLong(2))) }
    }

    /**
     * Entfernt alle Termine einer laufenden Serie, die bei [cut] vorbei waren. Danach wird nachgerechnet:
     * Stimmen die späteren Termine nicht mehr genau mit vorher überein, kommt der alte Stand zurück.
     */
    fun trim(ctx: Context, uri: Uri, cut: Long): Boolean {
        val cr = ctx.contentResolver
        val id = ContentUris.parseId(uri)
        val cols = arrayOf(Events.DTSTART, Events.DURATION, Events.RRULE, Events.RDATE, Events.EVENT_TIMEZONE, Events.ALL_DAY, Events.LAST_DATE, Events.DTEND)
        val old = ContentValues()
        var rule = ""
        var last = 0L
        var allDay = false
        cr.query(uri, cols, null, null, null)?.use { c ->
            if (!c.moveToFirst() || !c.getString(3).isNullOrEmpty()) return false
            rule = c.getString(2) ?: return false
            allDay = c.getInt(5) == 1
            last = if (c.isNull(6)) 0 else c.getLong(6)
            old.put(Events.DTSTART, c.getLong(0))
            old.put(Events.DURATION, c.getString(1) ?: "P${(c.getLong(7) - c.getLong(0)).coerceAtLeast(0) / 1000}S")
            old.put(Events.RRULE, rule)
            old.put(Events.EVENT_TIMEZONE, c.getString(4))
            old.put(Events.ALL_DAY, c.getInt(5))
            old.putNull(Events.DTEND)
        } ?: return false
        val limit = wall(cut, allDay)
        fun instances(days: Int) = ArrayList<Instance>().also { l -> query(ctx, cut - DAY, cut + days * DAY, id) { _, x -> l += x } }
        val days = if (instances(400).any { it.end > limit }) 1200 else 3000
        val before = instances(days).filter { it.end > limit }
        val first = before.firstOrNull() ?: return false
        if (first.begin <= old.getAsLong(Events.DTSTART)) return false
        val new = ContentValues(old).apply { put(Events.DTSTART, first.begin) }
        if (rule.contains("COUNT=", true)) { // „10 Mal“ würde vom neuen Anfang neu gezählt, deshalb steht dort jetzt das Enddatum
            if (last <= 0 || '\n' in rule) return false
            val until = SimpleDateFormat(if (allDay) "yyyyMMdd" else "yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                .format(Date(maxOf(first.begin, last - (first.end - first.begin))))
            new.put(Events.RRULE, rule.replace(Regex("COUNT=\\d+", RegexOption.IGNORE_CASE), "UNTIL=$until"))
        }
        if (cr.update(uri, new, null, null) == 0) return false
        val after = instances(days)
        val wanted = before.map { it.begin to it.end }
        if (after.filter { it.end > limit }.map { it.begin to it.end } != wanted || after.any { it.end <= limit }) {
            cr.update(uri, old, null, null)
            return false
        }
        // Verschobene oder geänderte Einzeltermine der Serie, die ebenfalls vorbei sind
        cr.query(Events.CONTENT_URI, arrayOf(Events._ID, Events.DTSTART, Events.DTEND, Events.STATUS), "${Events.ORIGINAL_ID}=$id AND ${Events.DELETED}=0 AND ${Events.ORIGINAL_INSTANCE_TIME}<${first.begin}", null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(3) != Events.STATUS_CANCELED && maxOf(c.getLong(1), c.getLong(2)) <= limit) cr.delete(ContentUris.withAppendedId(Events.CONTENT_URI, c.getLong(0)), null, null)
            }
        }
        return true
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
        val (series, single) = events.partition { it.trim > 0 }
        deleteEvents(ctx, single, job, done)
        series.forEachIndexed { i, e ->
            if (try { CalendarCleaner.trim(ctx, e.uri!!, e.trim) } catch (_: Exception) { false }) done.add(e)
            job.progress("${(i + 1) * 100 / series.size} %")
        }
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
