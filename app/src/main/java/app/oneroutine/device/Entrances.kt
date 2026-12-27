package app.oneroutine.device

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import android.widget.Toast
import app.oneroutine.R
import app.oneroutine.core.*
import app.oneroutine.ui.MainActivity

/** Alarms, restarts and clock changes. */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val wait = goAsync()
        val signal = when (i.action) {
            Intent.ACTION_BOOT_COMPLETED -> Signal.Event(Happening(Kind.BOOT), "Phone restarted")
            QUICK -> Store(c).quick.ifBlank { null }?.let(Signal::Run) ?: Signal.Update()
            else -> Signal.Update()
        }
        Hub.send(c, signal) { wait.finish() }
    }
    companion object {
        const val ALARM = "app.oneroutine.ALARM"
        const val QUICK = "app.oneroutine.QUICK"
    }
}

/** Reads only which app posted a notification, never what it says. */
class NotificationWatcher : NotificationListenerService() {
    private val last = HashMap<String, Long>()
    override fun onNotificationPosted(n: StatusBarNotification) {
        val app = n.packageName
        if (app == packageName || n.isOngoing || n.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val store = Store(this)
        if (store.routines.none { r -> r.enabled && r.conditions.any { it.kind == Kind.NOTIFICATION && it.value == app } }) return
        val now = System.currentTimeMillis()
        if (now - (last[app] ?: 0) < 5_000) return // Chat apps often post several updates for one message.
        last[app] = now
        Hub.send(this, Signal.Event(Happening(Kind.NOTIFICATION, app), "Notification received"))
    }
}

/** Opened by Android when a tag that OneRoutine set up is tapped. */
class NfcActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        @Suppress("DEPRECATION")
        val token = (intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)?.firstOrNull() as? NdefMessage)
            ?.records?.firstOrNull { it.toMimeType() == MIME }?.payload?.toString(Charsets.UTF_8)
        if (token != null) Hub.send(this, Signal.Event(Happening(Kind.NFC, token), "NFC tag tapped"))
        finish()
    }
    companion object { const val MIME = "application/vnd.app.oneroutine.tag" }
}

/** Runs one routine from a home screen shortcut. Not exported, so only the launcher can use it on the user's behalf. */
class RunActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        intent.getStringExtra("id")?.let { Hub.send(this, Signal.Run(it)) }
        finish()
    }
}

class QuickTile : TileService() {
    override fun onStartListening() {
        val s = Store(this)
        val r = s.routines.firstOrNull { it.id == s.quick }
        qsTile?.apply {
            label = r?.name ?: "Choose a routine"
            state = if (r != null && r.id in s.state.frames) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
    override fun onClick() {
        val id = Store(this).quick
        if (id.isNotBlank()) return unlockAndRun { Hub.send(this, Signal.Run(id)) { onStartListening() } }
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(Alerts.open(this))
        else Toast.makeText(this, "Choose a routine in OneRoutine settings", Toast.LENGTH_SHORT).show()
    }
}

class QuickWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = render(c, m, ids)
    companion object {
        fun refresh(c: Context) {
            val m = AppWidgetManager.getInstance(c) ?: return
            render(c, m, m.getAppWidgetIds(ComponentName(c, QuickWidget::class.java)) ?: return)
        }
        private fun render(c: Context, m: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val s = Store(c)
            val r = s.routines.firstOrNull { it.id == s.quick }
            val tap = if (r == null) PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                else PendingIntent.getBroadcast(c, 1, Intent(c, WakeReceiver::class.java).setAction(WakeReceiver.QUICK), PendingIntent.FLAG_IMMUTABLE)
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setTextViewText(R.id.widget_title, r?.name ?: "OneRoutine")
            v.setTextViewText(R.id.widget_state, if (r == null) "Tap to choose a routine" else if (r.id in s.state.frames) "On. Tap to stop" else "Tap to start")
            v.setOnClickPendingIntent(R.id.widget_root, tap)
            m.updateAppWidget(ids, v)
        }
    }
}
