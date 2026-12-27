package app.oneroutine.device

import android.app.KeyguardManager
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.*
import android.provider.CalendarContract
import android.provider.Settings
import app.oneroutine.core.*
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** Reads and changes the real phone. */
class Device(private val c: Context, private val store: Store) : Phone {
    private val audio = c.getSystemService(AudioManager::class.java)
    private val notifications = c.getSystemService(NotificationManager::class.java)
    private val cr = c.contentResolver

    /** Reads cheap values always, and values that cost battery or need permission only when a routine uses them. */
    override fun read(kinds: Set<Kind>): Reading {
        val battery = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 }
        val power = c.getSystemService(PowerManager::class.java)
        val net = c.getSystemService(ConnectivityManager::class.java)
        val caps = net.getNetworkCapabilities(net.activeNetwork)
        fun over(t: Int) = caps?.hasTransport(t) ?: false
        val wifi = over(NetworkCapabilities.TRANSPORT_WIFI)
        val now = ZonedDateTime.now()
        val calendar = if (Kind.CALENDAR in kinds && Needs.granted(c, Need.CALENDAR)) runCatching { calendar(now.toInstant().toEpochMilli()) }.getOrNull() else null
        return Reading(
            at = now,
            battery = if (level >= 0 && scale > 0) 100 * level / scale else null,
            charging = plugged?.let { it != 0 }, wireless = plugged?.let { it == BatteryManager.BATTERY_PLUGGED_WIRELESS },
            powerSaving = power.isPowerSaveMode,
            wifi = wifi, wifiName = if (wifi) Live.wifiName else null,
            mobile = over(NetworkCapabilities.TRANSPORT_CELLULAR),
            online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false,
            roaming = caps != null && over(NetworkCapabilities.TRANSPORT_CELLULAR) && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING),
            airplane = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1,
            bluetooth = if (Needs.granted(c, Need.BLUETOOTH)) c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled else null,
            devices = Live.devices, headphones = headphones(),
            screen = power.isInteractive, unlocked = !c.getSystemService(KeyguardManager::class.java).isDeviceLocked,
            faceDown = Live.faceDown,
            dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
            soundMode = when (audio.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "sound" },
            freeGb = StatFs(c.filesDir.path).availableBytes / 1_000_000_000L,
            app = Live.app, media = audio.isMusicActive,
            call = audio.mode in listOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION),
            location = Live.location, events = calendar?.first, nextEventChange = calendar?.second
        )
    }

    private fun headphones(): Boolean {
        val types = mutableSetOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        if (Build.VERSION.SDK_INT >= 31) types += AudioDeviceInfo.TYPE_BLE_HEADSET
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    }

    /** Titles of events happening now, and when that next changes within a day. All-day events are ignored. */
    private fun calendar(now: Long): Pair<List<String>, Long?> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath("$now").appendPath("${now + 86_400_000}").build()
        val titles = mutableListOf<String>()
        var next: Long? = null
        val columns = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END)
        cr.query(uri, columns, "${CalendarContract.Instances.ALL_DAY}=0", null, null)?.use {
            while (it.moveToNext()) {
                val begin = it.getLong(1); val end = it.getLong(2)
                if (now in begin until end) titles += it.getString(0).orEmpty()
                for (t in listOf(begin, end)) if (t > now) next = minOf(next ?: t, t)
            }
        }
        return titles to next
    }

    override fun blocked(act: Act): String? {
        val need = act.need
        // Without the overlay permission these still work through a notification that can be tapped.
        if (need == Need.OVERLAY) return if (Needs.granted(c, need) || Needs.granted(c, Need.NOTIFICATIONS)) null else "Allow \"${need.title}\" or notifications first"
        if (need != null && !Needs.granted(c, need)) return "Allow \"${need.title}\" first"
        if (act == Act.FLASHLIGHT && !c.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) return "This phone has no flashlight"
        if (act.key in listOf("media", "ring", "alarm", "notification") && audio.isVolumeFixed) return "This device has a fixed volume"
        return null
    }

    private fun stream(key: String) = when (key) {
        "media" -> AudioManager.STREAM_MUSIC
        "ring" -> AudioManager.STREAM_RING
        "notification" -> AudioManager.STREAM_NOTIFICATION
        else -> AudioManager.STREAM_ALARM
    }

    override fun target(a: Action): Int {
        val key = a.act.key!!
        return when (a.act) {
            Act.DND -> when (a.value) {
                "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
                "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                "none" -> NotificationManager.INTERRUPTION_FILTER_NONE
                else -> NotificationManager.INTERRUPTION_FILTER_ALL
            }
            Act.SOUND_MODE -> when (a.value) { "silent" -> AudioManager.RINGER_MODE_SILENT; "vibrate" -> AudioManager.RINGER_MODE_VIBRATE; else -> AudioManager.RINGER_MODE_NORMAL }
            Act.BRIGHTNESS -> (a.value.toInt() * 2.55f).roundToInt().coerceIn(1, 255)
            Act.TIMEOUT -> a.value.toInt() * 1000
            Act.AWAKE -> 86_400_000 // Android has no "never", so a day stands in for it.
            Act.MEDIA, Act.RING, Act.ALARM, Act.NOTIFICATION_VOLUME -> {
                val min = audio.getStreamMinVolume(stream(key)); val max = audio.getStreamMaxVolume(stream(key))
                (min + (max - min) * a.value.toInt() / 100f).roundToInt()
            }
            else -> if (a.value == "on") 1 else 0
        }
    }

    private val adaptive get() = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    override fun get(key: String): Int? = runCatching {
        when (key) {
            "dnd" -> notifications.currentInterruptionFilter.takeIf { it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN }
            "sound" -> audio.ringerMode
            // Adaptive brightness moves the level by itself, so "adaptive" is remembered in place of a level.
            "brightness" -> if (adaptive) ADAPTIVE else Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS)
            "adaptive" -> if (adaptive) 1 else 0
            "rotate" -> Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION)
            "timeout" -> Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT)
            "power" -> Settings.Global.getInt(cr, "low_power", 0)
            "night" -> Settings.Secure.getInt(cr, "night_display_activated", 0)
            "grey" -> if (Settings.Secure.getInt(cr, "accessibility_display_daltonizer_enabled", 0) == 1 && Settings.Secure.getInt(cr, "accessibility_display_daltonizer", -1) == 0) 1 else 0
            else -> audio.getStreamVolume(stream(key))
        }
    }.getOrNull()

    private fun setAdaptive(on: Boolean) = Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
        if (on) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)

    override fun set(key: String, value: Int): Boolean = runCatching {
        when (key) {
            "dnd" -> notifications.setInterruptionFilter(value)
            "sound" -> audio.ringerMode = value
            "brightness" -> if (value == ADAPTIVE) setAdaptive(true) else { setAdaptive(false); Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value) }
            "adaptive" -> setAdaptive(value == 1)
            "rotate" -> Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, value)
            "timeout" -> Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, value)
            "power" -> Settings.Global.putInt(cr, "low_power", value)
            "night" -> Settings.Secure.putInt(cr, "night_display_activated", value)
            "grey" -> { Settings.Secure.putInt(cr, "accessibility_display_daltonizer", if (value == 1) 0 else -1); Settings.Secure.putInt(cr, "accessibility_display_daltonizer_enabled", value) }
            else -> audio.setStreamVolume(stream(key), value, 0)
        }
        // Do Not Disturb and sound mode settle a moment after the call returns.
        repeat(8) { if (get(key) == value) return true; SystemClock.sleep(60) }
        get(key) == value
    }.getOrDefault(false)

    override fun perform(a: Action, routine: String, r: Reading): Outcome {
        val text = Rules.expand(a.value, routine, r)
        return when (a.act) {
            Act.REMIND -> Alerts.remind(c, routine, text)
            Act.TASKS -> Alerts.remind(c, routine, text.lines().filter { it.isNotBlank() }.joinToString("\n") { "• ${it.trim()}" })
            Act.SPEAK -> { Speaker.say(c, text); Outcome(true, "") }
            Act.VIBRATE -> { c.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 150, 250), -1)); Outcome(true, "") }
            Act.FLASHLIGHT -> flashlight(a.value == "on")
            Act.PLAYER -> { mediaKey(a.value); Outcome(true, "") }
            else -> {
                val intent = Launch.intent(c, a) ?: return Outcome(false, "Not available on this phone")
                Alerts.launch(c, routine, Rules.describe(a), intent)
            }
        }
    }

    private fun mediaKey(name: String) {
        val code = when (name) {
            "play" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            else -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(android.view.KeyEvent(action, code))
    }

    private fun flashlight(on: Boolean): Outcome {
        val cameras = c.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.filter { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            .minByOrNull { if (cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) 0 else 1 }
            ?: return Outcome(false, "This phone has no flashlight")
        cameras.setTorchMode(id, on)
        return Outcome(true, "")
    }

    private companion object { const val ADAPTIVE = -1 }
}
