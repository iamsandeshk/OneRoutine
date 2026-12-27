package app.oneroutine.device

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import app.oneroutine.core.Need
import app.oneroutine.core.Routine

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** Checks for special access and opens the right screen to grant it. */
object Needs {
    fun granted(c: Context, n: Need): Boolean = when (n) {
        Need.NOTIFICATIONS -> c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        Need.WRITE_SETTINGS -> Settings.System.canWrite(c)
        Need.DND -> c.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        Need.OVERLAY -> Settings.canDrawOverlays(c)
        Need.LOCATION -> c.has(Manifest.permission.ACCESS_FINE_LOCATION) && c.has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        Need.BLUETOOTH -> Build.VERSION.SDK_INT < 31 || c.has(Manifest.permission.BLUETOOTH_CONNECT)
        Need.USAGE -> c.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
        Need.LISTENER -> c.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(c, NotificationWatcher::class.java))
        Need.CALENDAR -> c.has(Manifest.permission.READ_CALENDAR)
        Need.EXACT_ALARM -> Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        Need.BATTERY -> c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
        Need.SECURE -> c.has(Manifest.permission.WRITE_SECURE_SETTINGS)
    }

    /** Opening apps falls back to a notification, so the overlay permission improves it but is not required. */
    fun missing(c: Context, r: Routine): List<Need> {
        val wanted = r.conditions.mapNotNull { it.kind.need } + (r.actions + r.endActions).mapNotNull { it.act.need } +
            r.conditions.filter { it.kind.input == app.oneroutine.core.Input.TIME }.map { Need.EXACT_ALARM } + listOfNotNull(if (r.limit > 0) Need.OVERLAY else null)
        return wanted.distinct().filterNot { granted(c, it) }
    }

    const val ADB = "adb shell pm grant app.oneroutine android.permission.WRITE_SECURE_SETTINGS"

    @SuppressLint("InlinedApi")
    fun request(a: Activity, n: Need) {
        val app = Uri.parse("package:${a.packageName}")
        when (n) {
            Need.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33 && !a.has(Manifest.permission.POST_NOTIFICATIONS) && !asked(a, n)) ask(a, Manifest.permission.POST_NOTIFICATIONS)
                else open(a, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName))
            Need.WRITE_SETTINGS -> open(a, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, app))
            Need.DND -> open(a, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            Need.OVERLAY -> open(a, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app))
            // Android only offers "all the time" once "while using the app" has been granted.
            Need.LOCATION -> if (!a.has(Manifest.permission.ACCESS_FINE_LOCATION)) runtime(a, n, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                else ask(a, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            Need.BLUETOOTH -> runtime(a, n, Manifest.permission.BLUETOOTH_CONNECT)
            Need.CALENDAR -> runtime(a, n, Manifest.permission.READ_CALENDAR)
            Need.USAGE -> open(a, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Need.LISTENER -> open(a, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            Need.EXACT_ALARM -> open(a, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
            Need.BATTERY -> open(a, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            Need.SECURE -> Unit // Explained in the app: it can only be granted over ADB.
        }
    }

    private fun prefs(a: Activity) = a.getSharedPreferences("asked", Context.MODE_PRIVATE)
    private fun asked(a: Activity, n: Need) = prefs(a).getBoolean(n.name, false).also { prefs(a).edit().putBoolean(n.name, true).apply() }
    private fun ask(a: Activity, vararg p: String) = a.requestPermissions(p, 1)

    /** After a permanent denial Android ignores requests, so send people to the app's settings page instead. */
    private fun runtime(a: Activity, n: Need, vararg p: String) {
        if (asked(a, n) && !a.shouldShowRequestPermissionRationale(p[0])) open(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
        else ask(a, *p)
    }

    private fun open(a: Activity, i: Intent) {
        runCatching { a.startActivity(i) }.onFailure {
            a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
        }
    }
}
