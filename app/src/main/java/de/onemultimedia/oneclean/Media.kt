package de.onemultimedia.oneclean

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import java.io.InputStream
import java.security.MessageDigest

private const val MB = 1024L * 1024

/** Fotos und Videos aus der Mediathek. Die Mediathek wird einmal gelesen und dann nach Gruppen aufgeteilt. */
class MediaScan(private val ctx: Context, private val job: Job) {
    private val images: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private val videos: Uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    private val all: List<Entry> by lazy { query(images, Kind.IMAGE, false) + query(videos, Kind.VIDEO, false) }

    @Suppress("DEPRECATION")
    private fun query(base: Uri, kind: Kind, trashed: Boolean): List<Entry> {
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val out = ArrayList<Entry>()
        val cursor = if (trashed) {
            if (Build.VERSION.SDK_INT < 30) return out
            ctx.contentResolver.query(base, cols, Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }, null)
        } else ctx.contentResolver.query(base, cols, null, null, null)
        cursor?.use { c ->
            while (c.moveToNext()) {
                val size = c.getLong(2)
                if (size <= 0) continue
                val path = c.getString(4)
                // Das ältere der beiden Daten: Kopieren setzt „hinzugefügt“ neu, das Änderungsdatum bleibt oft erhalten
                val added = c.getLong(3)
                val modified = c.getLong(5)
                val date = if (modified in 1 until added) modified else added
                out.add(
                    Entry(
                        c.getString(1) ?: tr("Datei"), size, date * 1000, kind,
                        ContentUris.withAppendedId(base, c.getLong(0)), path, folderOf(path),
                    ),
                )
            }
        }
        return out
    }

    private fun pick(f: (Entry) -> Boolean) = all.filter(f).map { it.copy() }.sortedByDescending { it.size }

    private fun Entry.inPath(vararg s: String) = path != null && s.any { path.contains(it, ignoreCase = true) }

    fun screenshots() = Group(Icons.screenshots, tr("Screenshots"), tr("Screenshots auf deinem Gerät."),
        pick { it.kind == Kind.IMAGE && it.inPath("screenshot", "bildschirmfoto") })

    fun messenger() = Group(Icons.chats, tr("Messenger-Medien"), tr("Fotos und Videos aus WhatsApp, Telegram, Signal und Messenger, die größten zuerst."),
        pick { it.inPath("/WhatsApp", "/Telegram", "/Signal", "/Messenger", "com.whatsapp") })

    fun bigPhotos() = Group(Icons.photo, tr("Große Fotos"), tr("Fotos über 8 MB, die größten zuerst."),
        pick { it.kind == Kind.IMAGE && it.size > 8 * MB })

    fun bigVideos() = Group(Icons.movie, tr("Große Videos"), tr("Videos über 100 MB, die größten zuerst."),
        pick { it.kind == Kind.VIDEO && it.size > 100 * MB })

    fun mediumVideos() = Group(Icons.video, tr("Mittelgroße Videos"), tr("Videos zwischen 20 und 100 MB."),
        pick { it.kind == Kind.VIDEO && it.size in 20 * MB..100 * MB })

    fun old(): Group {
        val limit = System.currentTimeMillis() - 365L * 86400_000
        return Group(Icons.old, tr("Alte Fotos und Videos"), tr("Dateien über 5 MB, die älter als ein Jahr sind."),
            pick { it.date < limit && it.size > 5 * MB })
    }

    fun trash() = Group(Icons.trash, tr("Papierkorb der Galerie"), tr("Gelöschte Fotos und Videos, die noch im Papierkorb liegen."),
        (query(images, Kind.IMAGE, true) + query(videos, Kind.VIDEO, true)).sortedByDescending { it.size }, safe = true)

    fun duplicates() = Group(Icons.copies, tr("Doppelte Fotos und Videos"), tr("Gleicher Inhalt: das älteste Exemplar bleibt erhalten, die Kopien werden angezeigt."),
        findDuplicates(all, job) { ctx.contentResolver.openInputStream(it.uri!!) }, safe = true)
}

private fun Entry.copy(keep: Entry? = null, info: String = this.info) = Entry(name, size, date, kind, uri, path, info, keep)

/** Ordner relativ zum Speicher, z. B. „DCIM/Camera“. */
fun folderOf(path: String?): String =
    path?.substringBeforeLast('/', "")?.replace(Regex("^/storage/(emulated/\\d+|[^/]+)/?"), "") ?: ""

/**
 * Findet Dateien mit exakt gleichem Inhalt. Verglichen wird in drei Stufen: Größe, Anfang der Datei,
 * dann der ganze Inhalt (SHA-256). So muss nur gelesen werden, was wirklich gleich sein kann.
 * Zurück kommen nur die Kopien. Das älteste Exemplar bleibt das Original.
 */
fun findDuplicates(all: List<Entry>, job: Job, open: (Entry) -> InputStream?): List<Entry> {
    val candidates = all.filter { it.size > 0 }.distinctBy { it.key }.groupBy { it.size }.values.filter { it.size > 1 }
    val total = candidates.sumOf { it.count() }
    var done = 0
    val out = ArrayList<Entry>()
    for (group in candidates) {
        for (head in group.groupBy { hash(it, 64 * 1024, job, open) }) {
            if (head.key == null || head.value.size < 2) continue
            val exact = if (head.value[0].size <= 64 * 1024) mapOf(head.key to head.value)
            else head.value.groupBy { hash(it, Long.MAX_VALUE, job, open) }
            for ((h, same) in exact) {
                if (h == null || same.size < 2) continue
                val sorted = same.sortedWith(compareBy({ it.date }, { it.name.length }, { it.key }))
                val original = sorted[0]
                for (copy in sorted.drop(1)) out.add(copy.copy(keep = original, info = copy.info + "\n" + tr("Original: %1\$s", original.info + "/" + original.name)))
            }
        }
        if (job.cancelled) return emptyList()
        done += group.count()
        job.progress("${done * 100 / total} %")
    }
    return out.sortedByDescending { it.size }
}

private fun hash(e: Entry, limit: Long, job: Job, open: (Entry) -> InputStream?): String? = try {
    open(e)?.use { s ->
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var left = limit
        while (left > 0) {
            if (job.cancelled) return null
            val n = s.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) break
            md.update(buf, 0, n)
            left -= n
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }
} catch (_: Exception) { null }
