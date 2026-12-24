package de.onemultimedia.oneclean

import android.app.Activity
import android.app.Service
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.CallLog.Calls
import android.provider.Telephony.Sms
import java.text.DateFormat
import java.util.Date

private const val DAY = 86400_000L

/** Anrufliste: verpasste, abgelehnte und alte Anrufe. Nichts davon ist vorausgewählt. */
object CallCleaner {
    fun scan(ctx: Context): List<Group> {
        val fmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val limit = System.currentTimeMillis() - 90 * DAY
        val missed = ArrayList<Entry>()
        val rejected = ArrayList<Entry>()
        val old = ArrayList<Entry>()
        val all = ArrayList<Entry>()
        ctx.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls._ID, Calls.NUMBER, Calls.CACHED_NAME, Calls.TYPE, Calls.DATE), null, null, "${Calls.DATE} DESC")!!.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(1).orEmpty()
                val name = c.getString(2).orEmpty()
                val type = c.getInt(3)
                val date = c.getLong(4)
                val sign = when (type) { Calls.OUTGOING_TYPE -> "↗ "; Calls.INCOMING_TYPE -> "↙ "; else -> "✕ " }
                val info = sign + fmt.format(Date(date)) + if (name.isNotEmpty()) " · $number" else ""
                val e = Entry(name.ifEmpty { number.ifEmpty { tr("Unbekannte Nummer") } }, 0, date, Kind.CALL, ContentUris.withAppendedId(Calls.CONTENT_URI, c.getLong(0)), info = info)
                all.add(e)
                when (type) {
                    Calls.MISSED_TYPE -> missed.add(e)
                    Calls.REJECTED_TYPE, Calls.BLOCKED_TYPE -> rejected.add(e)
                }
                if (date < limit) old.add(e)
            }
        }
        val hint = tr("Du entscheidest, was gelöscht wird.")
        return listOf(
            Group(Icons.missed, tr("Verpasste Anrufe"), hint, missed),
            Group(Icons.blocked, tr("Abgelehnte und blockierte Anrufe"), hint, rejected),
            Group(Icons.old, tr("Alte Anrufe (älter als 90 Tage)"), hint, old),
            Group(Icons.call, tr("Alle Anrufe"), hint, all),
        ).filter { it.entries.isNotEmpty() }
    }
}

/**
 * SMS lesen geht mit Berechtigung. Löschen erlaubt Android nur der eingestellten SMS-App, deshalb übernimmt Blitzputz
 * diese Rolle kurz. Die dafür nötigen Bausteine sind sonst abgeschaltet, damit Blitzputz nirgends als SMS-App auftaucht.
 */
object SmsCleaner {
    class Result(val groups: List<Group>, val total: Int)

    private val CODE_WORD = Regex("\\b(code|codes|tan|m?tan|sms-?tan|pin|otp|passcode|einmalpasswort|einmalkennwort|kennwort)\\b|(best(ä|ae)tigungs|sicherheits|verifizierungs|verification|zugangs|freigabe|anmelde)-?\\s?code|код|codice|código|kod\\b|kodu\\b|验证码|認証コード|인증번호|رمز", RegexOption.IGNORE_CASE)
    private val CODE_NUMBER = Regex("(?<![\\d.,/])(\\d{4,8}|\\d{3}[ -]\\d{3})(?![\\d/]|[.,]\\d)")

    fun isCode(body: String) = body.length < 400 && CODE_WORD.containsMatchIn(body) && CODE_NUMBER.containsMatchIn(body)

    /** Firmen schreiben unter einem Namen oder einer Kurznummer, Menschen unter einer Telefonnummer. */
    fun isCompany(address: String): Boolean = address.isNotEmpty() && (address.any { it.isLetter() } && '@' !in address || address.count { it.isDigit() } in 3..6)

