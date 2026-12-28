package app.oneroutine.ui

import android.content.Intent
import android.os.Bundle
import app.oneroutine.core.*
import app.oneroutine.device.Needs

/** The full list of conditions or actions to add to a routine. */
class CatalogActivity : Screen() {
    private class Choice(val group: String, val title: String, val icon: String, val need: Need?, val id: String)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        compact()
        val conditions = intent.getBooleanExtra(CONDITIONS, true)
        title(if (conditions) "Add condition" else "Add action", back = true)
        val items = if (conditions) Kind.entries.map { Choice(it.group, it.title, it.icon, it.need, it.name) } else Act.entries.map { Choice(it.group, it.title, it.icon, it.need, it.name) }
        searchable(if (conditions) "Search conditions" else "Search actions") { draw(items, it) }
        draw(items, "")
        content.enter()
    }

    private fun draw(items: List<Choice>, query: String) {
        content.removeAllViews()
        for ((group, list) in items.filter { "${it.group} ${it.title}".contains(query, ignoreCase = true) }.groupBy { it.group }) {
            caption(group)
            card {
                for (i in list) row(i.title, if (i.need == null || Needs.granted(this@CatalogActivity, i.need)) "" else "Needs ${i.need.title}", icon(i.icon)) {
                    setResult(RESULT_OK, Intent().putExtra(PICKED, i.id)); finish()
                }
            }
        }
        if (content.childCount == 0) note("Nothing matches \"$query\"")
    }

    companion object { const val CONDITIONS = "conditions"; const val PICKED = "picked" }
}
