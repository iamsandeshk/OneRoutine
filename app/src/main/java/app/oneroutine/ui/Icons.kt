package app.oneroutine.ui

import app.oneroutine.R

/** Icons that routines, conditions and actions refer to by name. */
val Icons: Map<String, Int> = linkedMapOf(
    "clock" to R.drawable.ic_clock,
    "calendar" to R.drawable.ic_calendar,
    "place" to R.drawable.ic_place,
    "wifi" to R.drawable.ic_wifi,
    "nfc" to R.drawable.ic_nfc,
    "battery" to R.drawable.ic_battery,
    "charge" to R.drawable.ic_charge,
    "bluetooth" to R.drawable.ic_bluetooth,
    "headphones" to R.drawable.ic_headphones,
    "mobile" to R.drawable.ic_mobile,
    "airplane" to R.drawable.ic_airplane,
    "phone" to R.drawable.ic_phone,
    "lock" to R.drawable.ic_lock,
    "moon" to R.drawable.ic_moon,
    "volume" to R.drawable.ic_volume,
    "storage" to R.drawable.ic_storage,
    "power" to R.drawable.ic_power,
    "apps" to R.drawable.ic_apps,
    "bell" to R.drawable.ic_bell,
    "music" to R.drawable.ic_music,
    "call" to R.drawable.ic_call,
    "focus" to R.drawable.ic_focus,
    "dnd" to R.drawable.ic_dnd,
    "brightness" to R.drawable.ic_brightness,
    "rotate" to R.drawable.ic_rotate,
    "bolt" to R.drawable.ic_bolt,
    "link" to R.drawable.ic_link,
    "list" to R.drawable.ic_list,
    "flashlight" to R.drawable.ic_flashlight,
    "briefcase" to R.drawable.ic_briefcase,
    "book" to R.drawable.ic_book,
    "car" to R.drawable.ic_car,
    "exercise" to R.drawable.ic_exercise,
    "home" to R.drawable.ic_home,
    "movie" to R.drawable.ic_movie,
    "camera" to R.drawable.ic_camera,
    "game" to R.drawable.ic_game,
)

fun icon(name: String): Int = Icons[name] ?: R.drawable.ic_bolt
