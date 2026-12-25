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
import android.graphics.drawable.StateListDrawable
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

/** Symbol auf farbigem Grund. Die Zeichen stammen aus den Material Icons (Apache-Lizenz 2.0). */
class Icon(val res: Int, color: Long) { val color = color.toInt() }

object Icons {
    private const val BLUE = 0xFF2F7BF6
    private const val VIOLET = 0xFF7B5CF0
    private const val PINK = 0xFFE0457B
    private const val RED = 0xFFE5484D
    private const val ORANGE = 0xFFE8731A
    private const val GREEN = 0xFF1E9E5A
    private const val TEAL = 0xFF0C8F86
    private const val SLATE = 0xFF5D6B82

    val photos = Icon(R.drawable.i_photo_library, VIOLET)
    val copies = Icon(R.drawable.i_content_copy, BLUE)
    val screenshots = Icon(R.drawable.i_screenshot, VIOLET)
    val movie = Icon(R.drawable.i_movie, PINK)
    val video = Icon(R.drawable.i_videocam, RED)
    val photo = Icon(R.drawable.i_image, GREEN)
    val old = Icon(R.drawable.i_history, SLATE)
    val chats = Icon(R.drawable.i_forum, TEAL)
    val trash = Icon(R.drawable.i_delete, RED)
    val downloads = Icon(R.drawable.i_download, BLUE)
    val storage = Icon(R.drawable.i_sd_storage, TEAL)
    val pick = Icon(R.drawable.i_folder_open, ORANGE)
    val folder = Icon(R.drawable.i_folder, ORANGE)
    val files = Icon(R.drawable.i_description, BLUE)
    val big = Icon(R.drawable.i_sd_storage, PINK)
    val apk = Icon(R.drawable.i_android, GREEN)
    val cache = Icon(R.drawable.i_cleaning_services, TEAL)
    val apps = Icon(R.drawable.i_apps, GREEN)
    val sms = Icon(R.drawable.i_sms, BLUE)
    val call = Icon(R.drawable.i_call, GREEN)
    val missed = Icon(R.drawable.i_phone_missed, RED)
    val blocked = Icon(R.drawable.i_block, SLATE)
    val code = Icon(R.drawable.i_key, ORANGE)
    val company = Icon(R.drawable.i_business, VIOLET)
    val calendar = Icon(R.drawable.i_event, RED)
    val device = Icon(R.drawable.i_speed, SLATE)
    val update = Icon(R.drawable.i_system_update, TEAL)
    val bell = Icon(R.drawable.i_notifications, ORANGE)
    val language = Icon(R.drawable.i_language, BLUE)
    val privacy = Icon(R.drawable.i_lock, SLATE)
    val widgets = Icon(R.drawable.i_widgets, PINK)
    val warning = Icon(R.drawable.i_warning, ORANGE)
    val android = Icon(R.drawable.i_android, GREEN)
    val shield = Icon(R.drawable.i_shield, BLUE)
    val memory = Icon(R.drawable.i_memory, VIOLET)
    val battery = Icon(R.drawable.i_battery_full, GREEN)
    val person = Icon(R.drawable.i_person, SLATE)
    val phone = Icon(R.drawable.i_phone_android, SLATE)

    private val people = longArrayOf(BLUE, VIOLET, PINK, ORANGE, GREEN, TEAL)
    fun personColor(name: String) = people[Math.floorMod(name.hashCode(), people.size)].toInt()
}

/** Bausteine für die Oberfläche. Farben kommen aus colors.xml (hell und dunkel). */
class Ui(val act: Context) {
    val page = act.getColor(R.color.page)
    val card = act.getColor(R.color.card)
    val ink = act.getColor(R.color.ink)
    val muted = act.getColor(R.color.muted)
    val accent = act.getColor(R.color.accent)
    val tint = act.getColor(R.color.tint)
    val danger = act.getColor(R.color.danger)
    val line = act.getColor(R.color.line)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()

    fun bg(color: Int, radius: Int = 16) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    fun ripple(color: Int, radius: Int = 16) =
        RippleDrawable(ColorStateList.valueOf((muted and 0xFFFFFF) or 0x33000000), bg(color, radius), bg(Color.WHITE, radius))

    fun label(t: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(act).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) typeface = medium
        setLineSpacing(0f, 1.12f)
        hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NORMAL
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

