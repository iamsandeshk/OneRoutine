package app.oneroutine.core

import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID

/** Result of checking a condition. UNKNOWN means the phone could not tell, e.g. a permission is missing. */
enum class Truth { YES, NO, UNKNOWN }

/** How a condition or action is configured in the editor. */
enum class Input {
    NONE, TIME, TIME_RANGE, DAYS, PERCENT, NUMBER, CHOICE, TEXT, OPTIONAL_TEXT, MULTILINE, URL,
    APP, WIFI, BLUETOOTH, PLACE, NFC, SHORTCUT
}

/** Special access that a condition or action depends on. */
enum class Need(val title: String, val why: String) {
    NOTIFICATIONS("Notifications", "Show reminders and tap-to-open prompts"),
    WRITE_SETTINGS("Modify system settings", "Change brightness, screen timeout and auto-rotate"),
    DND("Do Not Disturb access", "Turn Do Not Disturb and silent mode on or off"),
    OVERLAY("Appear on top", "Open apps while OneRoutine is in the background"),
    LOCATION("Location (all the time)", "Detect places and the name of your Wi-Fi network"),
    BLUETOOTH("Nearby devices", "Detect your car, headphones and other Bluetooth devices"),
    USAGE("Usage access", "Detect which app is open"),
    LISTENER("Notification access", "Start routines when a chosen app notifies you"),
    CALENDAR("Calendar", "Detect when a calendar event is in progress"),
    EXACT_ALARM("Alarms & reminders", "Start time routines on the exact minute"),
    BATTERY("Unrestricted battery use", "Keep routines running in the background"),
    SECURE("Advanced settings (ADB)", "Power saving, night light and greyscale. Needs one command from a computer")
}

/**
 * Everything that can appear under "If".
 * [event] conditions are true only at the moment something happens; [moment] covers events and exact times,
 * neither of which has a natural end.
 */
enum class Kind(
    val group: String, val title: String, val icon: String, val input: Input = Input.NONE,
    val default: String = "", val need: Need? = null, val event: Boolean = false, val moment: Boolean = event
) {
    AT("Time", "At a set time", "clock", Input.TIME, "07:00", moment = true),
    WINDOW("Time", "During a time period", "clock", Input.TIME_RANGE, "23:30-07:00"),
    DAYS("Time", "Days of the week", "calendar", Input.DAYS, "1,2,3,4,5"),
    CALENDAR("Time", "During a calendar event", "calendar", Input.OPTIONAL_TEXT, need = Need.CALENDAR),

    PLACE("Place", "At a place", "place", Input.PLACE, need = Need.LOCATION),
    WIFI_NAME("Place", "Connected to a Wi-Fi network", "wifi", Input.WIFI, need = Need.LOCATION),
    NFC("Place", "NFC tag tapped", "nfc", Input.NFC, event = true),

    BATTERY_BELOW("Battery", "Battery below", "battery", Input.PERCENT, "20"),
    BATTERY_ABOVE("Battery", "Battery at or above", "battery", Input.PERCENT, "80"),
    CHARGING("Battery", "Charging", "charge"),
    WIRELESS("Battery", "Charging wirelessly", "charge"),
    POWER_SAVING("Battery", "Power saving is on", "battery"),

    BT_DEVICE("Connections", "Bluetooth device connected", "bluetooth", Input.BLUETOOTH, need = Need.BLUETOOTH),
    BLUETOOTH("Connections", "Bluetooth is on", "bluetooth", need = Need.BLUETOOTH),
    HEADPHONES("Connections", "Headphones connected", "headphones"),
    WIFI("Connections", "Connected to any Wi-Fi", "wifi"),
    MOBILE("Connections", "Using mobile data", "mobile"),
    ONLINE("Connections", "Internet is available", "wifi"),
    ROAMING("Connections", "Roaming", "mobile"),
    AIRPLANE("Connections", "Airplane mode is on", "airplane"),

    SCREEN("Phone", "Screen is on", "phone"),
    UNLOCKED("Phone", "Phone is unlocked", "lock"),
    FACE_DOWN("Phone", "Phone is face down", "phone"),
    DARK("Phone", "Dark mode is on", "moon"),
    SOUND_MODE("Phone", "Sound mode is", "volume", Input.CHOICE, "silent"),
    STORAGE("Phone", "Free storage below (GB)", "storage", Input.NUMBER, "2"),
    BOOT("Phone", "Phone restarted", "power", event = true),

    APP("Apps and calls", "App is open", "apps", Input.APP, need = Need.USAGE),
    NOTIFICATION("Apps and calls", "Notification received from", "bell", Input.APP, need = Need.LISTENER, event = true),
    MEDIA("Apps and calls", "Music or video is playing", "music"),
    CALL("Apps and calls", "Ringing or on a call", "call")
}

