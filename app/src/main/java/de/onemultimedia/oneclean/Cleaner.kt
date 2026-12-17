package de.onemultimedia.oneclean

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Process
import android.provider.CalendarContract
import android.provider.DocumentsContract
import java.io.File

/** Kalender: doppelte und alte Termine finden und löschen. Serientermine bleiben unberührt. */
object CalendarCleaner {
    data class Event(val id: Long, val title: String, val start: Long, val end: Long)

    data class Result(val duplicates: List<Event>, val old: List<Event>, val total: Int)

    private const val YEAR_MS = 365L * 24 * 3600 * 1000

    fun scan(cr: ContentResolver, now: Long = System.currentTimeMillis()): Result {
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.RRULE,
        )
        val seen = HashSet<String>()
        val dups = ArrayList<Event>()
        val old = ArrayList<Event>()
        var total = 0
        cr.query(
            CalendarContract.Events.CONTENT_URI, projection,
            "${CalendarContract.Events.DELETED}=0", null,
            "${CalendarContract.Events.DTSTART} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                total++
                val rrule = c.getString(5)
                if (!rrule.isNullOrEmpty()) continue // Serientermine nie anfassen
                val title = c.getString(1) ?: ""
                val start = c.getLong(2)
                val end = if (c.isNull(3)) start else c.getLong(3)
                val ev = Event(c.getLong(0), title, start, end)
                val key = "${title.trim().lowercase()}|$start|$end|${c.getInt(4)}"
                if (!seen.add(key)) {
                    dups.add(ev)
                } else if (end < now - YEAR_MS) {
                    old.add(ev)
                }
            }
        }
        return Result(dups, old, total)
    }

    fun delete(cr: ContentResolver, events: List<Event>): Int {
        var n = 0
        for (e in events) {
            n += cr.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id), null, null)
        }
        return n
    }
}

/** Speicher: in einem vom Nutzer gewählten Ordner alte APKs, Temp-Dateien, große Dateien und leere Ordner finden. */
object StorageCleaner {
    enum class Kind(val label: String) {
        APK(tr("Alte APK-Dateien")),
        TEMP(tr("Temporäre Dateien und Logs")),
        LARGE(tr("Große Dateien (über 100 MB)")),
        EMPTY(tr("Leere Ordner")),
    }

    data class Item(val uri: Uri, val name: String, val size: Long, val kind: Kind)

    private const val LARGE = 100L * 1024 * 1024
    private val TEMP_EXT = setOf("tmp", "temp", "log", "bak", "crdownload", "part")

    fun scan(cr: ContentResolver, tree: Uri): List<Item> {
        val out = ArrayList<Item>()
        val root = DocumentsContract.getTreeDocumentId(tree)
        walk(cr, tree, root, out, 0)
        return out
    }

    private fun walk(cr: ContentResolver, tree: Uri, docId: String, out: MutableList<Item>, depth: Int): Boolean {
        if (depth > 8) return false
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        var count = 0
        cr.query(children, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                count++
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                val mime = c.getString(2)
                val size = if (c.isNull(3)) 0L else c.getLong(3)
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val hasChildren = walk(cr, tree, id, out, depth + 1)
                    if (!hasChildren) out.add(Item(uri, name, 0, Kind.EMPTY))
                } else {
                    val ext = name.substringAfterLast('.', "").lowercase()
                    when {
                        ext == "apk" -> out.add(Item(uri, name, size, Kind.APK))
                        ext in TEMP_EXT -> out.add(Item(uri, name, size, Kind.TEMP))
                        size >= LARGE -> out.add(Item(uri, name, size, Kind.LARGE))
                    }
                }
            }
        }
        return count > 0
    }

    fun delete(cr: ContentResolver, items: List<Item>): Int {
        var n = 0
        for (i in items) {
            try {
                if (DocumentsContract.deleteDocument(cr, i.uri)) n++
            } catch (_: Exception) {
            }
        }
        return n
    }
}

/** Apps: lange nicht genutzte Apps mit Größe anzeigen und die Deinstallation anstoßen. */
object AppCleaner {
    data class App(val pkg: String, val label: String, val sizeBytes: Long, val daysUnused: Int)

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun scan(ctx: Context, minDays: Int = 30): List<App> {
        val pm = ctx.packageManager
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, now - 365L * 86400000, now)
        val lastUsed = HashMap<String, Long>()
        for (s in stats) {
            val prev = lastUsed[s.packageName] ?: 0L
            if (s.lastTimeUsed > prev) lastUsed[s.packageName] = s.lastTimeUsed
        }
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pkgs = pm.queryIntentActivities(launch, 0).map { it.activityInfo.packageName }.toSet()
        val result = ArrayList<App>()
        for (p in pkgs) {
            if (p == ctx.packageName) continue
            val info = try { pm.getApplicationInfo(p, 0) } catch (_: Exception) { continue }
            if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            val last = lastUsed[p] ?: 0L
            val days = if (last == 0L) 365 else ((now - last) / 86400000L).toInt()
            if (days < minDays) continue
            val size = try { File(info.sourceDir).length() } catch (_: Exception) { 0L }
            result.add(App(p, pm.getApplicationLabel(info).toString(), size, days))
        }
        return result.sortedByDescending { it.sizeBytes }
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