    fun hero() = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(act.getColor(R.color.hero1), act.getColor(R.color.hero2))).apply { cornerRadius = dp(28).toFloat() }

    fun symbol(res: Int, color: Int) = ImageView(act).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(color) }

    /** Weißes Symbol auf farbigem Quadrat mit runden Ecken. */
    fun badge(i: Icon, size: Int = 44) = symbol(i.res, Color.WHITE).apply {
        background = bg(i.color, size * 3 / 10)
        val p = dp(size * 23 / 100)
        setPadding(p, p, p, p)
        minimumWidth = dp(size); minimumHeight = dp(size)
    }

    /** Runder Knopf nur mit Symbol, zum Beispiel „Zurück“. */
    fun iconButton(res: Int, desc: String, onClick: () -> Unit) = symbol(res, ink).apply {
        contentDescription = desc
        background = ripple(card, 24)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        isFocusable = true
        accessibilityDelegate = asButton
        setOnClickListener { onClick() }
    }

    /** Karte, in der mehrere Zeilen mit feinen Trennlinien untereinander stehen. */
    fun group() = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        background = bg(card, 22)
        clipToOutline = true
        dividerDrawable = android.graphics.drawable.InsetDrawable(GradientDrawable().apply { setColor(line); setSize(0, maxOf(1, dp(1))) }, dp(74), 0, 0, 0)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    /** Kachel auf der Startseite. */
    fun tile(i: Icon, title: String, onClick: () -> Unit) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        background = ripple(card, 22)
        setPadding(dp(16), dp(16), dp(8), dp(16))
        addView(badge(i, 46), LinearLayout.LayoutParams(dp(46), dp(46)))
        addView(label(title, 15f, ink, true).apply { setPadding(0, dp(14), 0, 0) })
        contentDescription = title
        accessibilityDelegate = asButton
        setOnClickListener { onClick() }
    }

    /** Zeile mit Symbol, Titel, Beschreibung und optional einem Wert rechts. */
    fun row(icon: Any?, title: String, desc: String, value: String? = null, end: View? = null, onClick: (() -> Unit)?): View {
        val row = LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = if (onClick != null) ripple(card, 0) else bg(card, 0)
            minimumHeight = dp(72)
            setPadding(dp(16), dp(12), dp(14), dp(12))
            if (onClick != null) setOnClickListener { onClick() }
        }
        val iconView: View? = when (icon) {
            is Icon -> badge(icon)
            is android.graphics.drawable.Drawable -> ImageView(act).apply { setImageDrawable(icon) }
            else -> null
        }
        if (iconView != null) row.addView(iconView, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(14) })
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(title, 16f, ink, true))
        // Bei großer Schrift steht der Wert unter dem Titel, sonst bleibt für den Text kein Platz
        val below = value != null && act.resources.configuration.fontScale > 1.2f
        if (below) col.addView(label(value!!, 15f, accent, true))
        if (desc.isNotEmpty()) col.addView(label(desc, 13.5f, muted))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (value != null && !below) row.addView(label(value, 15f, accent, true).apply { setPadding(dp(10), 0, 0, 0) })
        if (end != null) row.addView(end, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        else if (onClick != null) row.addView(symbol(R.drawable.i_chevron_right, muted).apply { alpha = 0.6f }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(4) })
        return row
    }
}

/** Ring mit dem belegten Anteil des Speichers. */
class Ring(ctx: Context, private val ui: Ui, private val used: Float) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = ui.dp(11).toFloat() }
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = ui.medium; color = Color.WHITE }

    override fun onDraw(c: Canvas) {
        val m = p.strokeWidth / 2
        val s = minOf(width, height) - m
        p.color = 0x33FFFFFF
        c.drawArc(m, m, s, s, 0f, 360f, false, p)
        p.color = if (used > 0.9f) 0xFFFFC24B.toInt() else Color.WHITE
        c.drawArc(m, m, s, s, -90f, 360f * used, false, p)
        t.textSize = ui.dp(24).toFloat()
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
    private class Holder(val box: CheckBox, val icon: ImageView, val letter: TextView, val image: ImageView, val name: TextView, val info: TextView, val size: TextView)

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
        val person = e.kind == Kind.CALL || e.kind == Kind.SMS
        val first = e.name.firstOrNull { it.isLetter() }.takeIf { person && e.name.firstOrNull()?.isLetter() == true }
        h.letter.visibility = if (first != null) View.VISIBLE else View.GONE
        h.icon.visibility = if (media || first != null) View.GONE else View.VISIBLE
if (first != null) { h.letter.text = first.uppercase(); h.letter.background = ui.bg(Icons.personColor(e.name), 26) }
        else if (!media) {
            val i = when (e.kind) { Kind.FOLDER -> Icons.folder; Kind.EVENT -> Icons.calendar; Kind.CALL, Kind.SMS -> Icons.person; else -> Icons.files }
            h.icon.setImageResource(i.res)
            h.icon.background = ui.bg(i.color, if (person) 26 else 14)
        }
        if (media) {
            Thumbs.load(e, h.image)
            h.image.contentDescription = tr("Vorschau")
            h.image.setOnClickListener { preview(e) }
        }
        v.setOnClickListener { e.selected = !e.selected; h.box.isChecked = e.selected; mark(v, e); changed() }
        mark(v, e)
        v.contentDescription = "${e.name}, ${h.info.text}, ${h.size.text}"
        return v
    }

    private fun mark(v: View, e: Entry) { v.background = ui.ripple(if (e.selected) ui.tint else ui.page, 0) }

    private fun create(): View {
        val c = ui.act
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(20), ui.dp(9), ui.dp(12), ui.dp(9)) }
        val box = CheckBox(c).apply { isClickable = false; isFocusable = false
            buttonDrawable = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_checked), c.getDrawable(R.drawable.i_check_circle))
                addState(intArrayOf(), c.getDrawable(R.drawable.i_radio_button_unchecked))
            }
            buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(ui.accent, ui.muted))
        }
        val icon = ui.symbol(R.drawable.i_description, Color.WHITE).apply { setPadding(ui.dp(13), ui.dp(13), ui.dp(13), ui.dp(13)) }
        val letter = ui.label("", 21f, Color.WHITE, true).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_GRAVITY }
        val image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = ui.bg(ui.line, 14); clipToOutline = true }
        val name = ui.label("", 15f, ui.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
        val info = ui.label("", 12.5f, ui.muted).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        val size = ui.label("", 14f, ui.ink).apply { setPadding(ui.dp(8), 0, 0, 0) }
        row.addView(letter, LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)).apply { marginEnd = ui.dp(14) })
        row.addView(icon, LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)).apply { marginEnd = ui.dp(14) })
        row.addView(image, LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)).apply { marginEnd = ui.dp(14) })
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(name); col.addView(info)
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(size)
        row.addView(box, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(10) })
        row.tag = Holder(box, icon, letter, image, name, info, size)
        return row
    }
}
