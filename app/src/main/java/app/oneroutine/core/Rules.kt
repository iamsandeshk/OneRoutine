package app.oneroutine.core

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Something that happened at an instant, such as an NFC tag being tapped. */
data class Happening(val kind: Kind, val value: String = "")

object Rules {
    const val MAX_ITEMS = 20

    fun range(s: String): Pair<LocalTime, LocalTime>? {
        val parts = s.split('-')
        if (parts.size != 2) return null
        return (parseTime(parts[0]) ?: return null) to (parseTime(parts[1]) ?: return null)
    }

    fun days(s: String): Set<Int>? {
        val days = s.split(',').map { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 } ?: return null }
        return days.toSet().ifEmpty { null }
    }

    fun place(s: String): Place? {
        val p = s.split(',')
        if (p.size != 3) return null
        val lat = p[0].trim().toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
        val lng = p[1].trim().toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
        val radius = p[2].trim().toIntOrNull()?.takeIf { it in 50..5000 } ?: return null
        return Place(lat, lng, radius)
    }

    fun metres(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * 6_371_000 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun Boolean?.truth() = when (this) { true -> Truth.YES; false -> Truth.NO; null -> Truth.UNKNOWN }

    /**
     * Checks one condition. With [lastingOnly] exact times count as false, which answers
     * "is there anything that keeps this routine active, or did it just start at a moment?"
     */
    fun check(c: Condition, r: Reading, event: Happening? = null, lastingOnly: Boolean = false): Truth {
        if (c.kind.event) return (event?.kind == c.kind && (c.kind.input == Input.NONE || event.value == c.value)).truth()
        if (c.kind.moment && lastingOnly) return Truth.NO
        val n = c.value.toIntOrNull()
        val now = r.at.toLocalTime()
        val result = when (c.kind) {
            Kind.AT -> parseTime(c.value)?.let {
                Math.floorMod(now.toSecondOfDay() - it.toSecondOfDay(), 86_400) < MOMENT_WINDOW * 60
            }
            Kind.WINDOW -> range(c.value)?.let { (a, b) ->
                if (a == b) true else if (a < b) now >= a && now < b else now >= a || now < b
            }
            Kind.DAYS -> days(c.value)?.contains(r.at.dayOfWeek.value)
            Kind.CALENDAR -> r.events?.any { it.contains(c.value, ignoreCase = true) }
            Kind.PLACE -> r.location?.let { (lat, lng) -> place(c.value)?.let { metres(lat, lng, it.lat, it.lng) <= it.radius } }
            Kind.WIFI_NAME -> if (r.wifi == false) false else r.wifiName?.let { it == c.value }
            Kind.BATTERY_BELOW -> if (n == null) null else r.battery?.let { it < n }
            Kind.BATTERY_ABOVE -> if (n == null) null else r.battery?.let { it >= n }
            Kind.CHARGING -> r.charging
            Kind.WIRELESS -> r.wireless
            Kind.POWER_SAVING -> r.powerSaving
            Kind.BT_DEVICE -> r.devices?.contains(c.value)
            Kind.BLUETOOTH -> r.bluetooth
            Kind.HEADPHONES -> r.headphones
            Kind.WIFI -> r.wifi
            Kind.MOBILE -> r.mobile
            Kind.ONLINE -> r.online
            Kind.ROAMING -> r.roaming
            Kind.AIRPLANE -> r.airplane
            Kind.SCREEN -> r.screen
            Kind.UNLOCKED -> r.unlocked
            Kind.FACE_DOWN -> r.faceDown
            Kind.DARK -> r.dark
            Kind.SOUND_MODE -> r.soundMode?.let { it == c.value }
            Kind.STORAGE -> if (n == null) null else r.freeGb?.let { it < n }
            Kind.APP -> r.app?.let { it == c.value }
            Kind.MEDIA -> r.media
            Kind.CALL -> r.call
            Kind.NFC, Kind.BOOT, Kind.NOTIFICATION -> null
        }.truth()
        return if (!c.not) result else when (result) { Truth.YES -> Truth.NO; Truth.NO -> Truth.YES; else -> Truth.UNKNOWN }
    }

    /** A routine with no conditions only ever starts by hand. */
    fun check(routine: Routine, r: Reading, event: Happening? = null, lastingOnly: Boolean = false): Truth {
        if (routine.conditions.isEmpty()) return Truth.NO
        val results = routine.conditions.map { check(it, r, event, lastingOnly) }
        val decisive = if (routine.matchAll) Truth.NO else Truth.YES
        return when {
            decisive in results -> decisive
            Truth.UNKNOWN in results -> Truth.UNKNOWN
            else -> if (routine.matchAll) Truth.YES else Truth.NO
        }
    }

    /** True when the routine can start at a moment rather than stay active while conditions hold. */
    fun hasMoment(r: Routine) = r.conditions.isEmpty() || r.conditions.any { it.kind.moment }

    /** Next instant at which a time based condition may change its answer. */
    fun nextWake(routines: List<Routine>, now: ZonedDateTime): Long? {
        val times = routines.filter { it.enabled }.flatMap { it.conditions }.flatMap { c ->
            when (c.kind) {
                Kind.AT -> parseTime(c.value)?.let { listOf(it, it.plusMinutes(MOMENT_WINDOW)) }.orEmpty()
                Kind.WINDOW -> range(c.value)?.toList().orEmpty()
                Kind.DAYS -> listOf(LocalTime.MIDNIGHT)
                else -> emptyList()
            }
        }.distinct()
        // atZone moves a time that daylight saving skips forward to the first valid one.
        return (0L..1L).flatMap { d -> times.map { now.toLocalDate().plusDays(d).atTime(it).atZone(now.zone) } }
            .filter { it.isAfter(now) }.minOfOrNull { it.toInstant().toEpochMilli() }
    }

    fun choices(kind: Kind) = if (kind == Kind.SOUND_MODE) SOUND_MODES else emptyMap()
    fun choices(act: Act): Map<String, String> = when (act) {
        Act.DND -> linkedMapOf("priority" to "Priority only", "alarms" to "Alarms only", "none" to "Total silence", "off" to "Off")
        Act.SOUND_MODE -> SOUND_MODES
        Act.PLAYER -> linkedMapOf("play" to "Play", "pause" to "Pause", "next" to "Next track", "previous" to "Previous track")
        else -> if (act.input == Input.CHOICE) ON_OFF else emptyMap()
    }
    private val ON_OFF = linkedMapOf("on" to "On", "off" to "Off")
    private val SOUND_MODES = linkedMapOf("sound" to "Sound", "vibrate" to "Vibrate", "silent" to "Silent")

    private val APP_ID = Regex("[A-Za-z]\\w*(\\.[A-Za-z]\\w*)+")
    private val BT_ADDRESS = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

    private fun valid(input: Input, value: String, choices: Map<String, String>): Boolean {
        val n = value.toIntOrNull()
        return when (input) {
            Input.NONE -> true
            Input.TIME -> parseTime(value) != null
            Input.TIME_RANGE -> range(value)?.let { it.first != it.second } ?: false
            Input.DAYS -> days(value) != null
            Input.PERCENT -> n != null && n in 0..100
            Input.NUMBER -> n != null && n in 1..1440
            Input.CHOICE -> value in choices
            Input.TEXT, Input.WIFI, Input.NFC, Input.SHORTCUT -> value.isNotBlank() && value.length <= 4000
            Input.OPTIONAL_TEXT -> value.length <= 200
            Input.MULTILINE -> value.isNotBlank() && value.length <= 2000
            Input.URL -> Regex("https?://\\S+\\.\\S+").matches(value) && value.length <= 2000
            Input.APP -> APP_ID.matches(value)
            Input.BLUETOOTH -> BT_ADDRESS.matches(value)
            Input.PLACE -> place(value) != null
        }
    }

    fun valid(c: Condition) = valid(c.kind.input, c.value, choices(c.kind)) && !(c.not && c.kind.moment)
    fun valid(a: Action) = valid(a.act.input, a.value, choices(a.act)) &&
        (a.act != Act.TIMEOUT || a.value.toInt() in 15..1440)

    /** Returns what to fix, or null when the routine can be saved. */
    fun problem(r: Routine): String? = when {
        r.name.isBlank() -> "Give your routine a name"
        r.name.length > 60 -> "Use a shorter name"
        else -> contentProblem(r)
    }

    /** Like [problem], for a routine that may not have its name yet. */
    fun contentProblem(r: Routine): String? = when {
        r.rule && r.conditions.isEmpty() -> "Choose an app"
        r.rule && (r.matchAll || r.conditions.any { it.kind != Kind.APP || it.not }) -> "A rule can only be about apps"
        r.limit !in 0..1440 || (r.limit > 0 && !r.rule) -> "Choose a time of 24 hours or less"
        r.actions.isEmpty() && r.limit == 0 -> "Add something for this routine to do"
        maxOf(r.conditions.size, r.actions.size, r.endActions.size) > MAX_ITEMS -> "Use $MAX_ITEMS items or fewer in each section"
        r.duration !in 0..1440 || r.cooldown !in 0..1440 -> "Choose a time of 24 hours or less"
        else -> r.conditions.firstOrNull { !valid(it) }?.let { "Finish setting up \"${it.kind.title}\"" }
            ?: (r.actions + r.endActions).firstOrNull { !valid(it) }?.let { "Finish setting up \"${it.act.title}\"" }
    }

    fun clock(t: LocalTime): String = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

    private fun dayNames(s: String): String = when (val d = days(s)) {
        null -> "Tap to choose days"
        (1..7).toSet() -> "Every day"
        (1..5).toSet() -> "Weekdays"
        setOf(6, 7) -> "Weekends"
        else -> d.sorted().joinToString { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
    }

    fun describe(c: Condition): String {
        val shown = c.label.ifBlank { c.value }
        val text = when {
            !valid(c) -> "${c.kind.title}: tap to set up"
            c.kind == Kind.AT -> "At ${clock(parseTime(c.value)!!)}"
            c.kind == Kind.WINDOW -> range(c.value)!!.let { (a, b) -> "${clock(a)} to ${clock(b)}" }
            c.kind == Kind.DAYS -> dayNames(c.value)
            c.kind == Kind.CALENDAR -> if (c.value.isBlank()) "During any calendar event" else "During \"${c.value}\" events"
            c.kind == Kind.PLACE -> "At $shown"
            c.kind == Kind.WIFI_NAME -> "Connected to $shown"
            c.kind == Kind.BT_DEVICE -> "$shown connected"
            c.kind == Kind.NFC -> "Tap ${shown.ifBlank { "NFC tag" }}"
            c.kind == Kind.BATTERY_BELOW || c.kind == Kind.BATTERY_ABOVE -> "${c.kind.title} ${c.value}%"
            c.kind == Kind.STORAGE -> "Free storage below ${c.value} GB"
            c.kind == Kind.SOUND_MODE -> "Sound mode is ${choices(c.kind)[c.value]}"
            c.kind == Kind.APP -> "$shown is open"
            c.kind == Kind.NOTIFICATION -> "Notification from $shown"
            else -> c.kind.title
        }
        return if (c.not) negate(c, text) else text
    }

    /** Words an inverted condition the way a person would say it. */
    private fun negate(c: Condition, text: String): String = when {
        !valid(c) -> "Not: $text"
        c.kind == Kind.WINDOW || c.kind == Kind.DAYS -> "Except $text"
        c.kind == Kind.HEADPHONES || c.kind == Kind.BT_DEVICE -> text.removeSuffix("connected") + "not connected"
        c.kind == Kind.CALL -> "Not ringing or on a call"
        c.kind == Kind.STORAGE || c.kind == Kind.BATTERY_BELOW -> text.replaceFirst("below", "not below")
        c.kind == Kind.BATTERY_ABOVE -> "Battery below ${c.value}%"
        c.kind in setOf(Kind.CALENDAR, Kind.PLACE, Kind.WIFI_NAME, Kind.WIFI, Kind.MOBILE, Kind.CHARGING, Kind.WIRELESS, Kind.ROAMING) ->
            "Not " + text.replaceFirstChar { it.lowercase() }
        // "Screen is on", "Maps is open": the last "is" belongs to us, earlier ones may be part of a name.
        " is " in text -> text.substringBeforeLast(" is ") + " is not " + text.substringAfterLast(" is ")
        else -> "Not: $text"
    }

    fun describe(a: Action): String {
        val shown = a.label.ifBlank { a.value }
        return when {
            !valid(a) -> "${a.act.title}: tap to set up"
            a.act == Act.TIMEOUT -> "Screen timeout ${a.value} s"
            a.act == Act.TIMER -> "Start a ${a.value} min timer"
            a.act == Act.OPEN_APP -> "Open $shown"
            a.act == Act.SHORTCUT -> "Run $shown"
            a.act == Act.NAVIGATE -> "Navigate to $shown"
            a.act == Act.REMIND -> "Remind: $shown"
            a.act == Act.PLAYER -> "Music: ${choices(a.act)[a.value]}"
            a.act.input == Input.CHOICE -> "${a.act.title}: ${choices(a.act)[a.value]}"
            a.act.input == Input.PERCENT -> "${a.act.title} ${a.value}%"
            else -> a.act.title
        }
    }

    /** A name to start from: a rule's apps, or what starts a routine. */
    fun suggestName(r: Routine): String {
        if (!r.rule) return if (r.conditions.isEmpty()) "My routine" else summary(r).take(60).trim()
        val apps = r.conditions.map { it.label.ifBlank { it.value } }
        return (if (apps.size > 2) "${apps[0]} and ${apps.size - 1} more" else apps.joinToString(" and ")).take(60)
    }

    fun minutes(n: Int) = if (n % 60 == 0) "${n / 60} hour${if (n == 60) "" else "s"}" else "$n minute${if (n == 1) "" else "s"}"

    /** Everything a routine or rule does, on one line. */
    fun effects(r: Routine) = (r.actions.map { describe(it) } + listOfNotNull(if (r.limit > 0) "${minutes(r.limit)} a day" else null)).joinToString(" · ")

    /** How long [apps] were in front between [from] and [now], in milliseconds. [events] must be in time order. */
    fun usage(events: List<AppEvent>, apps: Set<String>, from: Long, now: Long): Long {
        var total = 0L
        var since: Long? = null
        var seen = false
        for (e in events) {
            val ours = e.app in apps
            // Closing without having been opened means it was already open at the start.
            if (!seen && ours && !e.front) since = from
            if (ours) seen = true
            if (since != null && (e.front || ours || e.app == null)) { total += e.at - since; since = null }
            if (ours && e.front) since = e.at
        }
        return total + (since?.let { now - it } ?: 0)
    }

    fun summary(r: Routine) = if (r.conditions.isEmpty()) (if (r.rule) "Choose apps" else "Start by hand")
        else r.conditions.joinToString(if (r.matchAll) " · " else " or ") { describe(it) }

    fun expand(text: String, name: String, r: Reading) = text
        .replace("{battery}", r.battery?.toString() ?: "?").replace("{time}", clock(r.at.toLocalTime()))
        .replace("{date}", r.at.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
        .replace("{routine}", name)
}
