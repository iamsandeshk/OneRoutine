package app.oneroutine

import app.oneroutine.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class CoreTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(h: Int, m: Int, day: Int = 5) = ZonedDateTime.of(2026, 1, day, h, m, 0, 0, zone) // Jan 5 2026 is a Monday

    private class Memory : Repo {
        override var routines = emptyList<Routine>()
        override var state = EngineState()
            set(v) { field = Codec.state(Codec.encode(v)) } // every save survives a round trip
        override var automatic = true
    }

    private class Fake(var reading: Reading) : Phone {
        val settings = linkedMapOf("dnd" to 1, "brightness" to 200, "media" to 10, "sound" to 2, "ring" to 7)
        val performed = mutableListOf<Act>()
        var refuse = false
        override fun read(kinds: Set<Kind>) = reading
        override fun blocked(act: Act): String? = null
        override fun target(a: Action) = a.value.toIntOrNull() ?: if (a.value == "silent") 0 else 2
        override fun get(key: String) = settings[key]
        override fun set(key: String, value: Int): Boolean { if (refuse) return false; settings[key] = value; return true }
        override fun perform(a: Action, routine: String, r: Reading): Outcome { performed += a.act; return Outcome(true, "") }
    }

    private val db = Memory()
    private val phone = Fake(Reading(at(12, 0), battery = 50, charging = false))
    private fun send(s: Signal = Signal.Update) = Engine(db, phone).handle(s)
    private fun routine(vararg c: Condition, actions: List<Action> = listOf(Action(Act.BRIGHTNESS, "20"))) =
        Routine(name = "R", conditions = c.toList(), actions = actions).also { db.routines = db.routines + it }

    @Test fun windowCrossesMidnight() {
        val c = Condition(Kind.WINDOW, "23:30-07:00")
        assertEquals(Truth.YES, Rules.check(c, Reading(at(23, 30))))
        assertEquals(Truth.YES, Rules.check(c, Reading(at(6, 59))))
        assertEquals(Truth.NO, Rules.check(c, Reading(at(7, 0))))
    }

    @Test fun exactTimeWrapsMidnight() {
        assertEquals(Truth.YES, Rules.check(Condition(Kind.AT, "23:55"), Reading(at(0, 2))))
        assertEquals(Truth.NO, Rules.check(Condition(Kind.AT, "23:55"), Reading(at(0, 6))))
    }

    @Test fun missingDataIsUnknownNotFalse() {
        assertEquals(Truth.UNKNOWN, Rules.check(Condition(Kind.WIFI_NAME, "Office", not = true), Reading(at(1, 0), wifi = true)))
        val r = Routine(conditions = listOf(Condition(Kind.BLUETOOTH), Condition(Kind.CHARGING)))
        assertEquals(Truth.NO, Rules.check(r, Reading(at(1, 0), charging = false)))
        assertEquals(Truth.YES, Rules.check(r.copy(matchAll = false), Reading(at(1, 0), charging = true)))
    }

    @Test fun placeUsesDistance() {
        val c = Condition(Kind.PLACE, "52.5200,13.4050,200")
        assertEquals(Truth.YES, Rules.check(c, Reading(at(1, 0), location = 52.5210 to 13.4050)))
        assertEquals(Truth.NO, Rules.check(c, Reading(at(1, 0), location = 52.5230 to 13.4050)))
    }

    @Test fun startsOnceAndRestores() {
        routine(Condition(Kind.BATTERY_BELOW, "20"), actions = listOf(Action(Act.BRIGHTNESS, "20"), Action(Act.REMIND, "x")))
        send(); assertEquals(200, phone.settings["brightness"])
        phone.reading = phone.reading.copy(battery = 15)
        send(); send()
        assertEquals(20, phone.settings["brightness"]); assertEquals(1, phone.performed.size)
        phone.reading = phone.reading.copy(battery = null)
        send(); assertEquals("unknown keeps it active", 20, phone.settings["brightness"])
        phone.reading = phone.reading.copy(battery = 60)
        send(); assertEquals(200, phone.settings["brightness"]); assertTrue(db.state.leases.isEmpty())
    }

    @Test fun keepsManualChange() {
        routine(Condition(Kind.CHARGING)); phone.reading = phone.reading.copy(charging = true); send()
        phone.settings["brightness"] = 77
        phone.reading = phone.reading.copy(charging = false); send()
        assertEquals(77, phone.settings["brightness"])
    }

    @Test fun overlappingRoutinesHandOver() {
        routine(Condition(Kind.CHARGING)); routine(Condition(Kind.WIFI), actions = listOf(Action(Act.BRIGHTNESS, "90")))
        phone.reading = phone.reading.copy(charging = true, wifi = false); send(); assertEquals(20, phone.settings["brightness"])
        phone.reading = phone.reading.copy(wifi = true); send(); assertEquals(90, phone.settings["brightness"])
        phone.reading = phone.reading.copy(charging = false); send(); assertEquals(90, phone.settings["brightness"])
        phone.reading = phone.reading.copy(wifi = false); send(); assertEquals(200, phone.settings["brightness"])
    }

    @Test fun failedRestoreIsRetried() {
        routine(Condition(Kind.CHARGING)); phone.reading = phone.reading.copy(charging = true); send()
        phone.refuse = true; phone.reading = phone.reading.copy(charging = false); send()
        assertEquals(20, phone.settings["brightness"])
        phone.refuse = false; send(); assertEquals(200, phone.settings["brightness"]); assertTrue(db.state.leases.isEmpty())
    }

    @Test fun nfcRunsForDurationAndCanRepeat() {
        val r = routine(Condition(Kind.NFC, "tag"))
        send(Signal.Event(Happening(Kind.NFC, "other"))); assertTrue(db.state.frames.isEmpty())
        send(Signal.Event(Happening(Kind.NFC, "tag"))); assertTrue(r.id in db.state.frames)
        send(); assertTrue("event routines do not end because the event is over", r.id in db.state.frames)
        phone.reading = phone.reading.copy(at = at(13, 0)); send(); assertEquals(200, phone.settings["brightness"])
        send(Signal.Event(Happening(Kind.NFC, "tag"))); assertEquals(20, phone.settings["brightness"])
    }

    @Test fun exactTimeRunsEveryDay() {
        val r = routine(Condition(Kind.AT, "07:00"), actions = listOf(Action(Act.VIBRATE)))
        for ((h, m, d) in listOf(Triple(7, 0, 5), Triple(7, 5, 5), Triple(7, 10, 5), Triple(7, 1, 6))) { phone.reading = Reading(at(h, m, d)); send() }
        assertEquals(2, phone.performed.size); assertFalse(r.id in db.state.frames)
    }

    @Test fun wakeTimes() {
        val r = Routine(conditions = listOf(Condition(Kind.AT, "07:00"), Condition(Kind.DAYS)))
        assertEquals(at(7, 0).toInstant().toEpochMilli(), Rules.nextWake(listOf(r), at(6, 0)))
        assertEquals(at(7, 10).toInstant().toEpochMilli(), Rules.nextWake(listOf(r), at(7, 0)))
        assertEquals(at(0, 0, 6).toInstant().toEpochMilli(), Rules.nextWake(listOf(r), at(8, 0)))
        assertNull(Rules.nextWake(listOf(r.copy(enabled = false)), at(6, 0)))
    }

    @Test fun cooldownAndOncePerDay() {
        routine(Condition(Kind.CHARGING), actions = listOf(Action(Act.VIBRATE)))
        db.routines = db.routines.map { it.copy(cooldown = 30) }
        fun plug(h: Int, m: Int) { phone.reading = Reading(at(h, m), charging = false); send(); phone.reading = Reading(at(h, m), charging = true); send() }
        plug(12, 0); plug(12, 10); assertEquals(1, phone.performed.size)
        plug(12, 40); assertEquals(2, phone.performed.size)
        db.routines = db.routines.map { it.copy(oncePerDay = true) }; plug(20, 0); assertEquals(2, phone.performed.size)
    }

    @Test fun stopDoesNotRestartUntilConditionsReset() {
        val r = routine(Condition(Kind.CHARGING)); phone.reading = phone.reading.copy(charging = true); send()
        send(Signal.Stop(r.id)); send(); assertEquals(200, phone.settings["brightness"])
        send(Signal.StopAll); assertFalse(db.automatic)
    }

    @Test fun manualRunToggles() {
        val r = routine()
        send(); assertTrue(db.state.frames.isEmpty())
        send(Signal.Run(r.id)); assertEquals(20, phone.settings["brightness"])
        send(Signal.Run(r.id)); assertEquals(200, phone.settings["brightness"])
    }

    @Test fun previewChangesNothing() {
        val r = routine(Condition(Kind.CHARGING))
        assertEquals(listOf("If Charging: not true now", "Then Brightness 20%: ready"), Engine(db, phone).preview(r))
        assertEquals(200, phone.settings["brightness"]); assertTrue(db.state.frames.isEmpty())
    }

    @Test fun exportRoundTripAndImportSafety() {
        val r = Routine(name = "Car", conditions = listOf(Condition(Kind.BT_DEVICE, "AA:BB:CC:DD:EE:FF", "Car")),
            actions = listOf(Action(Act.SHORTCUT, "intent:#Intent;end", "Evil"), Action(Act.MEDIA, "30")), endActions = listOf(Action(Act.PLAYER, "pause")))
        val back = Codec.import(Codec.export(listOf(r))).single()
        assertFalse(back.enabled); assertNotEquals(r.id, back.id); assertEquals("", back.actions[0].value)
        assertEquals(r.conditions, back.conditions); assertEquals(r.endActions, back.endActions)
        assertThrows(IllegalArgumentException::class.java) { Codec.import("{}") }
        assertThrows(IllegalArgumentException::class.java) { Codec.import(Codec.export(listOf(r.copy(name = "")))) }
    }

    @Test fun routinesFromVersion1StillLoad() {
        fun load(kind: String, act: String) = Codec.routines("""[{"id":"1","name":"Old","enabled":true,"if":[{"kind":"CHARGING"},{"kind":"$kind","value":"Work"}],"then":[{"act":"VIBRATE"},{"act":"$act"}]}]""").single()
        val old = load("MODE", "NOTE")
        assertEquals(listOf(Kind.CHARGING), old.conditions.map { it.kind }); assertEquals(listOf(Act.VIBRATE), old.actions.map { it.act })
        assertFalse("losing a condition must not make it start more often", old.enabled)
        assertTrue(load("SCREEN", "NOTE").enabled)
    }

    @Test fun failedActionsAreReported() {
        val r = routine(); phone.refuse = true
        val e = Engine(db, phone); e.handle(Signal.Run(r.id))
        assertEquals(1, e.problems.size); assertTrue(e.problems[0], e.problems[0].startsWith("Brightness 20%: "))
    }

    @Test fun ruleFollowsItsApps() {
        val rule = Routine.rule(apps = listOf("a.one" to "One", "a.two" to "Two"), actions = listOf(Action(Act.BRIGHTNESS, "20")))
        db.routines = listOf(rule)
        fun open(app: String) { phone.reading = phone.reading.copy(app = app); send() }
        open("a.home"); assertEquals(200, phone.settings["brightness"])
        open("a.one"); assertEquals(20, phone.settings["brightness"])
        open("a.two"); assertEquals("still one of the rule's apps", 20, phone.settings["brightness"])
        open("a.home"); assertEquals(200, phone.settings["brightness"])
        open("a.one"); phone.settings["brightness"] = 99; open("a.home"); assertEquals("changed by hand", 99, phone.settings["brightness"])
    }

    @Test fun switchingBetweenRulesKeepsTheOriginalSetting() {
        fun rule(app: String, v: String) = Routine.rule(app, apps = listOf(app to app), actions = listOf(Action(Act.BRIGHTNESS, v)))
        db.routines = listOf(rule("a.one", "20"), rule("a.two", "90"))
        for ((app, expected) in listOf("a.one" to 20, "a.two" to 90, "a.one" to 20, "a.home" to 200)) {
            phone.reading = phone.reading.copy(app = app); send(); assertEquals(app, expected, phone.settings["brightness"])
        }
    }

    @Test fun ruleValidationNamesAndRoundTrip() {
        val rule = Routine.rule("R", apps = listOf("a.one" to "One"), limit = 15)
        assertNull("a limit alone is enough", Rules.problem(rule))
        assertNotNull(Rules.problem(rule.copy(limit = 0))); assertNotNull(Rules.problem(rule.copy(conditions = emptyList())))
        assertNotNull(Rules.problem(rule.copy(conditions = listOf(Condition(Kind.CHARGING)))))
        assertEquals(rule, Codec.routines(Codec.encodeRoutines(listOf(rule))).single())
        assertEquals("One", Rules.suggestName(rule)); assertEquals("15 minutes a day", Rules.effects(rule))
    }

    @Test fun usageAddsUpTimeInFront() {
        fun used(vararg e: AppEvent) = Rules.usage(e.toList(), setOf("a", "b"), 0, 100)
        fun on(t: Long, app: String) = AppEvent(t, app, true)
        fun off(t: Long, app: String?) = AppEvent(t, app, false)
        assertEquals(0, used(on(10, "x")))
        assertEquals(20, used(on(10, "a"), off(30, "a"), on(31, "x")))
        assertEquals("another screen of the same app", 20, used(on(10, "a"), off(20, "a"), on(20, "a"), off(30, "a")))
        assertEquals("both apps count", 30, used(on(10, "a"), on(20, "b"), on(40, "x")))
        assertEquals("still open", 60, used(on(40, "a")))
        assertEquals("open since before midnight", 25, used(off(25, "a"), on(26, "x")))
        assertEquals("screen off", 10, used(on(10, "a"), off(20, null)))
    }

    @Test fun templatesNeedOnlyPersonalDetails() {
        val personal = setOf(Input.WIFI, Input.PLACE, Input.BLUETOOTH, Input.NFC)
        for (r in Templates.flatMap { it.second }) {
            r.conditions.filter { it.kind.input !in personal }.forEach { assertTrue("${r.name}: $it", Rules.valid(it)) }
            r.actions.forEach { assertTrue("${r.name}: $it", Rules.valid(it)) }
        }
    }

    @Test fun invertedConditionsReadNaturally() {
        fun say(k: Kind, value: String = k.default, label: String = "") = Rules.describe(Condition(k, value, label = label, not = true))
        assertEquals("Not charging", say(Kind.CHARGING))
        assertEquals("Battery not below 20%", say(Kind.BATTERY_BELOW))
        assertEquals("Headphones not connected", say(Kind.HEADPHONES))
        assertEquals("This is it is not open", say(Kind.APP, "a.b", "This is it"))
        // No kind that can be inverted falls through to the clumsy generic wording.
        for (k in Kind.entries.filter { !it.moment }) {
            val c = Condition(k, k.default, not = true)
            if (Rules.valid(c)) assertFalse(k.name, Rules.describe(c).startsWith("Not:"))
        }
    }
}
