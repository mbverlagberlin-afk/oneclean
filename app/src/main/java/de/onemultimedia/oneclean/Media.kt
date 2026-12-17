package de.onemultimedia.oneclean

import android.app.usage.StorageStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import java.security.MessageDigest

/** Fotos und Videos über die MediaStore-Schnittstelle: Screenshots, sehr große Videos, doppelte Dateien. */
object MediaCleaner {

    data class Item(val uri: Uri, val name: String, val size: Long, val added: Long)

    private val imageBase: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private val videoBase: Uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    @Suppress("DEPRECATION")
    private fun query(ctx: Context, base: Uri, where: String?, args: Array<String>?): List<Item> {
        val out = ArrayList<Item>()
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED,
        )
        ctx.contentResolver.query(base, cols, where, args, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(Item(ContentUris.withAppendedId(base, id), c.getString(1) ?: tr("Datei"), c.getLong(2), c.getLong(3)))
            }
        }
        return out
    }

    fun screenshots(ctx: Context): List<Item> =
        query(ctx, imageBase, "${MediaStore.MediaColumns.DATA} LIKE ?", arrayOf("%creenshot%"))
            .sortedByDescending { it.size }

    /** Fotos und Videos aus Messengern (WhatsApp, Telegram, Signal …), größte zuerst. */
    fun messenger(ctx: Context): List<Item> {
        val w = "(${MediaStore.MediaColumns.DATA} LIKE ? OR ${MediaStore.MediaColumns.DATA} LIKE ? OR ${MediaStore.MediaColumns.DATA} LIKE ? OR ${MediaStore.MediaColumns.DATA} LIKE ?)"
        val a = arrayOf("%WhatsApp%", "%Telegram%", "%Signal%", "%Messenger%")
        return (query(ctx, imageBase, w, a) + query(ctx, videoBase, w, a)).sortedByDescending { it.size }
    }

    /** Sehr große Fotos (über 8 MB). */
    fun bigPhotos(ctx: Context): List<Item> =
        query(ctx, imageBase, "${MediaStore.MediaColumns.SIZE} > ?", arrayOf((8L * 1024 * 1024).toString()))
            .sortedByDescending { it.size }

    /** Videos von 20 bis 100 MB. */
    fun mediumVideos(ctx: Context): List<Item> =
        query(ctx, videoBase, "${MediaStore.MediaColumns.SIZE} BETWEEN ? AND ?", arrayOf((20L * 1024 * 1024).toString(), (100L * 1024 * 1024).toString()))
            .sortedByDescending { it.size }

    /** Älteste Fotos und Videos zuerst: Dateien, die älter als ein Jahr sind. */
    fun oldMedia(ctx: Context): List<Item> {
        val limit = (System.currentTimeMillis() / 1000 - 365L * 86400).toString()
        val w = "${MediaStore.MediaColumns.DATE_ADDED} < ? AND ${MediaStore.MediaColumns.SIZE} > ?"
        val a = arrayOf(limit, (5L * 1024 * 1024).toString())
        return (query(ctx, imageBase, w, a) + query(ctx, videoBase, w, a)).sortedByDescending { it.size }
    }

    /** Papierkorb der Galerie (ab Android 11). Dort liegen gelöschte Fotos und Videos noch bis zu 30 Tage. */
    fun trash(ctx: Context): List<Item> {
        if (android.os.Build.VERSION.SDK_INT < 30) return emptyList()
        val out = ArrayList<Item>()
        for (base in listOf(imageBase, videoBase)) {
            val b = android.os.Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            }
            ctx.contentResolver.query(
                base,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED),
                b, null,
            )?.use { c ->
                while (c.moveToNext()) out.add(Item(ContentUris.withAppendedId(base, c.getLong(0)), c.getString(1) ?: tr("Datei"), c.getLong(2), c.getLong(3)))
            }
        }
        return out.sortedByDescending { it.size }
    }

    fun bigVideos(ctx: Context): List<Item> =
        query(ctx, videoBase, "${MediaStore.MediaColumns.SIZE} > ?", arrayOf((100L * 1024 * 1024).toString()))
            .sortedByDescending { it.size }

    /** Doppelte Fotos/Videos: gleiche Größe und gleicher Inhalt (SHA-256). Das älteste Exemplar bleibt erhalten. */
    fun duplicates(ctx: Context): List<Item> {
        val all = query(ctx, imageBase, null, null) + query(ctx, videoBase, null, null)
        val result = ArrayList<Item>()
        for ((_, group) in all.filter { it.size > 0 }.groupBy { it.size }) {
            if (group.size < 2) continue
            val byHash = HashMap<String, MutableList<Item>>()
            for (it in group) {
                val h = hash(ctx, it.uri) ?: continue
                byHash.getOrPut(h) { ArrayList() }.add(it)
            }
            for ((_, same) in byHash) {
                if (same.size < 2) continue
                result.addAll(same.sortedBy { it.added }.drop(1))
            }
        }
        return result.sortedByDescending { it.size }
    }

    private fun hash(ctx: Context, uri: Uri): String? {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val stream = ctx.contentResolver.openInputStream(uri) ?: return null
            stream.use { s ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) { null }
    }
}

/** Speicherübersicht und App-Zwischenspeicher. */
object StorageInfo {

    data class Space(val total: Long, val free: Long)

    fun space(): Space {
        val s = StatFs(Environment.getDataDirectory().path)
        return Space(s.totalBytes, s.availableBytes)
    }

    data class CacheApp(val pkg: String, val label: String, val cacheBytes: Long)

    /** Apps mit spürbarem Zwischenspeicher (ab 5 MB), größte zuerst. Braucht den Zugriff auf Nutzungsdaten. */
    fun cacheApps(ctx: Context): List<CacheApp> {
        val pm = ctx.packageManager
        val ssm = ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val out = ArrayList<CacheApp>()
        @Suppress("DEPRECATION")
        for (ai in pm.getInstalledApplications(PackageManager.GET_META_DATA)) {
            if (ai.packageName == ctx.packageName) continue
            try {
                val st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, android.os.Process.myUserHandle())
                if (st.cacheBytes >= 5L * 1024 * 1024) out.add(CacheApp(ai.packageName, pm.getApplicationLabel(ai).toString(), st.cacheBytes))
            } catch (_: Exception) {}
        }
        return out.sortedByDescending { it.cacheBytes }
    }
}


/** Eigener Zwischenspeicher von OneClean. */
object OwnCache {
    fun size(ctx: Context): Long = dirSize(ctx.cacheDir) + (ctx.externalCacheDir?.let { dirSize(it) } ?: 0L)
    fun clear(ctx: Context): Long {
        val before = size(ctx)
        ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        ctx.externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() }
        return before
    }
    private fun dirSize(f: java.io.File): Long =
        if (f.isFile) f.length() else (f.listFiles()?.sumOf { dirSize(it) } ?: 0L)
}
