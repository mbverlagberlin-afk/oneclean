package de.onemultimedia.oneclean

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import java.io.File

private const val DAY = 86400_000L
private const val LARGE = 100L * 1024 * 1024
private val TEMP_EXT = setOf("tmp", "temp", "log", "crdownload", "part", "partial")
private val APK_EXT = setOf("apk", "apks", "xapk", "apkm")
private val MEDIA_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng", "mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v")

fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

object Access {
    /** Darf die App den gemeinsamen Speicher direkt lesen und aufräumen? */
    fun files(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Kann dieser Zugriff überhaupt angefragt werden? (Play-Version ab Android 11: nein) */
    val filesPossible: Boolean get() = Build.VERSION.SDK_INT < 30 || Flavor.FULL_STORAGE
}

/** Durchsucht den gemeinsamen Speicher (und Speicherkarten) direkt. Android/data und Android/obb sind von Android gesperrt. */
class FileScan(private val ctx: Context, private val job: Job) {
    private val temp = ArrayList<Entry>()
    private val empty = ArrayList<Entry>()
    private val apkInstalled = ArrayList<Entry>()
    private val apkOther = ArrayList<Entry>()
    private val large = ArrayList<Entry>()
    private val oldDownloads = ArrayList<Entry>()
    private val documents = ArrayList<Entry>()
    private val now = System.currentTimeMillis()
    private var count = 0

    private fun roots(): List<File> = ctx.getExternalFilesDirs(null).filterNotNull().mapNotNull { f ->
        val i = f.path.indexOf("/Android/")
        if (i > 0) File(f.path.substring(0, i)) else null
    }

    fun all(): List<Group> { for (r in roots()) walk(r, r, 0); return groups() }

    fun downloads(): List<Group> {
        for (r in roots()) File(r, "Download").let { if (it.isDirectory) walk(r, it, 1) }
        return groups()
    }

    private fun groups(): List<Group> {
        if (job.cancelled) return emptyList()
        val dups = findDuplicates(documents, job) { File(it.path!!).inputStream() }
        fun List<Entry>.bySize() = sortedByDescending { it.size }
        return listOf(
            Group(Icons.trash, tr("Temporäre Dateien und Logs"), tr("Reste von Downloads und Apps, die älter als 7 Tage sind."), temp.bySize(), safe = true),
            Group(Icons.files, tr("Doppelte Dateien"), tr("Gleicher Inhalt: das älteste Exemplar bleibt erhalten, die Kopien werden angezeigt."), dups, safe = true),
            Group(Icons.apk, tr("Installierte APK-Dateien"), tr("Installationsdateien von Apps, die schon in dieser oder einer neueren Version installiert sind."), apkInstalled.bySize(), safe = true),
            Group(Icons.folder, tr("Leere Ordner"), tr("Du entscheidest, was gelöscht wird."), empty, safe = true),
            Group(Icons.apk, tr("Alte APK-Dateien"), tr("Installationsdateien von Apps, die nicht installiert sind."), apkOther.bySize()),
            Group(Icons.big, tr("Große Dateien (über 100 MB)"), tr("Du entscheidest, was gelöscht wird."), large.bySize()),
            Group(Icons.downloads, tr("Alte Downloads"), tr("Dateien im Download-Ordner, die älter als 90 Tage sind."), oldDownloads.bySize()),
        ).filter { it.entries.isNotEmpty() }
    }

    /** Liefert true, wenn im Ordner (auch tiefer) mindestens eine Datei liegt oder er nicht lesbar ist. */
    private fun walk(root: File, dir: File, depth: Int): Boolean {
        if (job.cancelled || depth > 25) return true
        val children = dir.listFiles() ?: return true
        val rel = dir.path.removePrefix(root.path).trimStart('/')
        val system = rel == "Android" || rel.startsWith("Android/")
        val emptyHere = ArrayList<File>()
        var hasFiles = false
        for (f in children) {
            if (f.isDirectory) {
                if (rel == "Android" && (f.name == "data" || f.name == "obb")) { hasFiles = true; continue }
                if (walk(root, f, depth + 1)) hasFiles = true else emptyHere.add(f)
            } else {
                hasFiles = true
                if (++count % 500 == 0) job.progress(tr("%1\$s Einträge", count))
                if (!system) file(f, rel) else if (f.length() >= LARGE && ext(f.name) !in MEDIA_EXT) large.add(entry(f))
            }
        }
        // Nur den obersten leeren Ordner melden. Standardordner (oberste Ebene, DCIM) und frisch angelegte Ordner bleiben stehen.
        if (depth >= 1 && !system && rel != "DCIM" && (hasFiles || depth == 1)) {
            for (e in emptyHere) if (!e.name.startsWith(".") && now - e.lastModified() >= DAY)
                empty.add(Entry(e.name, 0, e.lastModified(), Kind.FOLDER, path = e.path, info = folderOf(e.path)))
        }
        return hasFiles
    }

