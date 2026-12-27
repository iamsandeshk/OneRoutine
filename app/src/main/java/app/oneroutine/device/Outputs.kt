package app.oneroutine.device

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import app.oneroutine.R
import app.oneroutine.core.*
import app.oneroutine.ui.MainActivity

/** Turns actions that open something into intents. */
object Launch {
    fun intent(c: Context, a: Action): Intent? = when (a.act) {
        Act.OPEN_APP -> c.packageManager.getLaunchIntentForPackage(a.value)
        Act.SHORTCUT -> shortcut(c, a.value)
        Act.OPEN_URL -> Intent(Intent.ACTION_VIEW, Uri.parse(a.value))
        Act.NAVIGATE -> Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(a.value)))
            .takeIf { it.resolveActivity(c.packageManager) != null } ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.value)))
        Act.TIMER -> Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, a.value.toInt() * 60).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        Act.INTERNET_PANEL -> Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        Act.BLUETOOTH_PANEL -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        else -> null
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * A shortcut intent is written by another app but launched with our identity, so it may only reach
     * exported activities, and never receives access to files.
     */
    private fun shortcut(c: Context, uri: String): Intent? = runCatching {
        val i = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
            selector = null
            clipData = null
            flags = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION).inv()
        }
        val target = i.resolveActivityInfo(c.packageManager, 0)
        i.takeIf { target != null && target.exported && target.packageName != c.packageName }
    }.getOrNull()
}

/** Notifications that routines show. */
object Alerts {
    const val STATUS = "status"
    private const val REMINDERS = "reminders"
    const val STATUS_ID = 1

    fun channels(c: Context) = c.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
        NotificationChannel(REMINDERS, "Reminders from routines", NotificationManager.IMPORTANCE_HIGH),
        NotificationChannel(STATUS, "Running in the background", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) }
    ))

    fun open(c: Context): PendingIntent = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    fun remind(c: Context, title: String, text: String, tap: PendingIntent = open(c)): Outcome {
        val nm = c.getSystemService(NotificationManager::class.java)
        channels(c)
        if (nm.getNotificationChannel(REMINDERS)?.importance == NotificationManager.IMPORTANCE_NONE) return Outcome(false, "Reminders are turned off in notification settings")
        nm.notify((System.nanoTime() / 1000).toInt(), Notification.Builder(c, REMINDERS).setSmallIcon(R.drawable.ic_bolt).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(tap).setAutoCancel(true).build())
        return Outcome(true, "")
    }

    /** Opens straight away when Android allows it, otherwise asks for a tap. */
    fun launch(c: Context, routine: String, what: String, i: Intent): Outcome {
        if (Settings.canDrawOverlays(c)) {
            c.startActivity(i)
            return Outcome(true, "")
        }
        val tap = PendingIntent.getActivity(c, (System.nanoTime() / 1000).toInt(), i, PendingIntent.FLAG_IMMUTABLE)
        return remind(c, routine, "Tap to continue: $what", tap).let { if (it.ok) it.copy(detail = "Waiting for you to tap the notification") else it }
    }
}

/** Reads messages aloud, then releases the speech engine. */
object Speaker {
    fun say(c: Context, text: String) {
        var tts: TextToSpeech? = null
        tts = TextToSpeech(c.applicationContext) { status ->
            val t = tts ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) { t.shutdown(); return@TextToSpeech }
            t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = t.shutdown()
                @Deprecated("Deprecated in Java") override fun onError(id: String?) = t.shutdown()
            })
            t.speak(text, TextToSpeech.QUEUE_ADD, null, "routine")
        }
    }
}