/** Everything that can appear under "Then". Actions with a [key] change a setting that can be put back later. */
enum class Act(
    val group: String, val title: String, val icon: String, val input: Input = Input.NONE,
    val default: String = "", val need: Need? = null, val key: String? = null
) {
    DND("Sound", "Do Not Disturb", "dnd", Input.CHOICE, "priority", Need.DND, "dnd"),
    SOUND_MODE("Sound", "Sound mode", "volume", Input.CHOICE, "silent", Need.DND, "sound"),
    MEDIA("Sound", "Media volume", "music", Input.PERCENT, "30", key = "media"),
    RING("Sound", "Ringtone volume", "volume", Input.PERCENT, "50", key = "ring"),
    NOTIFICATION_VOLUME("Sound", "Notification volume", "bell", Input.PERCENT, "50", key = "notification"),
    ALARM("Sound", "Alarm volume", "clock", Input.PERCENT, "70", key = "alarm"),

    BRIGHTNESS("Display", "Brightness", "brightness", Input.PERCENT, "20", Need.WRITE_SETTINGS, "brightness"),
    ADAPTIVE("Display", "Adaptive brightness", "brightness", Input.CHOICE, "on", Need.WRITE_SETTINGS, "adaptive"),
    ROTATE("Display", "Auto-rotate", "rotate", Input.CHOICE, "on", Need.WRITE_SETTINGS, "rotate"),
    TIMEOUT("Display", "Screen timeout (seconds)", "phone", Input.NUMBER, "30", Need.WRITE_SETTINGS, "timeout"),
    AWAKE("Display", "Keep screen on", "phone", need = Need.WRITE_SETTINGS, key = "timeout"),

    OPEN_APP("Apps", "Open an app", "apps", Input.APP, need = Need.OVERLAY),
    SHORTCUT("Apps", "Run an app shortcut", "bolt", Input.SHORTCUT, need = Need.OVERLAY),
    OPEN_URL("Apps", "Open a web page", "link", Input.URL, "https://", Need.OVERLAY),
    NAVIGATE("Apps", "Navigate to a place", "place", Input.TEXT, need = Need.OVERLAY),
    PLAYER("Apps", "Control music", "music", Input.CHOICE, "play"),

    REMIND("Reminders", "Show a reminder", "bell", Input.TEXT, need = Need.NOTIFICATIONS),
    TASKS("Reminders", "Show a task list", "list", Input.MULTILINE, need = Need.NOTIFICATIONS),
    SPEAK("Reminders", "Read a message aloud", "volume", Input.TEXT),
    VIBRATE("Reminders", "Vibrate", "phone"),
    TIMER("Reminders", "Start a timer (minutes)", "clock", Input.NUMBER, "10", Need.OVERLAY),

    FLASHLIGHT("Phone", "Flashlight", "flashlight", Input.CHOICE, "on"),
    INTERNET_PANEL("Phone", "Ask to change Wi-Fi or mobile data", "wifi", need = Need.OVERLAY),
    BLUETOOTH_PANEL("Phone", "Ask to change Bluetooth", "bluetooth", need = Need.OVERLAY),

    POWER_SAVING("Advanced", "Power saving", "battery", Input.CHOICE, "on", Need.SECURE, "power"),
    NIGHT_LIGHT("Advanced", "Night light", "moon", Input.CHOICE, "on", Need.SECURE, "night"),
    GREYSCALE("Advanced", "Greyscale screen", "brightness", Input.CHOICE, "on", Need.SECURE, "grey")
}