    private fun entry(f: File, info: String = folderOf(f.path)) = Entry(f.name, f.length(), f.lastModified(), Kind.FILE, path = f.path, info = info)

    private fun file(f: File, rel: String) {
        val x = ext(f.name)
        val age = now - f.lastModified()
        val download = rel == "Download" || rel.startsWith("Download/")
        if (f.name.startsWith(".")) return
        if (x in TEMP_EXT) { if (age > 7 * DAY) temp.add(entry(f)); return }
        if (x in APK_EXT) { apk(f, x); return }
        if (x in MEDIA_EXT) { if (download && age > 90 * DAY) oldDownloads.add(entry(f)); return }
        if (f.length() >= LARGE) large.add(entry(f))
        else if (download && age > 90 * DAY) oldDownloads.add(entry(f))
        if (download || rel.startsWith("Documents")) documents.add(entry(f))
    }

    @Suppress("DEPRECATION")
    private fun apk(f: File, x: String) {
        val pm = ctx.packageManager
        val info = if (x == "apk") try { pm.getPackageArchiveInfo(f.path, 0) } catch (_: Exception) { null } else null
        val installed = info?.let { try { pm.getPackageInfo(it.packageName, 0) } catch (_: Exception) { null } }
        if (info != null && installed != null && installed.versionCode >= info.versionCode) {
            apkInstalled.add(entry(f, "✓ " + (installed.applicationInfo?.let { pm.getApplicationLabel(it) } ?: info.packageName)))
        } else apkOther.add(entry(f))
    }
}

/** Ordner, den der Nutzer über Androids Ordnerauswahl freigibt. Funktioniert ohne Speicherzugriff. */
class TreeScan(private val cr: ContentResolver, private val tree: Uri, private val job: Job) {
    private val apk = ArrayList<Entry>()
    private val temp = ArrayList<Entry>()
    private val large = ArrayList<Entry>()
    private val empty = ArrayList<Entry>()

    fun run(): List<Group> {
        walk(DocumentsContract.getTreeDocumentId(tree), "", 0)
        return listOf(
            Group(Icons.trash, tr("Temporäre Dateien und Logs"), tr("Du entscheidest, was gelöscht wird."), temp),
            Group(Icons.apk, tr("Alte APK-Dateien"), tr("Du entscheidest, was gelöscht wird."), apk),
            Group(Icons.big, tr("Große Dateien (über 100 MB)"), tr("Du entscheidest, was gelöscht wird."), large),
            Group(Icons.folder, tr("Leere Ordner"), tr("Du entscheidest, was gelöscht wird."), empty),
        ).filter { it.entries.isNotEmpty() }
    }

    private fun walk(docId: String, rel: String, depth: Int): Boolean {
        if (depth > 25 || job.cancelled) return true
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        class Row(val id: String, val name: String, val dir: Boolean, val size: Long, val date: Long)
        val rows = ArrayList<Row>()
        val cursor = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), cols, null, null, null) ?: return true
        cursor.use { c ->
            while (c.moveToNext()) rows.add(Row(c.getString(0), c.getString(1) ?: "", c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4)))
        }
        var hasFiles = false
        for (r in rows) {
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, r.id)
            fun e() = Entry(r.name, r.size, r.date, Kind.DOC, uri, info = rel)
            if (r.dir) {
                if (walk(r.id, "$rel/${r.name}".trim('/'), depth + 1)) hasFiles = true
                else if (!r.name.startsWith(".")) empty.add(e())
            } else {
                hasFiles = true
                val x = ext(r.name)
                when {
                    x in APK_EXT -> apk.add(e())
                    x in TEMP_EXT -> temp.add(e())
                    r.size >= LARGE -> large.add(e())
                }
            }
        }
        return hasFiles
    }
}

object StorageInfo {
    class Space(val total: Long, val free: Long)

    fun space(): Space {
        val s = StatFs(Environment.getDataDirectory().path)
        return Space(s.totalBytes, s.availableBytes)
    }
}

/** Eigener Zwischenspeicher der App (z. B. geladene Updates). */
object OwnCache {
    fun size(ctx: Context): Long = dirs(ctx).sumOf { d -> d.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
    fun clear(ctx: Context) = dirs(ctx).forEach { d -> d.listFiles()?.forEach { it.deleteRecursively() } }
    private fun dirs(ctx: Context) = listOfNotNull(ctx.cacheDir, ctx.externalCacheDir)
}
