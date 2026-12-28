package de.onemultimedia.oneclean

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Zeigt Werbebanner so, wie sie auf der Website angelegt sind: mit Bewegung, Video, als Popup, Einschub oder Leiste.
 * Jedes Banner ist eine kleine Seite von oneberlinmedia.de. Höhe und Schließen meldet sie über den Seitentitel.
 */
object AdView {
    private const val HOME = "https://oneberlinmedia.de/"
    private val shown = HashSet<Int>()

    /** [height] in dp, 0 wenn nichts zu zeigen ist. Links öffnen nie im Banner, sondern rufen [click]. */
    @SuppressLint("SetJavaScriptEnabled")
    fun web(ctx: Context, page: String, click: () -> Unit, height: (Int) -> Unit, close: () -> Unit = {}): WebView? {
        if (!page.startsWith(HOME)) return null
        // Nur für automatische Tests am Computer: adb shell settings put global holdir_ohne_werbung 1
        if (Settings.Global.getInt(ctx.contentResolver, "holdir_ohne_werbung", 0) == 1) return null
        return try {
            object : WebView(ctx) {
                // Beim Entfernen oder Ersetzen der App wirft die Webansicht hier sonst einen Fehler, der die App beendet.
                override fun onWindowFocusChanged(focus: Boolean) { try { super.onWindowFocusChanged(focus) } catch (_: SecurityException) {} }
            }.apply {
                setBackgroundColor(Color.TRANSPARENT)
                isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false; settings.allowContentAccess = false
                settings.textZoom = 100
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { if (r.hasGesture()) click(); return true }
                    override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) height(0) }
                    override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, a: WebResourceResponse) { if (r.isForMainFrame) height(0) }
                    override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { height(0); return true }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(v: WebView, title: String?) {
                        if (title == "zu:1") close() else if (title?.startsWith("hoehe:") == true) title.drop(6).toIntOrNull()?.let { height(it.coerceIn(0, 2000)) }
                    }
                }
                loadUrl(page)
            }
        } catch (_: Exception) { null } // Auf manchen Geräten fehlt die Android-Webansicht.
    }

    /** Popup, Einschub oder Leiste aus der Antwort der Website, zur angelegten Zeit und so oft wie dort eingestellt. */
    fun window(a: Activity, o: JSONObject, click: (String) -> Unit, seen: (Int) -> Unit) {
        val id = o.optInt("ad"); val pause = o.optInt("pause", -1); val url = o.optString("url")
        val store = a.getSharedPreferences("werbefenster", Context.MODE_PRIVATE)
        val last = store.getLong("$id", 0)
        val due = when (pause) { 0 -> true; -1 -> id !in shown; -2 -> last == 0L; else -> System.currentTimeMillis() - last > pause * 60_000L }
        if (!due || !url.startsWith(HOME)) return
        val decor = a.window.decorView
        var tries = 0
        fun start() {
            if (a.isFinishing || a.isDestroyed) return
            // Nicht über andere Fenster oder in den Hintergrund legen.
            if (!a.hasWindowFocus()) { if (tries++ < 60) decor.postDelayed(::start, 2000); return }
            show(a, o, { click(url) }) { shown += id; store.edit().putLong("$id", System.currentTimeMillis()).apply(); seen(id) }
        }
        decor.postDelayed(::start, o.optInt("nach", 1).coerceIn(1, 600) * 1000L)
    }

    private fun show(a: Activity, o: JSONObject, click: () -> Unit, seen: () -> Unit) {
        val art = o.optString("art"); val popup = art == "popup"
        val d = Dialog(a, android.R.style.Theme_Translucent_NoTitleBar)
        val w = d.window ?: return
        val dp = a.resources.displayMetrics.density
        var open = false
        val gone = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { d.dismiss() }
        }
        val view = web(a, o.optString("seite"), { click(); d.dismiss() }, { h ->
            if (h == 0) d.dismiss() else {
                if (!popup) w.setLayout(w.attributes.width, (h * dp).toInt())
                if (!open) { 
                    open = true; seen()
                    // Wer gerade tippen wollte, trifft noch die App und nicht versehentlich die Werbung.
                    a.window.decorView.postDelayed({ if (d.isShowing) w.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) }, 700)
                }
            }
        }, { d.dismiss() }) ?: return
        view.contentDescription = o.optString("title")
        d.setContentView(view)
        d.setOnDismissListener { a.window.decorView.removeOnAttachStateChangeListener(gone); view.destroy() }
        a.window.decorView.addOnAttachStateChangeListener(gone)
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        // Bis das Banner da ist, bleibt die App bedienbar. Leisten und Einschub sperren sie nie.
        w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        if (!popup) w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val full = WindowManager.LayoutParams.MATCH_PARENT
        val wide = ((o.optInt("breite", 340) + 32) * dp).toInt()
        w.setLayout(if (art == "slide_in" && wide < a.resources.displayMetrics.widthPixels) wide else full, if (popup) full else 1)
        w.setGravity(when (art) { "popup" -> Gravity.CENTER; "sticky_top" -> Gravity.TOP; "slide_in" -> Gravity.BOTTOM or (if (o.optBoolean("seite_rechts", true)) Gravity.END else Gravity.START); else -> Gravity.BOTTOM })
        d.show()
    }
}
