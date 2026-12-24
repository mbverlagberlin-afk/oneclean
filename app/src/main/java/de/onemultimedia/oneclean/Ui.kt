package de.onemultimedia.oneclean

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/** Bausteine für die Oberfläche. Farben kommen aus colors.xml (hell und dunkel). */
class Ui(val act: Activity) {
    val page = act.getColor(R.color.page)
    val card = act.getColor(R.color.card)
    val ink = act.getColor(R.color.ink)
    val muted = act.getColor(R.color.muted)
    val accent = act.getColor(R.color.accent)
    val tint = act.getColor(R.color.tint)
    val danger = act.getColor(R.color.danger)

    fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()

    fun bg(color: Int, radius: Int = 16) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    fun ripple(color: Int, radius: Int = 16) =
        RippleDrawable(ColorStateList.valueOf((muted and 0xFFFFFF) or 0x33000000), bg(color, radius), bg(Color.WHITE, radius))

    fun label(t: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(act).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setLineSpacing(0f, 1.12f)
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    /** Hauptknopf (gefüllt) oder Nebenknopf (hell). */
    fun button(t: String, primary: Boolean = true, size: Float = 17f, onClick: () -> Unit) = label(t, size, if (primary) onAccent() else accent, true).apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        minHeight = dp(52)
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = ripple(if (primary) accent else tint, 26)
        isFocusable = true
        accessibilityDelegate = asButton
        setOnClickListener { onClick() }
    }

    fun onAccent() = if (Color.luminance(accent) > 0.4f) Color.parseColor("#0E1621") else Color.WHITE

    private val asButton = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = "android.widget.Button"
        }
    }

    /** Zeile mit Symbol, Titel, Beschreibung und optional einem Wert rechts. */
    fun row(icon: Any?, title: String, desc: String, value: String? = null, onClick: (() -> Unit)?): View {
        val row = LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = if (onClick != null) ripple(card) else bg(card)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            if (onClick != null) setOnClickListener { onClick() }
        }
        val iconView: View? = when (icon) {
            is String -> label(icon, 22f, ink).apply {
                gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_GRAVITY; background = bg(tint, 14)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            is android.graphics.drawable.Drawable -> ImageView(act).apply { setImageDrawable(icon) }
            else -> null
        }
        if (iconView != null) row.addView(iconView, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(14) })
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(title, 16f, ink, true))
        if (desc.isNotEmpty()) col.addView(label(desc, 13.5f, muted))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (value != null) row.addView(label(value, 15f, accent, true).apply { setPadding(dp(10), 0, 0, 0) })
        return row
    }
}

/** Ring mit dem belegten Anteil des Speichers. */
class Ring(ctx: Context, private val ui: Ui, private val used: Float) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = ui.dp(11).toFloat() }
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; color = ui.ink }

    override fun onDraw(c: Canvas) {
        val m = p.strokeWidth
        val s = minOf(width, height) - m
        p.color = ui.tint
        c.drawArc(m, m, s, s, 0f, 360f, false, p)
        p.color = if (used > 0.9f) ui.danger else ui.accent
        c.drawArc(m, m, s, s, -90f, 360f * used, false, p)
        t.textSize = ui.dp(22).toFloat()
        c.drawText("${(used * 100).toInt()} %", (m + s) / 2, (m + s) / 2 - (t.ascent() + t.descent()) / 2, t)
    }
}

/** Vorschaubilder werden im Hintergrund geladen und zwischengespeichert. */
object Thumbs {
    private val cache = LruCache<String, Bitmap>(200)
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    @Suppress("DEPRECATION")
    fun load(e: Entry, into: ImageView) {
        into.tag = e.key
        val hit = cache.get(e.key)
        into.setImageBitmap(hit)
        if (hit != null) return
        val cr = into.context.applicationContext.contentResolver
        pool.execute {
            if (into.tag != e.key) return@execute
            val bmp = try {
                if (Build.VERSION.SDK_INT >= 29) cr.loadThumbnail(e.uri!!, Size(160, 160), null)
                else {
                    val id = e.uri!!.lastPathSegment!!.toLong()
                    if (e.kind == Kind.VIDEO) MediaStore.Video.Thumbnails.getThumbnail(cr, id, MediaStore.Video.Thumbnails.MICRO_KIND, null)
                    else MediaStore.Images.Thumbnails.getThumbnail(cr, id, MediaStore.Images.Thumbnails.MICRO_KIND, null)
                }
            } catch (_: Exception) { null } ?: return@execute
            cache.put(e.key, bmp)
            main.post { if (into.tag == e.key) into.setImageBitmap(bmp) }
        }
    }
}

/** Liste mit Auswahlkästchen. Hält auch bei Tausenden Dateien nur die sichtbaren Zeilen im Speicher. */
class EntryAdapter(private val ui: Ui, var items: List<Entry>, private val changed: () -> Unit, private val preview: (Entry) -> Unit) : BaseAdapter() {
    private class Holder(val box: CheckBox, val icon: TextView, val image: ImageView, val name: TextView, val info: TextView, val size: TextView)

    override fun getCount() = items.size
    override fun getItem(i: Int) = items[i]
    override fun getItemId(i: Int) = i.toLong()

    override fun getView(i: Int, old: View?, parent: ViewGroup): View {
        val v = old ?: create()
        val h = v.tag as Holder
        val e = items[i]
        val media = e.kind == Kind.IMAGE || e.kind == Kind.VIDEO
        h.box.isChecked = e.selected
        h.name.text = e.name
        val date = if (e.date > 0 && e.kind != Kind.EVENT && e.kind != Kind.CALL && e.kind != Kind.SMS) java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(e.date)) else ""
        h.info.text = listOf(date, e.info).filter { it.isNotEmpty() }.joinToString(" · ")
        h.size.text = if (e.size > 0) formatSize(e.size) else ""
        h.image.visibility = if (media) View.VISIBLE else View.GONE
        h.icon.visibility = if (media) View.GONE else View.VISIBLE
        h.icon.text = when (e.kind) { Kind.FOLDER -> "📁"; Kind.EVENT -> "📅"; Kind.CALL -> "📞"; Kind.SMS -> "📩"; else -> "📄" }
        if (media) {
            Thumbs.load(e, h.image)
            h.image.contentDescription = tr("Vorschau")
            h.image.setOnClickListener { preview(e) }
        }
        v.setOnClickListener { e.selected = !e.selected; h.box.isChecked = e.selected; changed() }
        v.contentDescription = "${e.name}, ${h.info.text}, ${h.size.text}"
        return v
    }

    private fun create(): View {
        val c = ui.act
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(8), ui.dp(8), ui.dp(14), ui.dp(8)); background = ui.ripple(ui.card, 0) }
        val box = CheckBox(c).apply { isClickable = false; isFocusable = false; minWidth = ui.dp(44) }
        val icon = ui.label("", 24f, ui.ink).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_GRAVITY }
        val image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = ui.bg(ui.tint, 8); clipToOutline = true }
        val name = ui.label("", 15f, ui.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
        val info = ui.label("", 12.5f, ui.muted).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        val size = ui.label("", 14f, ui.ink).apply { setPadding(ui.dp(8), 0, 0, 0) }
        row.addView(box)
        row.addView(icon, LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)).apply { marginEnd = ui.dp(12) })
        row.addView(image, LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)).apply { marginEnd = ui.dp(12) })
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(name); col.addView(info)
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(size)
        row.tag = Holder(box, icon, image, name, info, size)
        return row
    }
}