/** [label] is what people see when [value] is an address, package name or coordinates. */
data class Condition(val kind: Kind, val value: String = kind.default, val label: String = "", val not: Boolean = false)
data class Action(val act: Act, val value: String = act.default, val label: String = "")

data class Routine(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val icon: String = "bolt",
    val enabled: Boolean = true,
    val matchAll: Boolean = true,
    val conditions: List<Condition> = emptyList(),
    val actions: List<Action> = emptyList(),
    val endActions: List<Action> = emptyList(),
    /** Put changed settings back when the routine ends. */
    val restore: Boolean = true,
    /** Minutes a routine with no natural end stays active. 0 means until stopped by hand. */
    val duration: Int = 60,
    /** Minutes that must pass before the routine may start by itself again. */
    val cooldown: Int = 0,
    val oncePerDay: Boolean = false,
    /** A rule for one or more apps: shown on the Rules tab and active while any of them is open. */
    val rule: Boolean = false,
    /** Minutes a day that a rule's apps may be used in total. 0 means no limit. */
    val limit: Int = 0
) {
    companion object {
        fun rule(name: String = "", icon: String = "apps", apps: List<Pair<String, String>> = emptyList(), actions: List<Action> = emptyList(), limit: Int = 0) =
            Routine(name = name, icon = icon, matchAll = false, conditions = apps.map { (id, label) -> Condition(Kind.APP, id, label) }, actions = actions, rule = true, limit = limit)
    }
}

/** An app coming to the front, or leaving it when [app] is null or [front] is false. */
data class AppEvent(val at: Long, val app: String?, val front: Boolean)

/** Changes that were left without saving. [at] is when they were last edited. */
data class Draft(val routine: Routine, val at: Long) {
    val expires get() = at + LIFETIME
    companion object { const val LIFETIME = 48 * 3_600_000L }
}

data class Place(val lat: Double, val lng: Double, val radius: Int)

/** A snapshot of the phone. Null means the value could not be read. */
data class Reading(
    val at: ZonedDateTime,
    val battery: Int? = null, val charging: Boolean? = null, val wireless: Boolean? = null, val powerSaving: Boolean? = null,
    val wifi: Boolean? = null, val wifiName: String? = null, val mobile: Boolean? = null, val online: Boolean? = null,
    val roaming: Boolean? = null, val airplane: Boolean? = null,
    val bluetooth: Boolean? = null, val devices: Set<String>? = null, val headphones: Boolean? = null,
    val screen: Boolean? = null, val unlocked: Boolean? = null, val faceDown: Boolean? = null, val dark: Boolean? = null,
    val soundMode: String? = null, val freeGb: Long? = null,
    val app: String? = null, val media: Boolean? = null, val call: Boolean? = null,
    val location: Pair<Double, Double>? = null,
    /** Titles of calendar events happening now. */
    val events: List<String>? = null,
    /** When the current set of calendar events next changes, in epoch milliseconds. */
    val nextEventChange: Long? = null
)

data class Claim(val routine: String, val value: Int)

/** Remembers a setting's [original] value while one or more routines hold it. The last claim wins. */
data class Lease(val original: Int, val last: Int, val claims: List<Claim>)

/** An active routine. [until] is 0 while its conditions keep it active. */
data class Frame(val id: String, val started: Long, val until: Long, val manual: Boolean)

data class EngineState(
    val frames: Map<String, Frame> = emptyMap(),
    val truth: Map<String, Truth> = emptyMap(),
    val lastRun: Map<String, Long> = emptyMap(),
    val leases: Map<String, Lease> = emptyMap()
)

val MOMENT_WINDOW: Long = 10
internal fun parseTime(s: String): LocalTime? = runCatching { LocalTime.parse(s.trim()) }.getOrNull()
