package de.onemultimedia.oneclean

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

class MainActivity : Activity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var ui: Ui
    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout

    /** Offene Ansichten. Jede zeichnet sich aus vorhandenen Ergebnissen neu, „Zurück“ braucht also keine neue Suche. */
    private val screens = ArrayList<() -> Unit>()
    private var job: Job? = null
    private var update: Updater.Update? = null

    /** Wird beim Zurückkehren aus den Einstellungen fortgesetzt, sobald die Bedingung erfüllt ist. */
    private var waiting: Pair<() -> Boolean, () -> Unit>? = null
    private var onReturn: (() -> Unit)? = null
    private var afterPermission: ((Boolean) -> Unit)? = null
    private var afterResult: ((Int, Intent?) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        prefs = getSharedPreferences("oneclean", Context.MODE_PRIVATE)
        ui = Ui(this)
        root = FrameLayout(this).apply {
            setBackgroundColor(ui.page)
            layoutDirection = if (I18n.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            // Ab Android 15 zeichnen Apps hinter Status- und Navigationsleiste
            setOnApplyWindowInsetsListener { v, i ->
                @Suppress("DEPRECATION")
                v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
                i
            }
        }
        setContentView(root)
        go { showHome() }
        // Nach dem Drehen oder aus „Zuletzt verwendet“ nicht noch einmal ausführen
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openFromWidget(intent)
        welcomeAfterUpdate()
        if (!SmsCleaner.isDefault(this)) SmsCleaner.enableParts(this, false)
        if (Updater.ENABLED && prefs.getBoolean("auto_update", true)) searchUpdate(manual = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromWidget(intent)
    }

    override fun onStop() {
        super.onStop()
        Widgets.refresh(this)
    }

    /** Ein Widget öffnet die passende Ansicht. Läuft gerade ein Löschvorgang, bleibt der sichtbar. */
    private fun openFromWidget(intent: Intent) {
        val target = intent.getStringExtra(Widgets.OPEN) ?: return
        if (job?.cancellable == false) return
        job?.cancelled = true
        job = null
        waiting = null
        onReturn = null
        while (screens.size > 1) screens.removeAt(screens.lastIndex)
        render()
        when (target) {
            // Andere Apps dürfen die Startseite öffnen, aber keine Reinigung auslösen: Das kann nur das eigene Widget
            "clean" -> if (intent.getStringExtra(Widgets.TOKEN) == Widgets.token(this)) startClean()
            "photos" -> go { showPhotos() }
            "sms" -> openSms()
            "calls" -> openCalls()
            "calendar" -> openCalendar()
        }
    }

    override fun onDestroy() {
        job?.cancelled = true
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        val w = waiting
        if (w != null && w.first()) { waiting = null; w.second(); return }
        onReturn?.let { onReturn = null; it() }
    }

    // ---------- Navigation ----------

    private var backCallback: Any? = null

    private fun go(screen: () -> Unit) { screens.add(screen); render() }

    /** Ersetzt die aktuelle Ansicht, z. B. nach einer neuen Suche. */
    private fun replace(screen: () -> Unit) { screens[screens.lastIndex] = screen; render() }

    private fun render() { screens.last()(); updateBack() }

    private fun goBack() {
        val j = job
        if (j != null) {
            if (!j.cancellable) return
            j.cancelled = true
            job = null
            render()
            return
        }
        waiting = null
        onReturn = null
        if (screens.size > 1) { screens.removeAt(screens.lastIndex); render() } else finish()
    }

    @Deprecated("Bis Android 12")
    override fun onBackPressed() = goBack()

    /** Ab Android 13 meldet das System die Zurück-Geste über einen Callback. Auf der Startseite schließt Android die App selbst. */
    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val need = screens.size > 1 || job != null
        val cb = backCallback as OnBackInvokedCallback?
        if (need && cb == null) {
            backCallback = OnBackInvokedCallback { goBack() }.also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        } else if (!need && cb != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
            backCallback = null
        }
    }

    /** Führt [task] im Hintergrund aus und zeigt so lange den Fortschritt. [done] bekommt null, wenn etwas schiefging. */
    private fun <T> work(msg: String, cancellable: Boolean = true, task: (Job) -> T, done: (T?) -> Unit) {
        job?.cancelled = true
        val j = Job(cancellable)
        job = j
        root.removeAllViews()
        val status = ui.label("", 15f, ui.muted).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ui.dp(32), 0, ui.dp(32), 0) }
        col.addView(ProgressBar(this), LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)))
        col.addView(ui.label(msg, 18f, ui.ink, true).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(0, ui.dp(20), 0, ui.dp(6)) })
        col.addView(status)
        if (cancellable) col.addView(ui.button(tr("Abbrechen"), primary = false) { goBack() }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(28) })
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        updateBack()
        j.progress = { runOnUiThread { status.text = it } }
        Thread {
            val r = try { task(j) } catch (_: Throwable) { null }
            runOnUiThread {
                if (!j.cancelled && !isDestroyed) { if (job === j) job = null; done(r); updateBack() }
            }
        }.start()
    }

    // ---------- Startseite ----------

    private fun showHome() {
        page(null)
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(ui.symbol(R.drawable.i_bolt, ui.accent), LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)).apply { marginEnd = ui.dp(6) })
        bar.addView(ui.label("Blitzputz", 24f, ui.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(ui.iconButton(R.drawable.i_settings, tr("Einstellungen")) { go { showSettings() } }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)))
        add(bar, 0)

        val sp = StorageInfo.space()
        val white = android.graphics.Color.WHITE
        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = ui.hero(); setPadding(ui.dp(20), ui.dp(22), ui.dp(20), ui.dp(20)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ring(this, ui, 1f - sp.free.toFloat() / sp.total.coerceAtLeast(1)), LinearLayout.LayoutParams(ui.dp(108), ui.dp(108)).apply { marginEnd = ui.dp(20) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ui.label(tr("%1\$s frei von %2\$s", formatSize(sp.free).replace(' ', '\u00A0'), formatSize(sp.total).replace(' ', '\u00A0')), 21f, white, true))
        col.addView(ui.label(tr("Alle Funktionen sind für alle frei."), 14f, white).apply { alpha = 0.9f; setPadding(0, ui.dp(6), 0, 0) })
        top.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(top)
        hero.addView(ui.button(tr("Jetzt prüfen"), size = 18f) { startQuick() }.apply {
            background = ui.ripple(white, 28); setTextColor(0xFF0A5C6E.toInt()); minHeight = ui.dp(56)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(20) })
        add(hero, 12)
        banner()

        if (update != null || SmsCleaner.isDefault(this)) startGroup(14)
        update?.let { u -> feature(Icons.update, tr("Update %1\$s ist da", u.version), tr("Antippen, um es zu installieren.")) { startUpdate(u) } }
        if (SmsCleaner.isDefault(this)) feature(Icons.warning, tr("SMS-App zurückstellen"), tr("Blitzputz ist noch als SMS-App eingestellt. Stelle jetzt deine bisherige SMS-App wieder ein, sonst meldet dein Handy neue SMS nicht.")) { restoreSmsApp() }

        section(tr("Was möchtest du aufräumen?"))
        val tiles = ArrayList<View>()
        tiles += ui.tile(Icons.photos, tr("Fotos und Videos")) { go { showPhotos() } }
        tiles += ui.tile(Icons.folder, tr("Dateien")) { go { showFiles() } }
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            tiles += ui.tile(Icons.sms, "SMS") { openSms() }
            tiles += ui.tile(Icons.call, tr("Anrufe")) { openCalls() }
        }
        tiles += ui.tile(Icons.apps, tr("Ungenutzte Apps")) { openApps() }
        tiles += ui.tile(Icons.cache, tr("App-Zwischenspeicher")) { openCache() }
        tiles += ui.tile(Icons.calendar, tr("Kalender")) { openCalendar() }
        tiles += ui.tile(Icons.device, tr("Geräte-Check")) { go { showDevice() } }
        tiles.chunked(2).forEach { two ->
            val line = LinearLayout(this)
            two.forEachIndexed { n, t -> line.addView(t, LinearLayout.LayoutParams(0, -1, 1f).apply { if (n > 0) marginStart = ui.dp(12) }) }
            if (two.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = ui.dp(12) })
            add(line, 12)
        }
        if (!Widgets.placed(this)) {
            startGroup(12)
            feature(Icons.widgets, "Widgets", tr("Lege Blitzputz direkt auf deinen Startbildschirm.")) { go { showWidgets() } }
        }
    }

    /** Werbebanner von der Website. Bis eins da ist, nimmt der Platz keinen Raum ein. */
    private fun banner() {
        val slot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun show(a: Banner.Ad) {
            slot.addView(ui.label(a.label, 12f, ui.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12); bottomMargin = ui.dp(4) })
            slot.addView(android.widget.ImageView(this).apply {
                setImageBitmap(a.picture); adjustViewBounds = true; contentDescription = a.title
                background = ui.bg(ui.tint, 16); clipToOutline = true
                setOnClickListener { browse(a.url) }
            }, LinearLayout.LayoutParams(-1, -2))
            Banner.seen(a)
        }
        val a = Banner.cached(this)
        if (a != null) show(a) else Thread {
            val b = Banner.load(this)
            if (b != null) runOnUiThread { if (!isDestroyed && slot.isAttachedToWindow) show(b) }
        }.start()
        add(slot, 0)
    }

    private fun showWidgets() {
        page("Widgets")
        text(tr("Lege Blitzputz direkt auf deinen Startbildschirm."), 15f)
        val m = AppWidgetManager.getInstance(this)
        val sizes = listOf(Triple(tr("Speicher groß"), -1, 140), Triple(tr("Speicher klein"), 160, 160), Triple(tr("Schnellzugriff"), -1, 88))
        Widgets.all.zip(sizes).forEach { (c, x) ->
            val (title, w, h) = x
            section(title)
            val frame = FrameLayout(this)
            // Echtes Widget als Vorschau, Tippen fügt es hinzu
            val pin = {
                val asked = m != null && m.isRequestPinAppWidgetSupported && try { m.requestPinAppWidget(ComponentName(this, c), null, null) } catch (_: Exception) { false }
                if (!asked) message("Widgets", tr("Halte eine freie Stelle auf deinem Startbildschirm gedrückt, tippe auf „Widgets“ und suche nach Blitzputz."))
            }
            frame.addView(Widgets.views(this, c).apply(this, frame), FrameLayout.LayoutParams(if (w < 0) -1 else ui.dp(w), ui.dp(h), Gravity.CENTER_HORIZONTAL))
            frame.addView(View(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; setOnClickListener { pin() } }, FrameLayout.LayoutParams(-1, ui.dp(h)))
            add(frame, 12)
            add(ui.button(tr("Zum Startbildschirm hinzufügen"), primary = false, size = 15f) { pin() }, 12)
        }
    }

    private fun showPhotos() {
        page(tr("Fotos und Videos"))
        startGroup(16)
        media(Icons.copies, tr("Doppelte Fotos und Videos"), tr("Vergleicht den Inhalt der Dateien. Von jeder Datei bleibt das älteste Exemplar erhalten, nur die Kopien werden angeboten.")) { it.duplicates() }
        media(Icons.screenshots, tr("Screenshots"), "") { it.screenshots() }
        media(Icons.movie, tr("Große Videos"), tr("Videos über 100 MB.")) { it.bigVideos() }
        media(Icons.video, tr("Mittelgroße Videos"), tr("Videos zwischen 20 und 100 MB.")) { it.mediumVideos() }
        media(Icons.photo, tr("Große Fotos"), tr("Fotos über 8 MB.")) { it.bigPhotos() }
        media(Icons.old, tr("Alte Fotos und Videos"), tr("Dateien über 5 MB, älter als ein Jahr.")) { it.old() }
        media(Icons.chats, tr("WhatsApp, Telegram & Co."), tr("Empfangene Fotos und Videos aus Messengern, die größten zuerst.")) { it.messenger() }
        if (Build.VERSION.SDK_INT >= 30) media(Icons.trash, tr("Papierkorb der Galerie"), tr("Gelöschte Fotos und Videos, die noch im Papierkorb liegen.")) { it.trash() }
    }

    private fun showFiles() {
        page(tr("Dateien"))
        startGroup(16)
        if (Access.filesPossible) {
            feature(Icons.downloads, tr("Downloads aufräumen"), tr("Alte, doppelte und große Dateien im Download-Ordner.")) {
                withFiles { files(tr("Downloads aufräumen")) { j -> FileScan(this, j).downloads() } }
            }
            feature(Icons.storage, tr("Ganzen Speicher aufräumen"), listOf(tr("Temporäre Dateien und Logs"), tr("Alte APK-Dateien"), tr("Leere Ordner"), tr("Große Dateien (über 100 MB)")).joinToString(" · ")) {
                withFiles { files(tr("Ganzen Speicher aufräumen")) { j -> FileScan(this, j).all() } }
            }
        }
        feature(Icons.pick, tr("Beliebigen Ordner aufräumen"), tr("Du wählst einen Ordner, Blitzputz durchsucht ihn nur lesend und zeigt, was entfernt werden kann.")) { pickFolder() }
    }

    private fun showSettings() {
        page(tr("Einstellungen"))
        startGroup(16)
        if (Updater.ENABLED) {
            feature(Icons.update, tr("Nach Updates suchen"), tr("Version %1\$s", version())) { searchUpdate(manual = true) }
            val auto = prefs.getBoolean("auto_update", true)
            val switch = Switch(this).apply { isChecked = auto; isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            addRow(ui.row(Icons.bell, tr("Beim Start nach Updates suchen"), if (auto) tr("Eingeschaltet") else tr("Ausgeschaltet"), end = switch) {
                prefs.edit().putBoolean("auto_update", !auto).apply(); keepScroll { render() }
            })
        }
        feature(Icons.widgets, "Widgets", tr("Lege Blitzputz direkt auf deinen Startbildschirm.")) { go { showWidgets() } }
        feature(Icons.language, "Sprache / Language", I18n.LANGS.firstOrNull { it.first == I18n.choice(this) }?.second ?: "Automatisch / Automatic") { chooseLanguage() }
        feature(Icons.privacy, tr("Datenschutzerklärung"), tr("Kein Tracking. Alles bleibt auf deinem Gerät. Gelöscht wird nur nach deiner Bestätigung.")) { browse("https://oneberlinmedia.de/app-store/oneclean/datenschutz/") }
        add(ui.label("Blitzputz ${version()} · OneBerlinMedia", 13f, ui.muted).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER }, 20)
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: ""

    private fun media(icon: Icon, title: String, desc: String, scan: (MediaScan) -> Group) = feature(icon, title, desc) {
        withMedia {
            work(tr("%1\$s werden gesucht …", title), task = { j -> scan(MediaScan(this, j)) }) { g ->
                if (g == null) failed() else go { showEntries(g) }
            }
        }
    }

    private fun files(title: String, scan: (Job) -> List<Group>) =
        work(tr("Ordner wird geprüft …"), task = scan) { g -> if (g == null) failed() else go { showGroups(title, g) } }

    private fun failed() { render(); toast(tr("Bitte versuche es später noch einmal.")) }

    // ---------- Schnellprüfung ----------

    private fun startQuick(clean: Boolean = false) {
        if (!Access.filesPossible || Access.files(this)) { quickScan(clean); return }
        withFiles(fallback = { withMedia { quickScan(clean) } }) { quickScan(clean) }
    }

    /** Vom Widget: ein Tipp prüft und reinigt ohne Rückfrage. Nur beim allerersten Mal wird erklärt, was dabei gelöscht wird. */
    private fun startClean() {
        if (prefs.getBoolean("widget_clean", false)) { startQuick(clean = true); return }
        AlertDialog.Builder(this).setTitle(tr("Reinigen mit einem Tipp"))
            .setMessage(tr("Ab jetzt löscht ein Tipp auf das Widget sofort und ohne Rückfrage: doppelte Fotos, Videos und Dateien (das Original bleibt), Datenreste, Installationsdateien schon installierter Apps, leere Ordner und den Papierkorb der Galerie. Gelöschtes lässt sich nicht wiederherstellen."))
            .setPositiveButton(tr("Einverstanden")) { _, _ -> prefs.edit().putBoolean("widget_clean", true).apply(); startQuick(clean = true) }
            .setNegativeButton(tr("Abbrechen"), null).show()
    }

    private class Quick(val groups: List<Group>, val cache: Long)

    private fun quickScan(clean: Boolean) = work(tr("Dein Handy wird geprüft … das kann bei vielen Fotos etwas dauern."), task = { j ->
        OwnCache.clear(this)
        val m = MediaScan(this, j)
        val groups = listOf(m.trash(), m.duplicates()) +
            (if (Access.files(this)) FileScan(this, j).all() else emptyList()) +
            listOf(m.bigVideos(), m.screenshots(), m.messenger(), m.bigPhotos(), m.old())
        Quick(groups.filter { it.entries.isNotEmpty() }, AppCleaner.totalCache(this))
    }) { q ->
        if (q == null) failed() else {
            go { showQuick(q) }
            val safe = q.groups.filter { it.safe }.flatMap { it.selected }.distinctBy { it.key }
            if (clean && safe.isNotEmpty()) delete(safe, q.groups)
        }
    }

    private fun showQuick(q: Quick) {
        val safe = q.groups.filter { it.safe && it.entries.isNotEmpty() }
        val other = q.groups.filter { !it.safe && it.entries.isNotEmpty() }
        val chosen = safe.flatMap { it.selected }.distinctBy { it.key }
        val sum = formatSize(chosen.sumOf { it.size })
        page(tr("Ergebnis"), if (chosen.isEmpty()) null else ui.button(tr("Jetzt bereinigen (%1\$s)", sum), size = 18f) { confirmDelete(chosen, q.groups) })
        if (safe.isEmpty()) empty(tr("Auf deinem Handy ist nichts Überflüssiges. 🎉"))
        else {
            val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = ui.hero(); setPadding(ui.dp(22), ui.dp(20), ui.dp(22), ui.dp(22)) }
            hero.addView(ui.label(sum, 46f, android.graphics.Color.WHITE, true))
            hero.addView(ui.label(tr("%1\$s Einträge ausgewählt. Antippen, um einzelne abzuwählen.", chosen.size), 15f, android.graphics.Color.WHITE))
            add(hero, 14)
            startGroup(14)
            safe.forEach { groupRow(it, q.groups) }
        }
        if (q.cache > 0 || other.isNotEmpty()) { section(tr("Große Platzfresser – du entscheidest")); startGroup(12) }
        if (q.cache > 0) addRow(ui.row(Icons.cache, tr("App-Zwischenspeicher"), "", formatSize(q.cache)) { openCache() })
        other.forEach { groupRow(it, q.groups) }
    }

    private fun showGroups(title: String, groups: List<Group>, hint: String? = null) {
        page(title)
        if (hint != null) text(hint)
        val left = groups.filter { it.entries.isNotEmpty() }
        if (left.isEmpty()) empty(tr("Hier gibt es nichts aufzuräumen. 🎉")) else startGroup(16)
        left.forEach { groupRow(it, groups) }
    }

    private fun groupRow(g: Group, all: List<Group>) {
        val sel = g.selected.size
        val sub = (if (g.entries.size == 1) tr("1 Eintrag") else tr("%1\$s Einträge", g.entries.size)) + if (sel > 0) " · " + tr("%1\$s ausgewählt", sel) else ""
        addRow(ui.row(g.icon, g.title, sub, if (g.size > 0) formatSize(g.size) else null) {
            if (g.selectOnOpen) g.entries.forEach { it.selected = true }
            go { showEntries(g, all) }
        })
    }

    // ---------- Auswahlliste ----------

    private fun showEntries(g: Group, all: List<Group> = listOf(g)) {
        root.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(10)) }
        head.addView(titleBar(g.title))
        head.addView(ui.label(g.hint, 14f, ui.muted).apply { setPadding(0, ui.dp(8), 0, 0) })
        col.addView(head)
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        if (g.entries.isEmpty()) {
            head.addView(emptyView(tr("Nichts gefunden. 🎉")))
            return
        }
        val event = g.entries[0].kind.let { it == Kind.EVENT || it == Kind.CALL || it == Kind.SMS }
        val tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, ui.dp(10), 0, 0) }
        val pick = ui.button("", primary = false, size = 14f) {}
        val sort = ui.button("", primary = false, size = 14f) {}
        for (b in listOf(pick, sort)) b.minHeight = ui.dp(48)
        tools.addView(pick, LinearLayout.LayoutParams(0, -2, 1f))
        if (!event) tools.addView(sort, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(10) })
        head.addView(tools)

        val list = ListView(this).apply { divider = null; isVerticalScrollBarEnabled = true; isFastScrollEnabled = g.entries.size > 100 }
        val delete = ui.button("", size = 17f) { confirmDelete(g.selected, all) }
        fun refresh() {
            val s = g.selected
            pick.text = if (s.size == g.entries.size) tr("Auswahl aufheben") else tr("Alle auswählen")
            val bytes = s.sumOf { it.size }
            delete.text = if (bytes > 0) tr("%1\$s löschen (%2\$s)", s.size, formatSize(bytes)) else tr("%1\$s löschen", s.size)
            delete.isEnabled = s.isNotEmpty()
            delete.alpha = if (s.isEmpty()) 0.45f else 1f
        }
        val adapter = EntryAdapter(ui, g.entries, ::refresh, ::preview)
        var byDate = false
        sort.text = tr("Größte zuerst")
        sort.setOnClickListener {
            byDate = !byDate
            sort.text = if (byDate) tr("Älteste zuerst") else tr("Größte zuerst")
            adapter.items = if (byDate) g.entries.sortedBy { it.date } else g.entries.sortedByDescending { it.size }
            adapter.notifyDataSetChanged()
        }
        pick.setOnClickListener {
            val on = g.selected.size != g.entries.size
            g.entries.forEach { it.selected = on }
            adapter.notifyDataSetChanged(); refresh()
        }
        list.adapter = adapter
        col.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(FrameLayout(this).apply { setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(12)); addView(delete, FrameLayout.LayoutParams(-1, -2)) })
        refresh()
    }

    private fun preview(e: Entry) {
        val type = if (e.kind == Kind.VIDEO) "video/*" else "image/*"
        launch(Intent(Intent.ACTION_VIEW).setDataAndType(e.uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    // ---------- Löschen ----------

    private fun confirmDelete(items: List<Entry>, groups: List<Group>) {
        val bytes = items.sumOf { it.size }
        AlertDialog.Builder(this)
            .setTitle(if (bytes > 0 && items.size == 1) tr("%1\$s löschen (%2\$s)", 1, formatSize(bytes)) + "?" else if (bytes > 0) tr("%1\$s Einträge (%2\$s) löschen?", items.size, formatSize(bytes)) else tr("%1\$s löschen", items.size) + "?")
            .setMessage(tr("Das lässt sich nicht rückgängig machen."))
            .setPositiveButton(tr("Ja, löschen")) { _, _ -> delete(items, groups) }
            .setNegativeButton(tr("Abbrechen"), null)
            .show()
    }

    private fun delete(items: List<Entry>, groups: List<Group>) {
        if (items.any { it.kind == Kind.SMS } && !SmsCleaner.isDefault(this)) becomeSmsApp { deleteNow(items, groups) } else deleteNow(items, groups)
    }

    private fun deleteNow(items: List<Entry>, groups: List<Group>) = work(tr("Wird gelöscht …"), cancellable = false, task = { j ->
        val ok = Deleter.protectOriginals(this, items)
        // Ohne vollen Speicherzugriff muss Android das Löschen fremder Fotos und Videos selbst bestätigen lassen
        val ask = if (Build.VERSION.SDK_INT >= 30 && !Access.files(this)) ok.filter { it.kind == Kind.IMAGE || it.kind == Kind.VIDEO } else emptyList()
        val done = Deleter.delete(this, ok - ask.toSet(), j)
        done to ask
    }) { r ->
        if (r == null) failed() else askSystem(r.second.chunked(500), r.first.toMutableList(), items.size, groups)
    }

    private fun askSystem(chunks: List<List<Entry>>, done: MutableList<Entry>, wanted: Int, groups: List<Group>) {
        if (chunks.isEmpty() || Build.VERSION.SDK_INT < 30) { deleted(done, wanted, groups); return }
        val next = { ok: Boolean ->
            if (ok) done.addAll(chunks[0])
            if (ok) askSystem(chunks.drop(1), done, wanted, groups) else deleted(done, wanted, groups)
        }
        try {
            val pi = MediaStore.createDeleteRequest(contentResolver, chunks[0].map { it.uri!! })
            afterResult = { code, _ -> next(code == RESULT_OK) }
            startIntentSenderForResult(pi.intentSender, REQ, null, 0, 0, 0)
        } catch (_: Exception) { afterResult = null; next(false) }
    }

    private fun deleted(done: List<Entry>, wanted: Int, groups: List<Group>) {
        val keys = done.mapTo(HashSet()) { it.key }
        // Gekürzte Serien stehen in weiter zurückreichenden Gruppen noch richtig, wenn dort mehr zu löschen ist
        val cut = done.filter { it.trim > 0 }.associate { it.key to it.trim }
        for (g in groups) g.entries.removeAll { it.key in keys && (it.key !in cut || (it.trim > 0 && it.trim <= cut.getValue(it.key))) }
        // Leer gewordene Liste schließen, die Übersicht dahinter zeigt den neuen Stand
        if (screens.size > 2 && keys.isNotEmpty()) screens.removeAt(screens.lastIndex)
        render()
        val bytes = done.sumOf { it.size }
        var msg = if (bytes > 0) tr("%1\$s gelöscht", done.size) + " · " + tr("%1\$s freigegeben", formatSize(bytes)) else tr("%1\$s gelöscht", done.size)
        if (done.size < wanted) msg += "\n" + tr("%1\$s blieben erhalten, weil sie geschützt sind oder schon weg waren.", wanted - done.size)
        AlertDialog.Builder(this).setTitle(if (done.isEmpty()) tr("Löschen nicht möglich.") else tr("Ergebnis")).setMessage(msg).setPositiveButton("OK", null)
            .setOnDismissListener { if (!isDestroyed && SmsCleaner.isDefault(this)) restoreSmsApp() }.show()
    }

    // ---------- Ordnerauswahl ----------

    private fun pickFolder() {
        afterResult = result@{ code, data ->
            val uri = data?.data
            if (code != RESULT_OK || uri == null) return@result
            work(tr("Ordner wird geprüft …"), task = { j -> TreeScan(contentResolver, uri, j).run() }) { g ->
                if (g == null) failed() else go { showGroups(tr("Speicher"), g, tr("Gewählter Ordner geprüft. Nichts wird ohne Bestätigung gelöscht.")) }
            }
        }
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        if (!launch(i, forResult = true)) afterResult = null
    }

    // ---------- Apps ----------

    private fun openApps() = withUsage(tr("Damit Blitzputz sieht, wann du Apps zuletzt geöffnet hast, braucht es den Zugriff auf die Nutzungsdaten. Die Daten verlassen dein Gerät nicht.")) {
        work(tr("Apps werden geprüft …"), task = { AppCleaner.scan(this) }) { if (it == null) failed() else go { showApps(it) } }
    }

    private fun showApps(apps: List<AppCleaner.App>) {
        page(tr("Ungenutzte Apps"))
        text(tr("Apps, die du seit 30 Tagen nicht geöffnet hast, nach Größe sortiert. Deinstalliert wird nur, wenn du es bestätigst."))
        val list = apps.filter { !it.system && it.daysUnused >= 30 }.sortedByDescending { it.size }
        if (list.isEmpty()) empty(tr("Keine ungenutzten Apps gefunden.")) else startGroup(16)
        for (a in list) addRow(ui.row(icon(a.pkg), a.label, tr("%1\$s · seit %2\$s Tagen nicht genutzt", formatSize(a.size), a.daysUnused)) {
            onReturn = { val left = apps.filter { x -> installed(x.pkg) }; keepScroll { replace { showApps(left) } } }
            launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")))
        })
    }

    private fun installed(pkg: String) = try { packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }
    private fun icon(pkg: String) = try { packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null }

    private class Cache(val total: Long, val apps: List<AppCleaner.App>)

    private fun openCache() = withUsage(tr("Damit Blitzputz sehen kann, wie viel Zwischenspeicher jede App belegt, braucht es den Zugriff auf die Nutzungsdaten. Die Daten verlassen dein Gerät nicht.")) { scanCache { c -> go { showCache(c) } } }

    private fun scanCache(show: (Cache) -> Unit) = work(tr("Apps werden geprüft …"), task = {
        Cache(AppCleaner.totalCache(this), AppCleaner.scan(this).filter { it.cache >= 5 * 1024 * 1024 }.sortedByDescending { it.cache })
    }) { if (it == null) failed() else show(it) }

    private fun showCache(c: Cache) {
        page(tr("App-Zwischenspeicher"))
        add(ui.label(formatSize(c.total.coerceAtLeast(0)), 46f, ui.accent, true), 12)
        val rescan = { scanCache { n -> replace { showCache(n) } } }
        if (Build.VERSION.SDK_INT >= 30 && Access.filesPossible) {
            text(tr("Android leert den Zwischenspeicher aller Apps auf einmal. Deine Daten und Anmeldungen bleiben erhalten."))
            add(ui.button(tr("Alle leeren")) {
                withFiles {
                    afterResult = { _, _ -> rescan() }
                    if (!launch(Intent(StorageManager.ACTION_CLEAR_APP_CACHE), forResult = true)) afterResult = null
                }
            }, 12)
        }
        if (c.apps.isEmpty()) return
        section(tr("Einzeln aufräumen"))
        text(tr("Apps mit mehr als 5 MB Zwischenspeicher. Tippe eine App an und wähle dort Speicher > Cache leeren. Android erlaubt es Apps nicht, den Cache anderer Apps selbst zu leeren."))
        startGroup(14)
        for (a in c.apps) addRow(ui.row(icon(a.pkg), a.label, "", formatSize(a.cache)) {
            onReturn = rescan
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")))
        })
    }

    // ---------- Kalender ----------

    private fun openCalendar() = withPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), tr("Ohne Kalender-Zugriff kann Blitzputz den Kalender nicht prüfen.")) {
        work(tr("Kalender wird geprüft …"), task = { CalendarCleaner.scan(this)!! }) { r ->
            if (r == null) { render(); toast(tr("Der Kalender konnte nicht gelesen werden. Bitte Berechtigung prüfen.")) }
            else go { showGroups(tr("Kalender"), r.groups, tr("%1\$s Termine geprüft. Zukünftige Termine bleiben erhalten.", r.total) + if (r.invited > 0) "\n" + tr("Serien, zu denen dich andere eingeladen haben, kann nur der Absender ändern.") else "") }
        }
    }

    // ---------- SMS und Anrufe ----------

    /** Android sperrt SMS und Anrufe bei direkt geladenen Apps. Aufheben kann das nur der Nutzer selbst, hier steht wie. */
    private fun unlockHelp(intro: String, again: () -> Unit) {
        AlertDialog.Builder(this).setTitle(tr("Zugriff freischalten"))
            .setMessage(listOf(
                intro,
                tr("Android sperrt SMS und Anrufe oft für Apps, die nicht aus Google Play kommen. So hebst du die Sperre auf:"),
                tr("1. Tippe unten auf „App-Info öffnen“.\n2. Tippe oben rechts auf ⋮ und dann auf „Eingeschränkte Einstellungen zulassen“.\n3. Geh zurück zu Blitzputz."),
                tr("Fehlt der Punkt bei ⋮? Dann tippe auf „Berechtigungen“ und erlaube dort SMS und Anrufliste."),
            ).joinToString("\n\n"))
            .setPositiveButton(tr("App-Info öffnen")) { _, _ ->
                onReturn = again
                if (!launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))) onReturn = null
            }.setNegativeButton(tr("Abbrechen"), null).show()
    }

    /** Nach der Rückkehr aus der App-Info wird automatisch noch einmal gefragt. */
    private fun withPhone(vararg perms: String, action: () -> Unit) {
        val why = tr("Ohne diese Berechtigung kann Blitzputz das nicht prüfen.")
        if (Build.VERSION.SDK_INT < 33) { withPermissions(arrayOf(*perms), why, action = action); return }
        if (perms.all(::granted)) { action(); return }
        afterPermission = { if (perms.all(::granted)) action() else unlockHelp(why) { withPhone(*perms, action = action) } }
        requestPermissions(arrayOf(*perms), REQ)
    }

    private fun openCalls() = withPhone(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG) {
        work(tr("Wird geprüft …"), task = { CallCleaner.scan(this) }) { g -> if (g == null) failed() else go { showGroups(tr("Anrufliste aufräumen"), g) } }
    }

    private fun openSms() = withPhone(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS) {
        work(tr("Wird geprüft …"), task = { SmsCleaner.scan(this) }) { r ->
            if (r == null) failed() else go { showGroups(tr("SMS aufräumen"), r.groups, tr("%1\$s SMS geprüft. MMS und Chats (RCS) bleiben unberührt.", r.total)) }
        }
    }

    private fun becomeSmsApp(action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(tr("Blitzputz kurz als SMS-App einstellen"))
            .setMessage(tr("Android erlaubt das Löschen von SMS nur der eingestellten SMS-App. Wähle im nächsten Fenster Blitzputz aus. Danach stellst du deine bisherige SMS-App wieder ein. Neue SMS werden in dieser Zeit gespeichert, MMS können verloren gehen."))
            .setPositiveButton(tr("Weiter")) { _, _ ->
                val i = SmsCleaner.requestIntent(this)
                afterResult = { code, _ ->
                    if (code != RESULT_OK && !SmsCleaner.isDefault(this)) notSmsApp(action)
                    else work(tr("Wird gelöscht …"), cancellable = false, task = { SmsCleaner.awaitDefault(this) }) { ok ->
                        if (ok == true) action()
                        else { render(); notSmsApp(action) }
                    }
                }
                if (i == null || !launch(i, forResult = true)) { afterResult = null; SmsCleaner.enableParts(this, false) }
            }.setNegativeButton(tr("Abbrechen"), null).show()
    }

    private fun notSmsApp(action: () -> Unit) {
        SmsCleaner.enableParts(this, false)
        val msg = tr("Es wurde nichts gelöscht, weil Blitzputz nicht als SMS-App eingestellt wurde.")
        if (Build.VERSION.SDK_INT >= 33) unlockHelp(msg) { becomeSmsApp(action) } else message(tr("Löschen nicht möglich."), msg)
    }

    /** Bis Android 9 fragt das System direkt nach der bisherigen SMS-App, danach geht es nur über die Liste der Standard-Apps. */
    private fun restoreSmsApp() {
        val old = SmsCleaner.previous(this)?.takeIf(::installed)
        AlertDialog.Builder(this).setTitle(tr("SMS-App zurückstellen")).setCancelable(false)
            .setMessage(tr("Blitzputz ist noch als SMS-App eingestellt. Stelle jetzt deine bisherige SMS-App wieder ein, sonst meldet dein Handy neue SMS nicht.") +
                if (old != null && Build.VERSION.SDK_INT >= 29) "\n\n" + tr("Tippe im nächsten Fenster auf „SMS-App“ und wähle „%1\$s“ aus.", appName(old)) else "")
            .setPositiveButton(tr("Weiter")) { _, _ ->
                if (Build.VERSION.SDK_INT >= 29) { openDefaultApps(); return@setPositiveButton }
                afterResult = { _, _ -> if (SmsCleaner.isDefault(this)) openDefaultApps() else smsAppRestored() }
                val ok = old != null && try { startActivityForResult(SmsCleaner.changeTo(old), REQ); true } catch (_: Exception) { false }
                if (!ok) { afterResult = null; openDefaultApps() }
            }.show()
    }

    private fun appName(pkg: String): String =
        try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }

    private fun openDefaultApps() {
        onReturn = { if (SmsCleaner.isDefault(this)) restoreSmsApp() else smsAppRestored() }
        // Eigene Aufgabe, damit das Symbol von Blitzputz wieder die App öffnet und nicht diese Liste
        launch(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    private fun smsAppRestored() { SmsCleaner.enableParts(this, false); keepScroll { render() } }

    // ---------- Gerät ----------

    private fun showDevice() {
        page(tr("Geräte-Check"))
        text("${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}", 17f, ui.ink)
        startGroup(14)
        fun info(icon: Icon, title: String, sub: String) = addRow(ui.row(icon, title, sub, onClick = null))
        info(Icons.android, tr("Android %1\$s", Build.VERSION.RELEASE), tr("API-Stufe %1\$s", Build.VERSION.SDK_INT))
        val patch = try { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(Build.VERSION.SECURITY_PATCH) } catch (_: Exception) { null }
        if (patch != null) {
            val days = ((System.currentTimeMillis() - patch.time) / 86400_000L).toInt()
            info(Icons.shield, tr("Sicherheitsupdate: %1\$s", java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(patch)),
                if (days > 180) tr("Dein Sicherheitsupdate ist über %1\$s Tage alt. Prüfe, ob ein Update bereitsteht.", days) else tr("Sicherheitsupdate ist aktuell genug."))
        }
        val mi = android.app.ActivityManager.MemoryInfo().also { (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it) }
        info(Icons.memory, tr("Arbeitsspeicher"), tr("%1\$s frei von %2\$s", formatSize(mi.availMem), formatSize(mi.totalMem)))
        val sp = StorageInfo.space()
        info(Icons.storage, tr("Speicher"), tr("%1\$s frei von %2\$s", formatSize(sp.free), formatSize(sp.total)))
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { b ->
            val lvl = b.getIntExtra("level", 0) * 100 / b.getIntExtra("scale", 100).coerceAtLeast(1)
            val charging = b.getIntExtra("status", 0).let { it == 2 || it == 5 }
            info(Icons.battery, tr("Akku: %1\$s %%", lvl), (if (charging) tr("wird geladen") else tr("nicht am Ladegerät")) + " · ${"%.1f".format(b.getIntExtra("temperature", 0) / 10.0)} °C")
        }
        text(tr("Die Werte werden nur auf deinem Gerät gelesen und nirgendwohin gesendet."), 13.5f)
    }

    // ---------- Updates ----------

    private fun searchUpdate(manual: Boolean) {
        if (manual) {
            work(tr("Es wird nach Updates gesucht …"), task = { Result.success(Updater.check(this)) }) { r ->
                update = r?.getOrNull() ?: update.takeIf { r == null }
                render()
                val u = r?.getOrNull()
                when {
                    r == null -> toast(tr("Keine Verbindung. Bitte prüfe dein Internet."))
                    u == null -> toast(tr("Du hast die neueste Version."))
                    else -> startUpdate(u)
                }
            }
            return
        }
        Thread {
            val u = try { Updater.check(this) } catch (_: Exception) { null } ?: return@Thread
            runOnUiThread { if (!isDestroyed) { update = u; if (screens.size == 1 && job == null) keepScroll { render() } } }
        }.start()
    }

    private fun startUpdate(u: Updater.Update) {
        AlertDialog.Builder(this)
            .setTitle(tr("Update %1\$s ist da", u.version))
            .setMessage(tr("Blitzputz lädt das Update und installiert es. Die App schließt sich dabei kurz, öffne sie danach einfach wieder."))
            .setPositiveButton(tr("Installieren")) { _, _ ->
                if (Updater.allowed(this)) installUpdate(u) else {
                    toast(tr("Bitte erlaube Blitzputz einmalig, Updates zu installieren."))
                    waiting = { Updater.allowed(this) } to { installUpdate(u) }
                    Updater.askPermission(this)
                }
            }
            .setNegativeButton(tr("Später"), null)
            .show()
    }

    private fun installUpdate(u: Updater.Update) = work(tr("Update %1\$s wird geladen …", u.version), task = { j ->
        Updater.install(this, u, j) { error -> if (!error.isNullOrEmpty() && !isDestroyed) message(tr("Das Update konnte nicht installiert werden."), error) }
        true
    }) { ok -> render(); if (ok == null) message(tr("Das Update konnte nicht geladen werden."), tr("Bitte versuche es später noch einmal.")) }

    /** Einmaliger Hinweis für alle, die von OneClean kommen. Alte Werbe- und Pro-Daten werden entfernt. */
    private fun welcomeAfterUpdate() {
        if (prefs.getBoolean("renamed", false)) return
        val pi = packageManager.getPackageInfo(packageName, 0)
        prefs.edit().remove("ads_json").remove("banners_txt").remove("pro_key").putBoolean("renamed", true).apply()
        if (pi.lastUpdateTime - pi.firstInstallTime > 1000) message(tr("OneClean heißt jetzt Blitzputz"), tr("Alle Funktionen sind für alle frei."))
    }

    private fun chooseLanguage() {
        val codes = listOf("auto") + I18n.LANGS.map { it.first }
        val names = listOf("Automatisch / Automatic") + I18n.LANGS.map { it.second }
        AlertDialog.Builder(this).setTitle("Sprache / Language")
            .setSingleChoiceItems(names.toTypedArray(), codes.indexOf(I18n.choice(this)).coerceAtLeast(0)) { d, i ->
                I18n.setChoice(this, codes[i]); d.dismiss(); recreate()
            }.setNegativeButton("✕", null).show()
    }

    // ---------- Berechtigungen ----------

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun withPermissions(perms: Array<String>, why: String, enough: () -> Boolean = { perms.all(::granted) }, action: () -> Unit) {
        if (perms.all(::granted)) { action(); return }
        afterPermission = { if (enough()) action() else denied(why, enough, action) }
        requestPermissions(perms, REQ)
    }

    private fun denied(why: String, enough: () -> Boolean, action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(why)
            .setPositiveButton(tr("Erlauben")) { _, _ ->
                waiting = enough to action
                launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }.setNegativeButton(tr("Abbrechen"), null).show()
    }

    private fun withMedia(action: () -> Unit) {
        if (Access.files(this)) { action(); return }
        val why = tr("Ohne Zugriff auf Fotos und Videos kann Blitzputz sie nicht prüfen.")
        when {
            Build.VERSION.SDK_INT >= 34 -> withPermissions(
                arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED), why,
                { granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) || granted(Manifest.permission.READ_MEDIA_IMAGES) },
            ) {
                if (!granted(Manifest.permission.READ_MEDIA_IMAGES)) toast(tr("Geprüft werden nur die Fotos und Videos, die du freigegeben hast."))
                action()
            }
            Build.VERSION.SDK_INT >= 33 -> withPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO), why, action = action)
            Build.VERSION.SDK_INT >= 30 -> withPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), why, action = action)
            else -> withPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), why, action = action)
        }
    }

    /** Voller Speicherzugriff. Mit [fallback] kann der Nutzer auch nur mit Fotos und Videos weitermachen. */
    private fun withFiles(fallback: (() -> Unit)? = null, action: () -> Unit) {
        if (Access.files(this)) { action(); return }
        if (Build.VERSION.SDK_INT < 30) { withMedia(action); return }
        val b = AlertDialog.Builder(this).setTitle(tr("Zugriff auf den Speicher"))
            .setMessage(tr("Damit Blitzputz Downloads, Reste und leere Ordner findet, erlaube bitte im nächsten Fenster den Zugriff auf alle Dateien. Nichts verlässt dein Gerät."))
            .setPositiveButton(tr("Erlauben")) { _, _ ->
                waiting = { Access.files(this) } to action
                val uri = Uri.parse("package:$packageName")
                try { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri)) }
                catch (_: Exception) { launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        if (fallback != null) b.setNegativeButton(tr("Fotos und Videos")) { _, _ -> fallback() } else b.setNegativeButton(tr("Abbrechen"), null)
        b.show()
    }

    private fun withUsage(why: String, action: () -> Unit) {
        if (AppCleaner.hasUsageAccess(this)) { action(); return }
        AlertDialog.Builder(this).setTitle(tr("Zugriff in den Einstellungen erlauben")).setMessage(why)
            .setPositiveButton(tr("Erlauben")) { _, _ ->
                waiting = { AppCleaner.hasUsageAccess(this) } to action
                try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))) }
                catch (_: Exception) { launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            }.setNegativeButton(tr("Abbrechen"), null).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val f = afterPermission
        afterPermission = null
        f?.invoke(grantResults.isNotEmpty())
    }

    @Deprecated("Ohne Zusatzbibliothek der einzige Weg")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val f = afterResult
        afterResult = null
        f?.invoke(resultCode, data)
    }

    // ---------- Bausteine ----------

    /** [bottom] bleibt am unteren Rand stehen, auch wenn die Seite gescrollt wird. */
    private fun page(title: String?, bottom: View? = null) {
        root.removeAllViews()
        rows = null
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(32)) }
        scroll.addView(content)
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        if (bottom != null) col.addView(bottomBar(bottom))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        if (title != null) content.addView(titleBar(title))
    }

    private fun bottomBar(v: View) = FrameLayout(this).apply { setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(14)); addView(v, FrameLayout.LayoutParams(-1, -2)) }

    private fun titleBar(title: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(ui.iconButton(R.drawable.i_arrow_back, tr("‹ Zurück").removePrefix("‹").trim()) { goBack() }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginEnd = ui.dp(14) })
        addView(ui.label(title, 22f, ui.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
    }

    private var rows: LinearLayout? = null

    /** Die folgenden Zeilen kommen zusammen in eine Karte. */
    private fun startGroup(top: Int) { rows = ui.group().also { add(it, top) } }
    private fun addRow(v: View) { rows!!.addView(v, LinearLayout.LayoutParams(-1, -2)) }

    private fun emptyView(t: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, ui.dp(56), 0, 0)
        addView(ui.symbol(R.drawable.i_check, ui.accent).apply { background = ui.bg(ui.tint, 48); setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24)) }, LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)))
        addView(ui.label(t.replace("🎉", "").trim(), 18f, ui.ink, true).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(0, ui.dp(20), 0, 0) })
    }

    private fun empty(t: String) = add(emptyView(t), 0)
    private fun add(v: View, top: Int) = content.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(top) })
    private fun text(t: String, size: Float = 14.5f, color: Int = ui.muted) = add(ui.label(t, size, color), 12)
    private fun section(t: String) = add(ui.label(t, 18f, ui.ink, true), 26)
    private fun feature(icon: Icon, title: String, desc: String, onClick: () -> Unit) = addRow(ui.row(icon, title, desc, onClick = onClick))

    private fun keepScroll(f: () -> Unit) {
        val y = (content.parent as? ScrollView)?.scrollY ?: 0
        f()
        (content.parent as? ScrollView)?.let { s -> s.post { s.scrollTo(0, y) } }
    }

    private fun launch(i: Intent, forResult: Boolean = false): Boolean = try {
        if (forResult) startActivityForResult(i, REQ) else startActivity(i)
        true
    } catch (_: Exception) { toast(tr("Das wird auf diesem Gerät nicht unterstützt.")); false }

    private fun browse(url: String) { launch(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    private fun message(title: String, msg: String) { AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show() }
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private companion object { const val REQ = 1 }
}
