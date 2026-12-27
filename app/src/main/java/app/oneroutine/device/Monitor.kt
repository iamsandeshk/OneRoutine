package app.oneroutine.device

import android.annotation.SuppressLint
import android.app.Notification
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.*
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.oneroutine.R
import app.oneroutine.core.*
import java.time.LocalDate
import java.time.ZoneId

/**
 * Watches the phone while at least one routine is on. It only turns on the sensors, location updates
 * and app checks that the enabled routines use.
 */
class Monitor : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var watching = emptySet<Kind>()
    private var usageFrom = 0L
    private var pending = false

    /** Several broadcasts often arrive together, so they are handled as one change. */
    private val update = Runnable { pending = false; Hub.send(this) }
    private fun changed() { if (!pending) { pending = true; handler.postDelayed(update, 400) } }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> address(i)?.let { Live.devices = Live.devices.orEmpty() + it }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> address(i)?.let { Live.devices = Live.devices.orEmpty() - it }
                BluetoothAdapter.ACTION_STATE_CHANGED -> if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_OFF) Live.devices = emptySet()
                Intent.ACTION_SCREEN_ON -> if (Kind.APP in watching) { handler.removeCallbacks(appCheck); handler.post(appCheck) }
                Intent.ACTION_SCREEN_OFF -> handler.removeCallbacks(appCheck)
            }
            changed()
        }
        @Suppress("DEPRECATION")
        private fun address(i: Intent) = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)?.address
    }

    private val network = if (Build.VERSION.SDK_INT >= 31) object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) = networkChanged((caps.transportInfo as? WifiInfo)?.ssid)
        override fun onLost(n: Network) = networkChanged(null)
    } else object : ConnectivityManager.NetworkCallback() {
        @Suppress("DEPRECATION")
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) = networkChanged(
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) getSystemService(WifiManager::class.java).connectionInfo?.ssid else null)
        override fun onLost(n: Network) = networkChanged(null)
    }
    private fun networkChanged(ssid: String?) {
        // Android reports "<unknown ssid>" without location access. That means unknown, not a different network.
        Live.wifiName = ssid?.takeIf { it != WifiManager.UNKNOWN_SSID }?.removeSurrounding("\"")
        handler.post { changed() }
    }

    private val audioDevices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>?) = changed()
        override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>?) = changed()
    }
    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>?) = changed()
    }
    private val audioMode: Any? = if (Build.VERSION.SDK_INT >= 31) AudioManager.OnModeChangedListener { changed() } else null

    private val gravity = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(e: SensorEvent) {
            // Different limits for turning on and off stop it flickering near the edge.
            val down = if (Live.faceDown == true) e.values[2] < -7f else e.values[2] < -9f
            if (down != Live.faceDown) { Live.faceDown = down; changed() }
        }
    }

    private val locations = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            // A fix that could be anywhere in the city would only cause false starts.
            if (l.accuracy <= 300) { Live.location = l.latitude to l.longitude; changed() }
        }
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val appCheck = object : Runnable {
        override fun run() {
            if (Needs.granted(this@Monitor, Need.USAGE)) runCatching {
                val now = System.currentTimeMillis()
                val events = getSystemService(UsageStatsManager::class.java).queryEvents(if (usageFrom == 0L) now - 3_600_000 else usageFrom, now)
                val e = UsageEvents.Event()
                var app = Live.app
                while (events != null && events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) app = e.packageName
                }
                usageFrom = now - 2_000 // Overlaps a little, since events can be recorded late.
                if (app != Live.app) { Live.app = app; limitCheck = 0; told = null; changed() }
                if (app != null && now >= limitCheck) enforceLimit(app, now)
            }
            handler.postDelayed(this, 1_500)
        }
    }

    private var limits = emptyList<Limit>()
    private var limitCheck = 0L
    private var told: String? = null

    /** Closes [app] once its rule's time for today is used up. Adding up the day is slow, so it only happens when it could matter. */
    private fun enforceLimit(app: String, now: Long) {
        limitCheck = now + 60_000
        var left = Long.MAX_VALUE
        for (l in limits.filter { app in it.apps }) {
            val rest = l.minutes * 60_000L - usedToday(l.apps, now)
            left = minOf(left, rest)
            if (rest > 0) continue
            val text = "${l.name}: today's ${Rules.minutes(l.minutes)} are used up"
            if (Needs.granted(this, Need.OVERLAY)) {
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Toast.makeText(this, text, Toast.LENGTH_LONG).show()
                limitCheck = now + 5_000 // Time for the Home screen to appear, and soon enough to catch a quick return.
            } else if (told != l.id) { told = l.id; Alerts.remind(this, l.name, "Today's ${Rules.minutes(l.minutes)} are used up") }
            return
        }
        if (left < 60_000) limitCheck = now + left
    }

    private fun usedToday(apps: Set<String>, now: Long): Long {
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val events = getSystemService(UsageStatsManager::class.java).queryEvents(midnight, now) ?: return 0
        val list = mutableListOf<AppEvent>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> list += AppEvent(e.timeStamp, e.packageName, true)
                UsageEvents.Event.ACTIVITY_PAUSED -> list += AppEvent(e.timeStamp, e.packageName, false)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> list += AppEvent(e.timeStamp, null, false)
            }
        }
        return Rules.usage(list, apps, midnight, now)
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        Alerts.channels(this)
        val n = Notification.Builder(this, Alerts.STATUS).setSmallIcon(R.drawable.ic_bolt).setContentTitle("Routines are on")
            .setContentText("OneRoutine is watching for your conditions").setContentIntent(Alerts.open(this)).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(Alerts.STATUS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(Alerts.STATUS_ID, n)

        val f = IntentFilter()
        listOf(Intent.ACTION_BATTERY_CHANGED, Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
            Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT, Intent.ACTION_AIRPLANE_MODE_CHANGED,
            AudioManager.RINGER_MODE_CHANGED_ACTION, BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED).forEach(f::addAction)
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        val audio = getSystemService(AudioManager::class.java)
        audio.registerAudioDeviceCallback(audioDevices, handler)
        audio.registerAudioPlaybackCallback(playback, handler)
        if (Build.VERSION.SDK_INT >= 31) audio.addOnModeChangedListener(mainExecutor, audioMode as AudioManager.OnModeChangedListener)
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val store = Store(this)
        val kinds = store.routines.filter { it.enabled }.flatMap { it.conditions }.map { it.kind }.toSet()
        if (!wanted(store)) { stopSelf(); return START_NOT_STICKY }
        val before = watching
        watching = kinds
        limits = limits(store)
        limitCheck = 0
        if (Kind.FACE_DOWN in kinds && Kind.FACE_DOWN !in before) getSystemService(SensorManager::class.java).let { m ->
            m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(gravity, it, SensorManager.SENSOR_DELAY_NORMAL) }
        } else if (Kind.FACE_DOWN !in kinds) { getSystemService(SensorManager::class.java).unregisterListener(gravity); Live.faceDown = null }
        // Asked for again on every start, because permission may have been granted since.
        if (Kind.BT_DEVICE in kinds && Live.devices == null) findDevices()
        if (Kind.PLACE in kinds) followLocation() else { getSystemService(LocationManager::class.java).removeUpdates(locations); Live.location = null; following = false }
        handler.removeCallbacks(appCheck)
        if (Kind.APP in kinds && getSystemService(PowerManager::class.java).isInteractive) handler.post(appCheck)
        return START_STICKY
    }

    private var following = false
    @SuppressLint("MissingPermission")
    private fun followLocation() {
        if (following || !Needs.granted(this, Need.LOCATION)) return
        val m = getSystemService(LocationManager::class.java)
        val providers = m.allProviders.let { all ->
            if (Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in all) listOf(LocationManager.FUSED_PROVIDER)
            else all.filter { it == LocationManager.NETWORK_PROVIDER || it == LocationManager.GPS_PROVIDER }
        }
        for (p in providers) runCatching {
            m.getLastKnownLocation(p)?.takeIf { System.currentTimeMillis() - it.time < 600_000 }?.let(locations::onLocationChanged)
            m.requestLocationUpdates(p, 120_000L, 40f, locations, Looper.getMainLooper())
            following = true
        }
    }

    /** Broadcasts only cover new connections, so ask what is already connected. */
    @SuppressLint("MissingPermission")
    private fun findDevices() {
        if (!Needs.granted(this, Need.BLUETOOTH)) return
        Live.devices = emptySet()
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                runCatching { Live.devices = Live.devices.orEmpty() + proxy.connectedDevices.map { it.address } }
                adapter.closeProfileProxy(profile, proxy)
                changed()
            }
            override fun onServiceDisconnected(profile: Int) = Unit
        }
        for (p in listOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP)) runCatching { adapter.getProfileProxy(this, listener, p) }
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); changed() }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        unregisterReceiver(receiver)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        getSystemService(SensorManager::class.java).unregisterListener(gravity)
        getSystemService(LocationManager::class.java).removeUpdates(locations)
        val audio = getSystemService(AudioManager::class.java)
        audio.unregisterAudioDeviceCallback(audioDevices)
        audio.unregisterAudioPlaybackCallback(playback)
        if (Build.VERSION.SDK_INT >= 31) audio.removeOnModeChangedListener(audioMode as AudioManager.OnModeChangedListener)
        Live.run { wifiName = null; devices = null; faceDown = null; app = null; location = null }
        super.onDestroy()
    }

    companion object {
        @Volatile private var running = false
        private fun wanted(s: Store) = s.automatic && s.routines.any { it.enabled && it.conditions.isNotEmpty() }

        /** Starts, updates or stops watching to match the saved routines. */
        fun sync(c: Context) {
            val i = Intent(c, Monitor::class.java)
            val store = Store(c)
            if (!wanted(store)) { if (running) c.stopService(i); return }
            val kinds = store.routines.filter { it.enabled }.flatMap { it.conditions }.map { it.kind }.toSet()
            val limits = limits(store)
            if (running && kinds == synced && limits == syncedLimits && granted(c) == access) return
            synced = kinds; syncedLimits = limits; access = granted(c)
            // Android can refuse a background start. Time routines still work through alarms until the app is next opened.
            runCatching { if (running) c.startService(i) else c.startForegroundService(i) }.onFailure { Log.w("OneRoutine", "Background start refused", it); synced = null }
        }
        private var synced: Set<Kind>? = null
        private var syncedLimits = emptyList<Limit>()
        private data class Limit(val id: String, val name: String, val apps: Set<String>, val minutes: Int)
        private fun limits(s: Store) = s.routines.filter { it.enabled && it.limit > 0 }.map { r -> Limit(r.id, r.name, r.conditions.map { it.value }.toSet(), r.limit) }
        private var access = emptyList<Boolean>()
        private fun granted(c: Context) = listOf(Need.LOCATION, Need.BLUETOOTH, Need.USAGE).map { Needs.granted(c, it) }
    }
}
