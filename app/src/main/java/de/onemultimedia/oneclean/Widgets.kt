package de.onemultimedia.oneclean

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.RemoteViews
import java.util.UUID

/** Widgets für den Startbildschirm. „Reinigen“ öffnet die App und löscht dort sofort, was sicher weg kann. */
object Widgets {
    const val OPEN = "open"
    const val TOKEN = "token"

    /** Zufälliger Schlüssel, den nur die eigenen Widgets kennen. */
    fun token(ctx: Context): String {
        val p = ctx.getSharedPreferences("oneclean", Context.MODE_PRIVATE)
        return p.getString("widget_token", null) ?: UUID.randomUUID().toString().also { p.edit().putString("widget_token", it).commit() }
    }

    val all = listOf(BigWidget::class.java, SmallWidget::class.java, QuickWidget::class.java)

    fun placed(ctx: Context) = all.any { AppWidgetManager.getInstance(ctx)?.getAppWidgetIds(ComponentName(ctx, it))?.isNotEmpty() == true }

    /** Bringt alle Widgets auf den neuesten Stand, zum Beispiel nach dem Aufräumen. */
    fun refresh(ctx: Context) {
        val m = AppWidgetManager.getInstance(ctx) ?: return // Geräte ohne Widgets
        for (c in all) {
            val ids = m.getAppWidgetIds(ComponentName(ctx, c))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(ctx, c))
        }
    }

    fun views(ctx: Context, c: Class<*>): RemoteViews = when (c) {
        BigWidget::class.java -> RemoteViews(ctx.packageName, R.layout.widget_big).apply {
            val sp = StorageInfo.space()
            setImageViewBitmap(R.id.ring, ring(ctx, sp, 92))
            setTextViewText(R.id.text, tr("%1\$s frei von %2\$s", size(sp.free), size(sp.total)))
            setTextViewText(R.id.check, tr("Jetzt reinigen"))
            setOnClickPendingIntent(R.id.check, open(ctx, "clean"))
            setOnClickPendingIntent(android.R.id.background, open(ctx, "home"))
        }
        SmallWidget::class.java -> RemoteViews(ctx.packageName, R.layout.widget_small).apply {
            val sp = StorageInfo.space()
            setImageViewBitmap(R.id.ring, ring(ctx, sp, 110))
            setTextViewText(R.id.text, tr("%1\$s frei", size(sp.free)))
            setTextViewText(R.id.check, tr("Reinigen"))
            setOnClickPendingIntent(android.R.id.background, open(ctx, "clean"))
        }
        else -> RemoteViews(ctx.packageName, R.layout.widget_quick).apply {
            setTextViewText(R.id.check_text, tr("Reinigen"))
            setTextViewText(R.id.photos_text, tr("Fotos"))
            setTextViewText(R.id.calls_text, tr("Anrufe"))
            setTextViewText(R.id.calendar_text, tr("Kalender"))
            for ((id, target) in listOf(R.id.check to "clean", R.id.photos to "photos", R.id.sms to "sms", R.id.calls to "calls", R.id.calendar to "calendar"))
                setOnClickPendingIntent(id, open(ctx, target))
            if (!ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
                setViewVisibility(R.id.sms, View.GONE)
                setViewVisibility(R.id.calls, View.GONE)
            }
        }
    }

    private fun size(b: Long) = formatSize(b).replace(' ', '\u00A0')

    private fun ring(ctx: Context, sp: StorageInfo.Space, dp: Int): Bitmap {
        val px = (dp * ctx.resources.displayMetrics.density).toInt()
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        Ring(ctx, Ui(ctx), 1f - sp.free.toFloat() / sp.total.coerceAtLeast(1)).apply { layout(0, 0, px, px); draw(Canvas(b)) }
        return b
    }

    private fun open(ctx: Context, target: String): PendingIntent = PendingIntent.getActivity(
        ctx, target.hashCode(),
        Intent(ctx, MainActivity::class.java).setAction("de.onemultimedia.oneclean.$target").putExtra(OPEN, target)
            .apply { if (target == "clean") putExtra(TOKEN, token(ctx)) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

abstract class BaseWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) {
        I18n.init(ctx)
        m.updateAppWidget(ids, Widgets.views(ctx, javaClass))
    }
}

class BigWidget : BaseWidget()
class SmallWidget : BaseWidget()
class QuickWidget : BaseWidget()
