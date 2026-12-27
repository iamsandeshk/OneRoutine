package app.oneroutine.core

/** What the engine needs to remember between runs. */
interface Repo {
    var routines: List<Routine>
    var state: EngineState
    var automatic: Boolean
    fun log(entry: Entry)
}

/** What the engine needs from the phone. */
interface Phone {
    fun read(kinds: Set<Kind>): Reading
    /** Why the action cannot run right now, or null. */
    fun blocked(act: Act): String?
    fun target(a: Action): Int
    fun get(key: String): Int?
    /** Writes a setting and confirms it took effect. */
    fun set(key: String, value: Int): Boolean
    fun perform(a: Action, routine: String, r: Reading): Outcome
}

data class Outcome(val ok: Boolean, val detail: String)

sealed interface Signal {
    data class Update(val source: String = "Phone changed") : Signal
    data class Event(val event: Happening, val source: String) : Signal
    data class Run(val id: String) : Signal
    data class Stop(val id: String) : Signal
    data class Edited(val id: String) : Signal
    data class Preview(val id: String) : Signal
    data object StopAll : Signal
}

/**
 * Decides which routines start and end, runs their actions, and puts settings back.
 * Not thread safe: call it from one thread at a time.
 */
class Engine(private val db: Repo, private val phone: Phone) {
    private var state = db.state
    private lateinit var reading: Reading
    private val now get() = reading.at.toInstant().toEpochMilli()

    private fun save(s: EngineState) { db.state = s; state = s }
    private fun lease(key: String, value: Lease?) =
        save(state.copy(leases = if (value == null) state.leases - key else state.leases + (key to value)))

    fun handle(signal: Signal): Reading {
        val routines = db.routines
        val byId = routines.associateBy { it.id }
        reading = phone.read(routines.flatMap { it.conditions }.map { it.kind }.toSet())
        if (signal == Signal.StopAll) db.automatic = false
        if (signal is Signal.Preview) { byId[signal.id]?.let(::preview); return reading }

        retryRestores()
        endFinished(byId, signal)
        startMatching(routines, signal)
        if (signal is Signal.Run) byId[signal.id]?.let {
            if (it.id in state.frames) finish(it.id, it, "Stopped by you", true) else start(it, "Started by you", true)
        }
        save(state.copy(truth = state.truth.filterKeys(byId::containsKey), lastRun = state.lastRun.filterKeys(byId::containsKey)))
        return reading
    }

    private fun endFinished(byId: Map<String, Routine>, signal: Signal) {
        for (f in state.frames.values.toList()) {
            val r = byId[f.id]
            when {
                signal == Signal.StopAll -> finish(f.id, r, "Everything stopped", false)
                r == null -> finish(f.id, null, "Routine deleted", false)
                signal is Signal.Edited && signal.id == f.id -> finish(f.id, r, "Routine changed", false)
                signal is Signal.Stop && signal.id == f.id -> finish(f.id, r, "Stopped by you", true)
                !f.manual && (!db.automatic || !r.enabled) -> finish(f.id, r, "Turned off", false)
                f.until in 1..now -> finish(f.id, r, "Time is up", true)
                f.until == 0L && Rules.check(r, reading, lastingOnly = true) == Truth.NO -> finish(f.id, r, "Conditions ended", true)
            }
        }
    }

    private fun startMatching(routines: List<Routine>, signal: Signal) {
        val truth = state.truth.toMutableMap()
        if (signal is Signal.Edited) truth.remove(signal.id)
        val event = (signal as? Signal.Event)?.event
        for (r in routines) {
            if (!db.automatic || !r.enabled) { truth.remove(r.id); continue }
            val before = truth[r.id]
            val steady = Rules.check(r, reading)
            // An unknown answer keeps the last known one, so a brief loss of signal does not restart a routine.
            if (steady != Truth.UNKNOWN) truth[r.id] = steady
            if (Rules.check(r, reading, event) == Truth.YES && before != Truth.YES && r.id !in state.frames && mayRun(r)) {
                // Saved first, so that a crash part way through cannot run the same actions again.
                save(state.copy(truth = truth.toMap()))
                start(r, (signal as? Signal.Event)?.source ?: Rules.summary(r), false)
            }
        }
        save(state.copy(truth = truth))
    }

