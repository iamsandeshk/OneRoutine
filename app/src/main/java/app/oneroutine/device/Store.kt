package app.oneroutine.device

import android.content.Context
import android.content.SharedPreferences
import app.oneroutine.core.*

/** Everything OneRoutine saves. It all stays on the phone. */
class Store(c: Context) : Repo {
    private val p = c.applicationContext.getSharedPreferences("oneroutine", Context.MODE_PRIVATE)

    // Version 1.0 kept a history and the current mode.
    init { if (p.contains("history") || p.contains("mode")) p.edit().remove("history").remove("mode").apply() }

    // Written synchronously: the engine relies on state being saved before it touches a setting.
    private fun save(edit: SharedPreferences.Editor.() -> Unit) = check(p.edit().apply(edit).commit()) { "Could not save to storage" }
    private fun text(key: String, default: String = "") = p.getString(key, default) ?: default

    override var routines: List<Routine>
        get() = Codec.routines(text("routines", "[]"))
        set(v) = save { putString("routines", Codec.encodeRoutines(v)) }
    override var state: EngineState
        get() = Codec.state(text("state", "{}"))
        set(v) = save { putString("state", Codec.encode(v)) }
    override var automatic: Boolean
        get() = p.getBoolean("automatic", true)
        set(v) = save { putBoolean("automatic", v) }

    /** The routine started by the widget and the quick panel button. */
    var quick: String get() = text("quick"); set(v) = save { putString("quick", v) }
    /** 0 follows the phone, 1 is light, 2 is dark. */
    var theme: Int get() = p.getInt("theme", 0); set(v) = save { putInt("theme", v) }
    /** Show routines as tiles instead of a list. */
    var grid: Boolean get() = p.getBoolean("grid", false); set(v) = save { putBoolean("grid", v) }

    /** Unsaved work, newest first. Anything older than 48 hours is ignored here and deleted by [purgeDrafts]. */
    fun drafts(now: Long = System.currentTimeMillis()): List<Draft> = Codec.drafts(text("drafts", "[]")).filter { it.expires > now }
    private fun saveDrafts(d: List<Draft>) = save { putString("drafts", Codec.encodeDrafts(d)) }

    fun keepDraft(r: Routine, now: Long = System.currentTimeMillis()): Unit = synchronized(LOCK) {
        val all = drafts(now)
        // Just looking at a draft doesn't restart its 48 hours.
        if (all.none { it.routine == r }) saveDrafts((listOf(Draft(r, now)) + all.filterNot { it.routine.id == r.id }).take(30))
    }
    fun dropDraft(id: String): Unit = synchronized(LOCK) { val all = drafts(); if (all.any { it.routine.id == id }) saveDrafts(all.filterNot { it.routine.id == id }) }
    fun purgeDrafts(now: Long = System.currentTimeMillis()): Unit = synchronized(LOCK) {
        val kept = drafts(now); if (Codec.drafts(text("drafts", "[]")).size != kept.size) saveDrafts(kept)
    }

    // Screens and the engine's thread can both change drafts.
    private companion object { val LOCK = Any() }
}
