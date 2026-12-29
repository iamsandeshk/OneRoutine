package app.oneroutine.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Reads and writes routines and engine state as JSON. */
object Codec {
    private fun <T> list(a: JSONArray?, f: (JSONObject) -> T) = if (a == null) emptyList() else (0 until a.length()).map { f(a.getJSONObject(it)) }
    private fun <T> array(items: Collection<T>, f: (T) -> JSONObject) = JSONArray().also { a -> items.forEach { a.put(f(it)) } }
    private fun <T> map(j: JSONObject?, f: (JSONObject, String) -> T): Map<String, T> =
        LinkedHashMap<String, T>().also { m -> j?.keys()?.forEach { k -> m[k] = f(j, k) } }

    private fun encode(a: Action) = JSONObject().put("act", a.act.name).put("value", a.value).put("label", a.label)
    private fun actions(a: JSONArray?) = list(a) { j -> Act.entries.find { it.name == j.getString("act") }?.let { Action(it, j.optString("value"), j.optString("label")) } }.filterNotNull()
    private fun conditions(a: JSONArray?) = list(a) { j -> Kind.entries.find { it.name == j.getString("kind") }?.let { Condition(it, j.optString("value"), j.optString("label"), j.optBoolean("not")) } }

    fun encode(r: Routine): JSONObject = JSONObject().put("id", r.id).put("name", r.name).put("icon", r.icon).put("enabled", r.enabled)
        .put("all", r.matchAll)
        .put("if", array(r.conditions) { JSONObject().put("kind", it.kind.name).put("value", it.value).put("label", it.label).put("not", it.not) })
        .put("then", array(r.actions, ::encode)).put("end", array(r.endActions, ::encode))
        .put("restore", r.restore).put("duration", r.duration).put("cooldown", r.cooldown).put("once", r.oncePerDay).put("rule", r.rule).put("limit", r.limit)

    /**
     * Conditions and actions this version doesn't know are left out. A routine that loses a condition is also
     * turned off, because with one check fewer it could start when it shouldn't.
     */
    fun routine(j: JSONObject): Routine {
        val conditions = conditions(j.optJSONArray("if"))
        return Routine(
            id = j.getString("id"), name = j.getString("name"), icon = j.optString("icon", "bolt"), enabled = j.optBoolean("enabled") && null !in conditions,
            matchAll = j.optBoolean("all", true),
            conditions = conditions.filterNotNull(), actions = actions(j.optJSONArray("then")), endActions = actions(j.optJSONArray("end")),
            restore = j.optBoolean("restore", true), duration = j.optInt("duration", 60), cooldown = j.optInt("cooldown"), oncePerDay = j.optBoolean("once"),
            rule = j.optBoolean("rule"), limit = j.optInt("limit")
        )
    }

    fun encodeRoutines(items: List<Routine>) = array(items, ::encode).toString()
    fun routines(s: String): List<Routine> = list(JSONArray(s), ::routine)

    fun encodeDrafts(items: List<Draft>) = array(items) { encode(it.routine).put("draftAt", it.at) }.toString()
    fun drafts(s: String): List<Draft> = list(JSONArray(s)) { Draft(routine(it), it.getLong("draftAt")) }

    fun export(items: List<Routine>): String =
        JSONObject().put("format", "oneroutine").put("version", 1).put("routines", array(items, ::encode)).toString(2)

    /**
     * Imported routines arrive turned off with new ids. App shortcuts are cleared because they carry
     * a launch command from the phone that made the file, which should not be trusted here.
     */
    fun import(text: String): List<Routine> {
        require(text.length <= 500_000) { "This file is too large" }
        val j = runCatching { JSONObject(text) }.getOrNull()
        require(j?.optString("format") == "oneroutine" && j.optInt("version") == 1) { "This is not a OneRoutine backup" }
        val items = runCatching { list(j.getJSONArray("routines"), ::routine) }.getOrElse { throw IllegalArgumentException("This backup is damaged") }
        require(items.size in 1..100) { "Import between 1 and 100 routines" }
        fun clean(a: List<Action>) = a.map { if (it.act == Act.SHORTCUT) it.copy(value = "", label = "") else it }
        return items.map { r ->
            // A cleared shortcut has to be chosen again, so it is the one gap allowed here.
            val problem = Rules.problem(r.copy(
                actions = r.actions.map { if (it.act == Act.SHORTCUT) Action(Act.VIBRATE) else it },
                endActions = r.endActions.filterNot { it.act == Act.SHORTCUT }))
            require(problem == null) { "\"${r.name.take(60)}\" can't be imported" }
            r.copy(id = UUID.randomUUID().toString(), enabled = false, actions = clean(r.actions), endActions = clean(r.endActions))
        }
    }

    fun encode(s: EngineState): String = JSONObject()
        .put("frames", array(s.frames.values) { JSONObject().put("id", it.id).put("started", it.started).put("until", it.until).put("manual", it.manual) })
        .put("truth", JSONObject().also { j -> s.truth.forEach { (k, v) -> j.put(k, v.name) } })
        .put("last", JSONObject().also { j -> s.lastRun.forEach { (k, v) -> j.put(k, v) } })
        // An array, because the order in which settings were taken matters when they are put back.
        .put("leases", array(s.leases.entries) { (k, l) ->
            JSONObject().put("key", k).put("original", l.original).put("last", l.last)
                .put("claims", array(l.claims) { JSONObject().put("id", it.routine).put("value", it.value) })
        }).toString()

    fun state(text: String): EngineState {
        val j = JSONObject(text)
        return EngineState(
            list(j.optJSONArray("frames")) { Frame(it.getString("id"), it.getLong("started"), it.getLong("until"), it.getBoolean("manual")) }.associateBy { it.id },
            map(j.optJSONObject("truth")) { o, k -> Truth.valueOf(o.getString(k)) },
            map(j.optJSONObject("last")) { o, k -> o.getLong(k) },
            list(j.optJSONArray("leases")) { l ->
                l.getString("key") to Lease(l.getInt("original"), l.getInt("last"), list(l.optJSONArray("claims")) { Claim(it.getString("id"), it.getInt("value")) })
            }.toMap()
        )
    }
}