    private fun mayRun(r: Routine): Boolean {
        val last = state.lastRun[r.id] ?: return true
        if (now - last in 0 until r.cooldown * 60_000L) return false
        return !r.oncePerDay || java.time.Instant.ofEpochMilli(last).atZone(reading.at.zone).toLocalDate() != reading.at.toLocalDate()
    }

    private fun start(r: Routine, source: String, manual: Boolean) {
        val lasting = !manual && Rules.check(r, reading, lastingOnly = true) == Truth.YES
        val until = when {
            lasting -> 0L
            r.duration == 0 -> Long.MAX_VALUE
            else -> now + r.duration * 60_000L
        }
        val hasEnd = r.endActions.isNotEmpty() || (r.restore && r.actions.any { it.act.key != null })
        val frame = Frame(r.id, now, until, manual)
        save(state.copy(
            frames = if (hasEnd || lasting) state.frames + (r.id to frame) else state.frames,
            lastRun = state.lastRun + (r.id to now)
        ))
        db.log(Entry(r.name, now, "Started: $source", r.actions.map { run(r, it, r.restore) }))
    }

    private fun run(r: Routine, a: Action, hold: Boolean): String {
        val outcome = phone.blocked(a.act)?.let { Outcome(false, it) } ?: runCatching {
            if (a.act.key == null) phone.perform(a, r.name, reading) else change(r.id, a.act.key, phone.target(a), hold)
        }.getOrElse { Outcome(false, "Android did not allow this") }
        return (if (outcome.ok) "✓ " else "✕ ") + Rules.describe(a) + outcome.detail.let { if (it.isBlank()) "" else ". $it" }
    }

    private fun change(id: String, key: String, value: Int, hold: Boolean): Outcome {
        val current = phone.get(key) ?: return Outcome(false, "This setting is not available on your phone")
        var old = state.leases[key]
        // Someone moved the setting by hand, so what we remembered no longer applies.
        if (old != null && old.last != current) { lease(key, null); old = null }
        if (!hold) {
            if (old != null) return Outcome(false, "Another active routine is using this setting")
            return if (current == value || phone.set(key, value)) Outcome(true, "") else REJECTED
        }
        val claims = old?.claims.orEmpty().filterNot { it.routine == id } + Claim(id, value)
        lease(key, Lease(old?.original ?: current, value, claims))
        if (current == value || phone.set(key, value)) return Outcome(true, "")
        lease(key, old)
        return REJECTED
    }

    private fun finish(id: String, r: Routine?, reason: String, runEnd: Boolean) {
        save(state.copy(frames = state.frames - id))
        // Newest first: sound mode has to come back before the ringtone volume it muted.
        val lines = state.leases.filterValues { l -> l.claims.any { it.routine == id } }.keys.reversed().map { release(it, id) }
        val end = if (runEnd && r != null) r.endActions.map { run(r, it, false) } else emptyList()
        db.log(Entry(r?.name ?: "Deleted routine", now, reason, lines + end))
    }

    private fun release(key: String, id: String?): String {
        val name = Act.entries.first { it.key == key }.title
        val held = state.leases.getValue(key)
        val rest = held.claims.filterNot { it.routine == id }
        val current = phone.get(key)
        if (current != null && current != held.last) {
            lease(key, null)
            return "$name left as you set it"
        }
        val target = rest.lastOrNull()?.value ?: held.original
        val done = current != null && (current == target || phone.set(key, target))
        return if (done) {
            lease(key, if (rest.isEmpty()) null else held.copy(last = target, claims = rest))
            if (rest.isEmpty()) "$name put back" else "$name handed to another routine"
        } else {
            lease(key, held.copy(claims = rest))
            "✕ $name could not be put back yet. Will try again"
        }
    }

    private fun retryRestores() = state.leases.filterValues { it.claims.isEmpty() }.keys.reversed().forEach { release(it, null) }

    private fun preview(r: Routine) {
        val checks = r.conditions.map {
            val now = if (it.kind.event) "waits for this to happen" else when (Rules.check(it, reading)) {
                Truth.YES -> "true now"; Truth.NO -> "not true now"; Truth.UNKNOWN -> "can't tell. Check permissions"
            }
            "If ${Rules.describe(it)}: $now"
        }
        db.log(Entry(r.name, now, "Test only, nothing changed", checks + r.actions.map { "Then ${Rules.describe(it)}: ${phone.blocked(it.act) ?: "ready"}" }))
    }

    private companion object { val REJECTED = Outcome(false, "Your phone did not accept this change") }
}