    fun scan(ctx: Context): Result {
        val fmt = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val now = System.currentTimeMillis()
        val codes = ArrayList<Entry>()
        val firms = ArrayList<Entry>()
        val old = ArrayList<Entry>()
        val all = ArrayList<Entry>()
        ctx.contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms._ID, Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.TYPE), null, null, "${Sms.DATE} DESC")!!.use { c ->
            while (c.moveToNext()) {
                val address = c.getString(1).orEmpty()
                val body = c.getString(2).orEmpty()
                val date = c.getLong(3)
                val inbox = c.getInt(4) == Sms.MESSAGE_TYPE_INBOX
                val who = address.ifEmpty { tr("Unbekannte Nummer") }
                val e = Entry(who, 0, date, Kind.SMS, ContentUris.withAppendedId(Sms.CONTENT_URI, c.getLong(0)), info = (if (inbox) "" else "↗ ") + fmt.format(Date(date)) + " · " + body.replace('\n', ' '))
                all.add(e)
                if (inbox && date < now - DAY && isCode(body)) codes.add(e)
                else if (inbox && date < now - 30 * DAY && isCompany(address)) firms.add(e)
                if (date < now - 365 * DAY) old.add(e)
            }
        }
        val hint = tr("Du entscheidest, was gelöscht wird.")
        return Result(
            listOf(
                Group(Icons.code, tr("Alte Bestätigungscodes"), hint, codes),
                Group(Icons.company, tr("Nachrichten von Firmen"), tr("SMS von Kurznummern und Firmennamen, älter als 30 Tage. Bitte prüfe, ob etwas Wichtiges dabei ist."), firms),
                Group(Icons.old, tr("Alte SMS (älter als 1 Jahr)"), hint, old),
                Group(Icons.sms, tr("Alle SMS"), hint, all),
            ).filter { it.entries.isNotEmpty() }, all.size,
        )
    }

    // ---------- SMS-App für kurze Zeit ----------

    private val PARTS = listOf("SmsReceiver", "MmsReceiver", "SmsReplyService", "SmsLinkActivity")

    fun isDefault(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 29) ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
        else Sms.getDefaultSmsPackage(ctx) == ctx.packageName

    /** Android übernimmt den Wechsel der SMS-App manchmal erst kurz nach der Bestätigung. */
    fun awaitDefault(ctx: Context): Boolean {
        repeat(20) { if (isDefault(ctx)) { Thread.sleep(500); return true }; Thread.sleep(250) }
        return false
    }

    fun enableParts(ctx: Context, on: Boolean) {
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        for (p in PARTS) {
            val c = ComponentName(ctx.packageName, "de.onemultimedia.oneclean.$p")
            if (ctx.packageManager.getComponentEnabledSetting(c) != state) ctx.packageManager.setComponentEnabledSetting(c, state, PackageManager.DONT_KILL_APP)
        }
    }

    /** Merkt sich die bisherige SMS-App und liefert die Abfrage, mit der Android den Wechsel bestätigen lässt. */
    fun requestIntent(ctx: Context): Intent? {
        prefs(ctx).edit().putString("sms_app", Sms.getDefaultSmsPackage(ctx)).apply()
        enableParts(ctx, true)
        if (Build.VERSION.SDK_INT < 29) return changeTo(ctx.packageName)
        val roles = ctx.getSystemService(RoleManager::class.java)
        return if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS)) roles.createRequestRoleIntent(RoleManager.ROLE_SMS) else null
    }

    fun previous(ctx: Context): String? = prefs(ctx).getString("sms_app", null)

    fun changeTo(pkg: String): Intent = Intent(Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Sms.Intents.EXTRA_PACKAGE_NAME, pkg)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("oneclean", Context.MODE_PRIVATE)
}

/** Solange Blitzputz SMS-App ist, muss es neue SMS selbst speichern, sonst gingen sie verloren. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return
        ctx.contentResolver.insert(Sms.Inbox.CONTENT_URI, ContentValues().apply {
            put(Sms.ADDRESS, parts[0].displayOriginatingAddress)
            put(Sms.BODY, parts.joinToString("") { it.displayMessageBody.orEmpty() })
            put(Sms.DATE, System.currentTimeMillis())
            put(Sms.DATE_SENT, parts[0].timestampMillis)
            put(Sms.READ, 0)
            put(Sms.SEEN, 0)
            val sub = intent.getIntExtra("subscription", -1)
            if (sub >= 0) put(Sms.SUBSCRIPTION_ID, sub)
        })
    }
}

/** Android verlangt von jeder SMS-App auch diese Bausteine. MMS kann Blitzputz nicht laden, darauf weist die App vorher hin. */
class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {}
}

class SmsReplyService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { stopSelf(); return START_NOT_STICKY }
}

/** Tippt jemand in dieser Zeit auf einen SMS-Link, geht er an die bisherige SMS-App weiter. */
class SmsLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = SmsCleaner.previous(this)
        try {
            if (app != null) startActivity(Intent(Intent.ACTION_SENDTO, intent.data).setPackage(app).apply { intent.extras?.let { putExtras(it) } })
        } catch (_: Exception) {}
        finish()
    }
}
