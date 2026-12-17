package de.onemultimedia.oneclean

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val navy = Color.parseColor("#12304F")
    private val teal = Color.parseColor("#2EC4B6")
    private val grey = Color.parseColor("#5B6678")

    private lateinit var prefs: SharedPreferences
    private lateinit var content: LinearLayout
    private var pendingAfterPermission: (() -> Unit)? = null

    private val keyRe = Regex("^[A-Z0-9]{4,8}(-[A-Z0-9]{4,8}){2,5}$")
    private val isPro: Boolean get() = prefs.getString("pro_key", null) != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        prefs = getSharedPreferences("oneclean", Context.MODE_PRIVATE)
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(32))
        }
        scroll.addView(content)
        scroll.layoutDirection = if (I18n.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        // Android 15: Inhalt nicht unter Status- und Navigationsleiste zeichnen
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(scroll)
        showHome()
        Thread {
            val u = Updater.check(this)
            if (u != null) runOnUiThread { update = u; showHome() }
        }.start()
        if (!isPro) Thread { Ads.refresh(this) }.start()
    }

    /** Gekennzeichnete Partnerwerbung (Awin) am Ende einer Ansicht, nie neben Lösch-Schaltflächen. Mit Pro: keine. */
    private fun adSlot() {
        if (isPro) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        box.addView(TextView(this).apply {
            text = tr("Anzeige"); textSize = 11f; setTextColor(grey); gravity = Gravity.CENTER
        })
        val img = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        box.addView(img, LinearLayout.LayoutParams(dp(300), dp(250)).apply { topMargin = dp(4) })
        content.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        Thread {
            val ad = Ads.pick()
            val bmp = Ads.bitmap(ad) ?: return@Thread
            runOnUiThread {
                if (box.parent == null) return@runOnUiThread
                img.setImageBitmap(bmp)
                img.contentDescription = tr("Anzeige: %1\$s", ad.alt)
                img.setOnClickListener {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ad.click))) } catch (_: Exception) {}
                }
                box.visibility = View.VISIBLE
            }
        }.start()
    }

    private var update: Updater.Update? = null

    private fun startUpdate(u: Updater.Update) {
        Updater.begin(this, u, { busy(it) }) {
            toast(tr("Das Update konnte nicht geladen werden.")); showHome()
        }
    }

    // ---------- Ansichten ----------

    private var lastFullAd = 0L
    private var screenCount = 0

    /** Vollbild-Anzeige zwischen den Ansichten (nach jeder zweiten Ergebnisansicht), nie bei einer Lösch-Bestätigung, sofort schließbar. Mit Pro nie. */
    private fun maybeFullScreenAd() {
        if (isPro || isFinishing) return
        // jede zweite Ansicht, mit mindestens 15 Sekunden Abstand
        screenCount++
        if (screenCount % 2 != 0) return
        if (System.currentTimeMillis() - lastFullAd < 15_000L) return
        lastFullAd = System.currentTimeMillis()
        Thread {
            val ad = Ads.pickBig()
            val bmp = Ads.bitmap(ad) ?: return@Thread
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val d = android.app.Dialog(this, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    setBackgroundColor(Color.parseColor("#F5F8FC")); setPadding(dp(16), dp(16), dp(16), dp(16))
                }
                col.addView(TextView(this).apply { text = tr("Anzeige"); textSize = 12f; setTextColor(grey); gravity = Gravity.CENTER })
                val img = android.widget.ImageView(this).apply {
                    setImageBitmap(bmp); adjustViewBounds = true
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    contentDescription = tr("Anzeige: %1\$s", ad.alt)
                    setOnClickListener { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ad.click))) } catch (_: Exception) {} }
                }
                col.addView(img, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8); bottomMargin = dp(12) })
                col.addView(Button(this).apply {
                    text = tr("✕  Schließen"); isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
                    background = roundBg(navy); setOnClickListener { d.dismiss() }
                }, LinearLayout.LayoutParams(-1, -2))
                d.setContentView(col)
                d.show()
            }
        }.start()
    }

    private fun showHome() {
        content.removeAllViews()
        heading("OneClean")
        update?.let { u ->
            menuButton(tr("⬆  Update %1\$s verfügbar – jetzt installieren", u.version)) { startUpdate(u) }
            space(8)
        }
        text(
            if (isPro) tr("Pro aktiv – ohne Werbung. Danke für deine Unterstützung!")
            else tr("Kostenlos mit allen Funktionen. Dafür zeigen wir gekennzeichnete Partnerwerbung. Mit Pro (3,99 € einmalig) ohne Werbung."),
            grey,
        )
        space(8)
        StorageInfo.space().let { sp ->
            text(tr("Speicher: %1\$s frei von %2\$s", formatSize(sp.free), formatSize(sp.total)), navy, 16f)
        }
        space(8)
        space(8)
        content.addView(Button(this).apply {
            text = tr("🔍  Jetzt prüfen"); isAllCaps = false; textSize = 20f; setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = roundBg(teal, 18)
            setPadding(dp(18), dp(22), dp(18), dp(22))
            setOnClickListener { withMediaPermission { showQuick() } }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        text(tr("Ein Klick: OneClean sucht Müll auf deinem Handy und zeigt, wie viel Platz du gewinnst. Gelöscht wird erst nach deiner Bestätigung."), grey, 13f)
        section(tr("Einzeln aufräumen"))
        section(tr("Fotos und Videos"))
        feature("📸", tr("Screenshots"), tr("Findet alle Screenshots. Die meisten werden nach einmaligem Ansehen nie wieder gebraucht.")) { withMediaPermission { showMedia(tr("Screenshots"), tr("Screenshots auf deinem Gerät.")) { MediaCleaner.screenshots(this) } } }
        feature("👯", tr("Doppelte Fotos und Videos"), tr("Vergleicht den Inhalt der Dateien. Von jeder Datei bleibt das älteste Exemplar erhalten, nur die Kopien werden angeboten.")) { withMediaPermission { showMedia(tr("Doppelte Fotos und Videos"), tr("Gleicher Inhalt: das älteste Exemplar bleibt erhalten, die Kopien werden angezeigt.")) { MediaCleaner.duplicates(this) } } }
        feature("🎬", tr("Große Videos"), tr("Videos über 100 MB, die größten zuerst. Hier gewinnst du am schnellsten Platz.")) { withMediaPermission { showMedia(tr("Große Videos"), tr("Videos über 100 MB, die größten zuerst.")) { MediaCleaner.bigVideos(this) } } }
        feature("🎞", tr("Mittelgroße Videos"), tr("Videos zwischen 20 und 100 MB.")) { withMediaPermission { showMedia(tr("Mittelgroße Videos"), tr("Videos zwischen 20 und 100 MB.")) { MediaCleaner.mediumVideos(this) } } }
        feature("🖼", tr("Große Fotos"), tr("Fotos über 8 MB, die größten zuerst.")) { withMediaPermission { showMedia(tr("Große Fotos"), tr("Fotos über 8 MB, die größten zuerst.")) { MediaCleaner.bigPhotos(this) } } }
        feature("🕰", tr("Alte Fotos und Videos"), tr("Dateien über 5 MB, die älter als ein Jahr sind. Du entscheidest vor dem Löschen.")) { withMediaPermission { showMedia(tr("Alte Fotos und Videos"), tr("Dateien über 5 MB, die älter als ein Jahr sind.")) { MediaCleaner.oldMedia(this) } } }
        feature("💬", tr("WhatsApp, Telegram & Co."), tr("Empfangene Fotos und Videos aus Messengern, die größten zuerst.")) { withMediaPermission { showMedia(tr("Messenger-Medien"), tr("Fotos und Videos aus WhatsApp, Telegram, Signal und Messenger, die größten zuerst.")) { MediaCleaner.messenger(this) } } }
        if (android.os.Build.VERSION.SDK_INT >= 30)
            feature("♻", tr("Papierkorb der Galerie"), tr("Gelöschte Fotos und Videos liegen noch bis zu 30 Tage im Papierkorb und belegen Platz. Hier leerst du ihn endgültig.")) { withMediaPermission { showMedia(tr("Papierkorb der Galerie"), tr("Gelöschte Fotos und Videos, die noch im Papierkorb liegen.")) { MediaCleaner.trash(this) } } }
        section(tr("Dateien und Apps"))
        feature("📥", tr("Downloads aufräumen"), tr("Öffnet den Download-Ordner. Gefunden werden alte APK-Dateien, temporäre Dateien, große Dateien und leere Ordner.")) { pickFolder(downloads = true) }
        feature("🧹", tr("Beliebigen Ordner aufräumen"), tr("Du wählst einen Ordner, OneClean durchsucht ihn nur lesend und zeigt, was entfernt werden kann.")) { pickFolder() }
        feature("📱", tr("Ungenutzte Apps"), tr("Apps, die du seit 30 Tagen nicht geöffnet hast, nach Größe sortiert. Deinstalliert wird nur, wenn du es bestätigst.")) { showApps() }
        feature("🧽", tr("OneClean-Zwischenspeicher"), tr("Leert den eigenen Zwischenspeicher von OneClean (%1\$s).", formatSize(OwnCache.size(this)))) { toast(tr("%1\$s freigegeben", formatSize(OwnCache.clear(this)))); showHome() }
        section(tr("Kalender"))
        feature("📅", tr("Kalender aufräumen"), tr("Findet doppelte Termine und Termine, die älter als ein Jahr sind. Serientermine bleiben unberührt.")) { withCalendarPermission { showCalendar() } }
        section(tr("Gerät"))
        feature("📊", tr("Geräte-Check"), tr("Android-Version, Sicherheitsupdate, Arbeitsspeicher, Speicher und Akku auf einen Blick, mit Hinweis, wenn dein Sicherheitsupdate veraltet ist.")) { showDevice() }
        space(8)
        if (!isPro) menuButton(tr("⭐  Werbefrei mit Pro (3,99 € einmalig)")) { showPro() }
        adSlot()
        space(12)
        text(
            if (isPro) tr("Kein Tracking. Alles bleibt auf deinem Gerät. Gelöscht wird nur nach deiner Bestätigung.")
            else tr("Deine Kalender-, Speicher- und App-Daten bleiben auf deinem Gerät. Gelöscht wird nur nach deiner Bestätigung. Für die Werbung werden Banner von Partnern (Awin) aus dem Internet geladen."),
            grey, 13f,
        )
        link(tr("Datenschutzerklärung"), "https://oneberlinmedia.de/app-store/oneclean/datenschutz/")
        link("OneMultimedia", "https://oneberlinmedia.de/onemultimedia/")
        menuButton("🌐  Sprache / Language") { showLanguages() }
        text(tr("Version %1\$s", Updater.currentVersion(this)), grey, 12f)
    }

    private fun showLanguages() {
        val cur = I18n.choice(this)
        val codes = listOf("auto") + I18n.LANGS.map { it.first }
        val names = listOf("Automatisch / Automatic") + I18n.LANGS.map { it.second }
        AlertDialog.Builder(this)
            .setTitle("Sprache / Language")
            .setSingleChoiceItems(names.toTypedArray(), codes.indexOf(cur).coerceAtLeast(0)) { d, i ->
                I18n.setChoice(this, codes[i])
                d.dismiss()
                recreate()
            }
            .setNegativeButton("✕", null)
            .show()
    }

    private fun showCalendar() {
        busy(tr("Kalender wird geprüft …"))
        Thread {
            val r = try { CalendarCleaner.scan(contentResolver) } catch (e: Exception) { null }
            runOnUiThread {
                content.removeAllViews()
                back()
                heading(tr("Kalender"))
                if (r == null) {
                    text(tr("Der Kalender konnte nicht gelesen werden. Bitte Berechtigung prüfen."), grey)
                    return@runOnUiThread
                }
                text(tr("%1\$s Termine geprüft. Serientermine bleiben unberührt.", r.total), grey)
                space(8)
                card(tr("Doppelte Termine"), tr("%1\$s gefunden", r.duplicates.size)) {
                    if (r.duplicates.isEmpty()) toast(tr("Keine doppelten Termine."))
                    else confirm(tr("%1\$s doppelte Termine löschen? Je ein Original bleibt erhalten.", r.duplicates.size)) {
                        toast(tr("%1\$s Termine gelöscht", CalendarCleaner.delete(contentResolver, r.duplicates)))
                        showCalendar()
                    }
                }
                card(tr("Alte Termine (älter als 1 Jahr)"), tr("%1\$s gefunden", r.old.size)) {
                    if (r.old.isEmpty()) toast(tr("Keine alten Termine."))
                    else confirm(tr("%1\$s alte Termine löschen?", r.old.size)) {
                        toast(tr("%1\$s Termine gelöscht", CalendarCleaner.delete(contentResolver, r.old)))
                        showCalendar()
                    }
                }
                adSlot()
            }
        }.start()
    }

    private var pickedTree: Uri? = null

    private fun pickFolder(downloads: Boolean = false) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        if (downloads && android.os.Build.VERSION.SDK_INT >= 26)
            i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"))
        startActivityForResult(i, REQ_TREE)
    }

    private fun showStorage(tree: Uri) {
        busy(tr("Ordner wird geprüft …"))
        Thread {
            val items = try { StorageCleaner.scan(contentResolver, tree) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                content.removeAllViews()
                back()
                heading(tr("Speicher"))
                text(tr("Gewählter Ordner geprüft. Nichts wird ohne Bestätigung gelöscht."), grey)
                space(8)
                if (items.isEmpty()) text(tr("Hier gibt es nichts aufzuräumen. 🎉"), grey)
                for (kind in StorageCleaner.Kind.values()) {
                    val group = items.filter { it.kind == kind }
                    if (group.isEmpty()) continue
                    val size = group.sumOf { it.size }
                    val sub = tr("%1\$s Einträge", group.size) + (if (size > 0) " · ${formatSize(size)}" else "")
                    card(kind.label, sub) {
                        confirm(tr("%1\$s Einträge (%2\$s) löschen?", group.size, formatSize(size))) {
                            toast(tr("%1\$s gelöscht", StorageCleaner.delete(contentResolver, group)))
                            showStorage(tree)
                        }
                    }
                }
                adSlot()
            }
        }.start()
    }

    private fun showApps() {
        if (!AppCleaner.hasUsageAccess(this)) {
            content.removeAllViews()
            back()
            heading(tr("Ungenutzte Apps"))
            text(tr("Damit OneClean sieht, wann du Apps zuletzt geöffnet hast, braucht es den Zugriff auf die Nutzungsdaten. Die Daten verlassen dein Gerät nicht."), grey)
            space(8)
            menuButton(tr("Zugriff in den Einstellungen erlauben")) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            return
        }
        busy(tr("Apps werden geprüft …"))
        Thread {
            val apps = try { AppCleaner.scan(this) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                content.removeAllViews()
                back()
                heading(tr("Ungenutzte Apps"))
                text(tr("Apps, die du seit mindestens 30 Tagen nicht geöffnet hast – nach Größe sortiert."), grey)
                space(8)
                if (apps.isEmpty()) text(tr("Keine ungenutzten Apps gefunden."), grey)
                for (a in apps) {
                    card(a.label, tr("%1\$s · seit %2\$s Tagen nicht genutzt", formatSize(a.sizeBytes), a.daysUnused)) {
                        startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")))
                    }
                }
                adSlot()
            }
        }.start()
    }

    private var pendingDelete: List<MediaCleaner.Item> = emptyList()

    private fun showQuick() {
        busy(tr("Dein Handy wird geprüft … das kann bei vielen Fotos etwas dauern."))
        Thread {
            fun scan(f: () -> List<MediaCleaner.Item>) = try { f() } catch (_: Exception) { emptyList() }
            val shots = scan { MediaCleaner.screenshots(this) }
            val trash = scan { MediaCleaner.trash(this) }
            val dups = scan { MediaCleaner.duplicates(this) }
            val junk = (shots + trash + dups).distinctBy { it.uri }
            val cacheSize = OwnCache.size(this)
            val big = listOf(
                Triple(tr("Große Videos"), tr("Videos über 100 MB."), scan { MediaCleaner.bigVideos(this) }),
                Triple(tr("Große Fotos"), tr("Fotos über 8 MB."), scan { MediaCleaner.bigPhotos(this) }),
                Triple(tr("Messenger-Medien"), tr("Fotos und Videos aus WhatsApp, Telegram, Signal und Messenger."), scan { MediaCleaner.messenger(this) }),
                Triple(tr("Alte Fotos und Videos"), tr("Dateien über 5 MB, älter als ein Jahr."), scan { MediaCleaner.oldMedia(this) }),
            ).filter { it.third.isNotEmpty() }
            val junkSize = junk.sumOf { it.size } + cacheSize
            runOnUiThread {
                content.removeAllViews()
                back()
                heading(tr("Ergebnis"))
                text(formatSize(junkSize), teal, 40f)
                text(if (junkSize > 0) tr("Müll gefunden, den du sicher löschen kannst.") else tr("Auf deinem Handy ist nichts Überflüssiges. 🎉"), navy, 16f)
                space(8)
                if (shots.isNotEmpty()) card(tr("Screenshots"), tr("%1\$s Dateien · %2\$s", shots.size, formatSize(shots.sumOf { it.size }))) { renderMedia(tr("Screenshots"), tr("Screenshots auf deinem Gerät."), shots) }
                if (trash.isNotEmpty()) card(tr("Papierkorb der Galerie"), tr("%1\$s Dateien · %2\$s", trash.size, formatSize(trash.sumOf { it.size }))) { renderMedia(tr("Papierkorb der Galerie"), tr("Gelöschte Fotos und Videos."), trash) }
                if (dups.isNotEmpty()) card(tr("Doppelte Fotos und Videos"), tr("%1\$s Kopien · %2\$s", dups.size, formatSize(dups.sumOf { it.size }))) { renderMedia(tr("Doppelte Fotos und Videos"), tr("Das älteste Exemplar bleibt erhalten."), dups) }
                if (cacheSize > 0) card(tr("OneClean-Zwischenspeicher"), formatSize(cacheSize)) {}
                if (junkSize > 0) {
                    space(8)
                    content.addView(Button(this).apply {
                        text = tr("🧹  Jetzt bereinigen (%1\$s)", formatSize(junkSize)); isAllCaps = false; textSize = 18f
                        setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
                        background = roundBg(teal, 18)
                        setPadding(dp(18), dp(20), dp(18), dp(20))
                        setOnClickListener {
                            confirm(tr("%1\$s Dateien (%2\$s) löschen? Je ein Original der Doppelten bleibt erhalten.", junk.size, formatSize(junk.sumOf { it.size }))) {
                                OwnCache.clear(this@MainActivity)
                                if (junk.isEmpty()) { toast(tr("Zwischenspeicher geleert")); showHome() } else deleteMedia(junk)
                            }
                        }
                    }, LinearLayout.LayoutParams(-1, -2))
                }
                if (big.isNotEmpty()) {
                    section(tr("Große Platzfresser – du entscheidest"))
                    for ((t, h, l) in big) card(t, tr("%1\$s Dateien · %2\$s", l.size, formatSize(l.sumOf { it.size }))) { renderMedia(t, h, l) }
                }
                adSlot()
            }
        }.start()
    }

    private fun showMedia(title: String, hint: String, scan: () -> List<MediaCleaner.Item>) {
        busy(tr("%1\$s werden gesucht …", title))
        Thread {
            val items = try { scan() } catch (e: Exception) { emptyList() }
            runOnUiThread { renderMedia(title, hint, items) }
        }.start()
    }

    private fun renderMedia(title: String, hint: String, items: List<MediaCleaner.Item>) {
        run {
            run {
                content.removeAllViews()
                back()
                heading(title)
                text(hint, grey)
                space(8)
                if (items.isEmpty()) {
                    text(tr("Nichts gefunden. 🎉"), grey)
                } else {
                    val total = items.sumOf { it.size }
                    text(tr("%1\$s Dateien · %2\$s", items.size, formatSize(total)), navy, 16f)
                    menuButton(tr("Alle %1\$s löschen (%2\$s)", items.size, formatSize(total))) {
                        confirm(tr("%1\$s Dateien (%2\$s) löschen?", items.size, formatSize(total))) { deleteMedia(items) }
                    }
                    for (it in items.take(40)) card(it.name, formatSize(it.size)) {}
                    if (items.size > 40) text(tr("… und %1\$s weitere", items.size - 40), grey)
                }
                adSlot()
            }
        }
    }

    private fun deleteMedia(items: List<MediaCleaner.Item>) {
        pendingDelete = items
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                val pi = android.provider.MediaStore.createDeleteRequest(contentResolver, items.map { it.uri })
                startIntentSenderForResult(pi.intentSender, REQ_DEL, null, 0, 0, 0)
            } catch (e: Exception) { toast(tr("Löschen nicht möglich.")) }
        } else {
            var n = 0
            for (it in items) try { n += contentResolver.delete(it.uri, null, null) } catch (_: Exception) {}
            toast(tr("%1\$s Dateien gelöscht", n)); showHome()
        }
    }

    private fun showCache() {
        if (!AppCleaner.hasUsageAccess(this)) {
            content.removeAllViews()
            back()
            heading(tr("App-Zwischenspeicher"))
            text(tr("Damit OneClean sehen kann, wie viel Zwischenspeicher jede App belegt, braucht es den Zugriff auf die Nutzungsdaten. Die Daten verlassen dein Gerät nicht."), grey)
            space(8)
            menuButton(tr("Zugriff in den Einstellungen erlauben")) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            return
        }
        busy(tr("Apps werden geprüft …"))
        Thread {
            val apps = try { StorageInfo.cacheApps(this) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                content.removeAllViews()
                back()
                heading(tr("App-Zwischenspeicher"))
                text(tr("Apps mit mehr als 5 MB Zwischenspeicher. Tippe eine App an und wähle dort Speicher > Cache leeren. Android erlaubt es Apps nicht, den Cache anderer Apps selbst zu leeren."), grey)
                space(8)
                if (apps.isEmpty()) text(tr("Nichts Auffälliges gefunden. 🎉"), grey)
                else text(tr("Zusammen %1\$s", formatSize(apps.sumOf { it.cacheBytes })), navy, 16f)
                for (a in apps) {
                    card(a.label, formatSize(a.cacheBytes)) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")))
                    }
                }
                adSlot()
            }
        }.start()
    }

    private fun withMediaPermission(action: () -> Unit) {
        val perms = if (android.os.Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) action()
        else { pendingAfterPermission = action; requestPermissions(perms, REQ_MEDIA) }
    }

    private fun showPro() {
        content.removeAllViews()
        back()
        heading(tr("OneClean Pro"))
        text(tr("OneClean ist kostenlos mit allen Funktionen und gekennzeichneter Partnerwerbung.\n\nMit Pro (einmalig 3,99 €, kein Abo) nutzt du OneClean komplett ohne Werbung und es werden keine Werbebanner aus dem Internet geladen."), navy)
        space(12)
        if (isPro) {
            text(tr("Pro ist aktiv. Vielen Dank!"), teal, 16f)
            return
        }
        link(tr("Pro-Schlüssel kaufen"), "https://oneberlinmedia.de/shop/oneclean/")
        space(8)
        text(tr("Schon einen Schlüssel?"), grey)
        val input = EditText(this).apply {
            hint = "XXXX-XXXX-XXXX"
            setSingleLine()
            isAllCaps = true
        }
        content.addView(input)
        menuButton(tr("Freischalten")) {
            val key = input.text.toString().replace("\\s".toRegex(), "").uppercase()
            if (keyRe.matches(key)) {
                prefs.edit().putString("pro_key", key).apply()
                toast(tr("Pro freigeschaltet"))
                showHome()
            } else toast(tr("Der Schlüssel hat ein ungültiges Format."))
        }
    }

    // ---------- Berechtigungen / Ergebnisse ----------

    private fun withCalendarPermission(action: () -> Unit) {
        val perms = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        if (perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            action()
        } else {
            pendingAfterPermission = action
            requestPermissions(perms, REQ_CAL)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MEDIA) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) pendingAfterPermission?.invoke()
            else toast(tr("Ohne Zugriff auf Fotos und Videos kann OneClean sie nicht prüfen."))
            pendingAfterPermission = null
            return
        }
        if (requestCode == REQ_CAL) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                pendingAfterPermission?.invoke()
            } else toast(tr("Ohne Kalender-Zugriff kann OneClean den Kalender nicht prüfen."))
            pendingAfterPermission = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_DEL) {
            if (resultCode == RESULT_OK) toast(tr("%1\$s Dateien gelöscht", pendingDelete.size))
            pendingDelete = emptyList(); showHome(); return
        }
        if (requestCode == REQ_TREE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try { contentResolver.takePersistableUriPermission(uri, flags) } catch (_: Exception) {}
            pickedTree = uri
            showStorage(uri)
        }
    }

    // ---------- Bausteine ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun heading(t: String) {
        content.addView(TextView(this).apply {
            text = t; textSize = 28f; setTypeface(null, Typeface.BOLD); setTextColor(navy)
            setPadding(0, 0, 0, dp(8))
        })
    }

    private fun text(t: String, color: Int, size: Float = 15f) {
        content.addView(TextView(this).apply {
            text = t; textSize = size; setTextColor(color); setLineSpacing(0f, 1.2f)
            setPadding(0, dp(4), 0, dp(4))
        })
    }

    private fun space(h: Int) {
        content.addView(View(this), LinearLayout.LayoutParams(1, dp(h)))
    }

    private fun roundBg(color: Int, radius: Int = 14) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun menuButton(label: String, onClick: () -> Unit) {
        content.addView(Button(this).apply {
            text = label; isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = roundBg(navy)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun card(title: String, sub: String, onClick: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(Color.WHITE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dp(2).toFloat()
            setOnClickListener { onClick() }
        }
        box.addView(TextView(this).apply { text = title; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(navy) })
        box.addView(TextView(this).apply { text = sub; textSize = 14f; setTextColor(grey) })
        content.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun section(t: String) {
        content.addView(TextView(this).apply {
            text = t.uppercase(); textSize = 12f; setTypeface(null, Typeface.BOLD); setTextColor(teal)
            letterSpacing = 0.08f
            setPadding(dp(4), dp(22), 0, dp(2))
        })
    }

    private fun feature(icon: String, title: String, desc: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg(Color.WHITE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            elevation = dp(2).toFloat()
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply {
            text = icon; textSize = 26f; gravity = Gravity.CENTER
            background = roundBg(Color.parseColor("#E8F6F4"), 12)
        }, LinearLayout.LayoutParams(dp(52), dp(52)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        col.addView(TextView(this).apply { text = title; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(navy) })
        col.addView(TextView(this).apply { text = desc; textSize = 13f; setTextColor(grey); setLineSpacing(0f, 1.15f) })
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply { text = "›"; textSize = 24f; setTextColor(grey) })
        content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun showDevice() {
        content.removeAllViews()
        back()
        heading(tr("Geräte-Check"))
        val sdk = android.os.Build.VERSION.SDK_INT
        text("${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${android.os.Build.MODEL}", navy, 17f)
        space(6)
        card(tr("Android %1\$s", android.os.Build.VERSION.RELEASE), tr("API-Stufe %1\$s", sdk)) {}
        val patch = if (sdk >= 23) android.os.Build.VERSION.SECURITY_PATCH else ""
        var warn = ""
        val patchText = try {
            val d = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(patch)!!
            val days = ((System.currentTimeMillis() - d.time) / 86400000L).toInt()
            warn = if (days > 180) tr("Dein Sicherheitsupdate ist über %1\$s Tage alt. Prüfe, ob ein Update bereitsteht.", days) else tr("Sicherheitsupdate ist aktuell genug.")
            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(d)
        } catch (_: Exception) { tr("unbekannt") }
        card(tr("Sicherheitsupdate: %1\$s", patchText), warn.ifEmpty { tr("Stand deiner Systemsicherheit") }) {}
        val am = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        card(tr("Arbeitsspeicher"), tr("%1\$s frei von %2\$s", formatSize(mi.availMem), formatSize(mi.totalMem))) {}
        val sp = StorageInfo.space()
        card(tr("Speicher"), tr("%1\$s frei von %2\$s", formatSize(sp.free), formatSize(sp.total))) {}
        val bi = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (bi != null) {
            val lvl = bi.getIntExtra("level", -1) * 100 / bi.getIntExtra("scale", 100).coerceAtLeast(1)
            val charging = bi.getIntExtra("status", 0).let { it == 2 || it == 5 }
            val temp = bi.getIntExtra("temperature", 0) / 10.0
            card(tr("Akku: %1\$s %%", lvl), (if (charging) tr("wird geladen") else tr("nicht am Ladegerät")) + " · ${"%.1f".format(temp)} °C") {}
        }
        space(6)
        text(tr("Die Werte werden nur auf deinem Gerät gelesen und nirgendwohin gesendet."), grey, 13f)
        adSlot()
    }

    private fun link(label: String, url: String) {
        content.addView(TextView(this).apply {
            text = label; textSize = 15f; setTextColor(teal); setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        })
    }

    private fun back() {
        maybeFullScreenAd()
        content.addView(TextView(this).apply {
            text = tr("‹ Zurück"); textSize = 15f; setTextColor(teal); setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
            setOnClickListener { showHome() }
        })
    }

    private fun busy(msg: String) {
        content.removeAllViews()
        text(msg, grey, 16f)
    }

    private fun confirm(msg: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton(tr("Ja, löschen")) { _, _ -> onYes() }
            .setNegativeButton(tr("Abbrechen"), null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_CAL = 1
        private const val REQ_TREE = 2
        private const val REQ_MEDIA = 3
        private const val REQ_DEL = 4
    }
}
