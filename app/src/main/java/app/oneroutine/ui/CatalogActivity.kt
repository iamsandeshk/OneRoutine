package app.oneroutine.ui

import android.content.Intent
import android.os.Bundle
import app.oneroutine.core.*
import app.oneroutine.device.Needs

/** The full list of conditions or actions to add to a routine. */
class CatalogActivity : Screen() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val conditions = intent.getBooleanExtra(CONDITIONS, true)
        title(if (conditions) "Add a condition" else "Add an action", back = true)
        val items = if (conditions) Kind.entries.map { Item(it.group, it.title, it.icon, it.need, it.name) } else Act.entries.map { Item(it.group, it.title, it.icon, it.need, it.name) }
        for ((group, list) in items.groupBy { it.group }) {
            caption(group)
            card {
                for (i in list) row(i.title, if (i.need == null || Needs.granted(this@CatalogActivity, i.need)) "" else "Needs ${i.need.title}", icon(i.icon)) {
                    setResult(RESULT_OK, Intent().putExtra(PICKED, i.id)); finish()
                }
            }
        }
    }
    private class Item(val group: String, val title: String, val icon: String, val need: Need?, val id: String)
    companion object { const val CONDITIONS = "conditions"; const val PICKED = "picked" }
}
