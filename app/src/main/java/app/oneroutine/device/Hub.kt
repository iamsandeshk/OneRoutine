package app.oneroutine.device

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import app.oneroutine.core.*
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/** Values that Android only reports as they change. Filled in by [Monitor]; null until known. */
object Live {
    @Volatile var wifiName: String? = null
    @Volatile var devices: Set<String>? = null
    @Volatile var faceDown: Boolean? = null
    @Volatile var app: String? = null
    @Volatile var location: Pair<Double, Double>? = null
}

/** The single entry point to the engine. Everything runs in order on one background thread. */
object Hub {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    /** Called on the main thread whenever routines may have changed. */
    val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun send(c: Context, signal: Signal = Signal.Update, edit: (Store.() -> Unit)? = null, done: (Throwable?) -> Unit = {}) {
        val app = c.applicationContext
        worker.execute {
            var problem: String? = null
            val error = runCatching {
                val store = Store(app)
                edit?.invoke(store)
                store.purgeDrafts()
                val engine = Engine(store, Device(app, store))
                val reading = engine.handle(signal)
                problem = engine.problems.firstOrNull()
                schedule(app, store, reading.nextEventChange)
                QuickWidget.refresh(app)
            }.onFailure { Log.e("OneRoutine", "Could not handle $signal", it) }.exceptionOrNull()
            main.post {
                Monitor.sync(app)
                listeners.forEach { it() }
                // Someone who just tapped Start is looking at the phone, so say what didn't work.
                if (signal is Signal.Run) problem?.let { Toast.makeText(app, it, Toast.LENGTH_LONG).show() }
                done(error)
            }
        }
    }

    /** Works out what [r] would do right now, without doing it. */
    fun preview(c: Context, r: Routine, done: (List<String>) -> Unit) {
        val app = c.applicationContext
        worker.execute {
            val lines = runCatching { Store(app).let { Engine(it, Device(app, it)).preview(r) } }.getOrElse { listOf("Couldn't check this routine") }
            main.post { done(lines) }
        }
    }

    private fun schedule(c: Context, store: Store, calendar: Long?) {
        val alarms = c.getSystemService(AlarmManager::class.java)
        val now = ZonedDateTime.now()
        val ends = store.state.frames.values.map { it.until }.filter { it in 1 until Long.MAX_VALUE }
        val auto = if (store.automatic) listOf(Rules.nextWake(store.routines, now), calendar) else emptyList()
        val next = (auto + ends).filterNotNull().minOrNull()
        val intent = PendingIntent.getBroadcast(c, 0, Intent(c, WakeReceiver::class.java).setAction(WakeReceiver.ALARM), PendingIntent.FLAG_IMMUTABLE)
        if (next == null) return alarms.cancel(intent)
        val at = maxOf(next, System.currentTimeMillis() + 1000)
        if (Needs.granted(c, Need.EXACT_ALARM)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }
}
