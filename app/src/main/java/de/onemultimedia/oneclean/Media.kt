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
                out.add(Item(ContentUris.withAppendedId(base, id), c.getString(1) ?: "Datei", c.getLong(2), c.getLong(3)))
            }
        }
        return out
    }

    fun screenshots(ctx: Context): List<Item> =
        query(ctx, imageBase, "${MediaStore.MediaColumns.DATA} LIKE ?", arrayOf("%creenshot%"))
            .sortedByDescending { it.size }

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

    private fun hash(ctx: Context, uri: Uri): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        ctx.contentResolver.openInputStream(uri)?.use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        } ?: return null
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { null }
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
