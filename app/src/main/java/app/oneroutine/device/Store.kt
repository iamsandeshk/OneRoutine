package app.oneroutine.device

import android.content.Context
import android.content.SharedPreferences
import app.oneroutine.core.*
import org.json.JSONArray

/** Everything OneRoutine saves. It all stays on the phone. */
class Store(c: Context) : Repo {
    private val p = c.applicationContext.getSharedPreferences("oneroutine", Context.MODE_PRIVATE)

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

    var mode: String get() = text("mode"); set(v) = save { putString("mode", v) }
    /** The routine started by the widget and the quick panel button. */
    var quick: String get() = text("quick"); set(v) = save { putString("quick", v) }
    /** 0 follows the phone, 1 is light, 2 is dark. */
    var theme: Int get() = p.getInt("theme", 0); set(v) = save { putInt("theme", v) }

    fun history(): List<Entry> {
        val a = JSONArray(text("history", "[]"))
        return (0 until a.length()).map { Codec.entry(a.getJSONObject(it)) }
    }
    fun clearHistory() = save { remove("history") }
    override fun log(entry: Entry) {
        val a = JSONArray()
        (listOf(entry) + history()).take(150).forEach { a.put(Codec.encode(it)) }
        save { putString("history", a.toString()) }
    }
}
