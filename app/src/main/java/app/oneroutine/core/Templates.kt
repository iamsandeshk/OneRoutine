package app.oneroutine.core

/** Starting points shown on the Discover tab. Blank values are filled in by the person using the app. */
val Templates: List<Pair<String, List<Routine>>> = listOf(
    "Popular" to listOf(
        Routine(name = "Sleep routine", icon = "moon", conditions = listOf(Condition(Kind.WINDOW, "23:30-07:00")),
            actions = listOf(Action(Act.DND), Action(Act.BRIGHTNESS, "10"))),
        Routine(name = "Office routine", icon = "briefcase", conditions = listOf(Condition(Kind.WIFI_NAME)),
            actions = listOf(Action(Act.SOUND_MODE, "silent"), Action(Act.TASKS, "Check email\nPlan the day"))),
        Routine(name = "Low battery", icon = "battery", conditions = listOf(Condition(Kind.BATTERY_BELOW, "20"), Condition(Kind.CHARGING, not = true)),
            actions = listOf(Action(Act.REMIND, "Battery is low. Time to charge."), Action(Act.BRIGHTNESS, "15"))),
        Routine(name = "Driving routine", icon = "car", conditions = listOf(Condition(Kind.BT_DEVICE)),
            actions = listOf(Action(Act.OPEN_APP, "com.google.android.apps.maps", "Maps"), Action(Act.PLAYER, "play")))
    ),
    "Rules for apps" to listOf(
        Routine.rule("YouTube", "movie", listOf("com.google.android.youtube" to "YouTube"), listOf(Action(Act.BRIGHTNESS, "80"), Action(Act.ROTATE, "on"))),
        Routine.rule("Instagram", "camera", listOf("com.instagram.android" to "Instagram"), listOf(Action(Act.MEDIA, "20")), limit = 15),
        Routine.rule("Reading apps", "book", actions = listOf(Action(Act.BRIGHTNESS, "25"), Action(Act.DND))),
        Routine.rule("Games", "game", actions = listOf(Action(Act.BRIGHTNESS, "90"), Action(Act.DND))),
        Routine.rule("Google Maps", "place", listOf("com.google.android.apps.maps" to "Google Maps"), listOf(Action(Act.BRIGHTNESS, "100"), Action(Act.AWAKE)))
    ),
    "Every day" to listOf(
        Routine(name = "Good morning", icon = "brightness", conditions = listOf(Condition(Kind.AT, "07:00"), Condition(Kind.DAYS)), restore = false,
            actions = listOf(Action(Act.SOUND_MODE, "sound"), Action(Act.SPEAK, "Good morning. It is {time} and your battery is at {battery} percent."))),
        Routine(name = "Welcome home", icon = "home", conditions = listOf(Condition(Kind.PLACE)),
            actions = listOf(Action(Act.SOUND_MODE, "sound"), Action(Act.RING, "80"))),
        Routine(name = "Ready to unplug", icon = "charge", conditions = listOf(Condition(Kind.BATTERY_ABOVE, "80"), Condition(Kind.CHARGING)), cooldown = 60,
            actions = listOf(Action(Act.REMIND, "Charged enough. You can unplug now."))),
        Routine(name = "Bedside tag", icon = "nfc", conditions = listOf(Condition(Kind.NFC)), duration = 480,
            actions = listOf(Action(Act.DND, "alarms"), Action(Act.FLASHLIGHT, "off")))
    ),
    "Work and study" to listOf(
        Routine(name = "Quiet in meetings", icon = "calendar", conditions = listOf(Condition(Kind.CALENDAR)),
            actions = listOf(Action(Act.SOUND_MODE, "vibrate"))),
        Routine(name = "Flip to focus", icon = "focus", conditions = listOf(Condition(Kind.FACE_DOWN)), actions = listOf(Action(Act.DND))),
        Routine(name = "Class time", icon = "book", conditions = listOf(Condition(Kind.WINDOW, "09:00-15:00"), Condition(Kind.DAYS)),
            actions = listOf(Action(Act.SOUND_MODE, "silent"))),
        Routine(name = "Study tag", icon = "book", conditions = listOf(Condition(Kind.NFC)),
            actions = listOf(Action(Act.DND), Action(Act.TIMER, "25")))
    ),
    "Entertainment and travel" to listOf(
        Routine(name = "Headphones in", icon = "headphones", conditions = listOf(Condition(Kind.HEADPHONES)),
            actions = listOf(Action(Act.MEDIA, "40"), Action(Act.PLAYER, "play"))),
        Routine(name = "Quiet calls", icon = "call", conditions = listOf(Condition(Kind.CALL), Condition(Kind.MEDIA, not = true)),
            actions = listOf(Action(Act.MEDIA, "10"))),
        Routine(name = "Landed abroad", icon = "airplane", conditions = listOf(Condition(Kind.ROAMING)), oncePerDay = true,
            actions = listOf(Action(Act.REMIND, "You're roaming. Check your data settings."), Action(Act.INTERNET_PANEL))),
        Routine(name = "Low storage", icon = "storage", conditions = listOf(Condition(Kind.STORAGE, "2")), oncePerDay = true,
            actions = listOf(Action(Act.REMIND, "Your phone is almost full.")))
    )
)
