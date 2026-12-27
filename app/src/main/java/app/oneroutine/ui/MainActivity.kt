package app.oneroutine.ui

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.addCallback
import app.oneroutine.R
import app.oneroutine.core.*
import app.oneroutine.device.Hub
import app.oneroutine.device.Needs
import app.oneroutine.device.RunActivity
import com.google.android.material.tabs.TabLayout
import java.util.UUID

class MainActivity : Screen() {
    private var tab = 0
    private lateinit var tabs: TabLayout
    private val names = listOf("Routines", "Modes", "Discover", "History")
    private val redraw: () -> Unit = { draw() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        tab = b?.getInt("tab") ?: 0
        toolbar.inflateMenu(R.menu.main)
        toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.add) edit(Routine()) else startActivity(Intent(this, SettingsActivity::class.java))
            true
        }
        layoutInflater.inflate(R.layout.tabs, bottom)
        tabs = findViewById(R.id.tabs)
        listOf(R.drawable.ic_bolt, R.drawable.ic_focus, R.drawable.ic_compass, R.drawable.ic_history).forEachIndexed { i, icon ->
            tabs.addTab(tabs.newTab().setText(names[i]).setIcon(icon), i == tab)
        }
        // SESL's own fallback is see-through, so list text shows behind the labels on phones without Samsung's blur.
        if (!tabs.isBlurApplied()) tabs.setBackgroundResource(R.drawable.tabs_solid)
        val back = onBackPressedDispatcher.addCallback(this, tab != 0) { tabs.getTabAt(0)?.select() }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: TabLayout.Tab) { tab = t.position; back.isEnabled = tab != 0; draw(); toTop() }
            override fun onTabUnselected(t: TabLayout.Tab) = Unit
            override fun onTabReselected(t: TabLayout.Tab) = toTop()
        })
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab) }
    override fun onStart() { super.onStart(); Hub.listeners += redraw; draw(); Hub.send(this) }
    override fun onStop() { Hub.listeners -= redraw; super.onStop() }

    private fun edit(r: Routine) = startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(r))))

    private fun draw() {
        title(if (tab == 0) "My routines" else names[tab])
        content.removeAllViews()
        when (tab) { 0 -> routines(); 1 -> modes(); 2 -> discover(); else -> history() }
    }

    private fun routines() {
        val all = store.routines
        val active = store.state.frames
        if (!store.automatic) card {
            row("Routines are paused", "Nothing starts by itself until you turn this on", R.drawable.ic_power, checked = false, onCheck = { Hub.send(this@MainActivity, edit = { automatic = true }) })
        }
        if (all.isEmpty()) {
            card {
                row("Add your first routine", "Choose when it starts and what your phone does", R.drawable.ic_add) { edit(Routine()) }
                row("Browse ideas", "Start from a ready-made routine", R.drawable.ic_compass) { tabs.getTabAt(2)?.select() }
            }
            return
        }
        card {
            for (r in all) {
                val frame = active[r.id]
                val missing = if (r.enabled) Needs.missing(this@MainActivity, r) else emptyList()
                row(r.name, Rules.summary(r), icon(r.icon), detail = r.actions.joinToString(" · ") { Rules.describe(it) }, active = frame != null,
                    status = listOfNotNull(
                        if (frame == null) null else if (frame.until in 1 until Long.MAX_VALUE) "On until ${DateUtils.formatDateTime(this@MainActivity, frame.until, DateUtils.FORMAT_SHOW_TIME)}" else "On now",
                        if (missing.isEmpty()) null else "Permission needed"
                    ).joinToString(" · "),
                    // Routines started by hand have nothing to switch on or off.
                    checked = if (r.conditions.isEmpty()) null else r.enabled,
                    onCheck = { on -> Hub.send(this@MainActivity, edit = { routines = routines.map { if (it.id == r.id) it.copy(enabled = on) else it } }) },
                    onLong = { menu(r, frame != null) }) { menu(r, frame != null) }
            }
        }
    }

    private fun menu(r: Routine, active: Boolean) {
        val items = listOf<Pair<String, () -> Unit>>(
            (if (active) "Stop" else "Start now") to { Hub.send(this, Signal.Run(r.id)) },
            "Edit" to { edit(r) },
            "Test without changing anything" to { Hub.send(this, Signal.Preview(r.id)) { toast("See the result in History") } },
            "Duplicate" to { edit(r.copy(id = UUID.randomUUID().toString(), name = r.name.take(55) + " copy")) },
            "Add to Home screen" to { pin(r) },
            "Use for widget and quick panel" to { Hub.send(this, edit = { quick = r.id }) { toast("The widget and quick panel button now start ${r.name}") } },
            "Delete" to { delete(r) }
        )
        dialog(r.name).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun delete(r: Routine) {
        dialog("Delete ${r.name}?").setMessage("If it's on now, your settings will be put back.").setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> Hub.send(this, edit = { routines = routines.filterNot { it.id == r.id }; if (quick == r.id) quick = "" }) }.show()
    }

    private fun pin(r: Routine) {
        val info = ShortcutInfo.Builder(this, r.id).setShortLabel(r.name).setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(Intent(this, RunActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("id", r.id)).build()
        val m = getSystemService(ShortcutManager::class.java)
        if (!m.isRequestPinShortcutSupported || !m.requestPinShortcut(info, null)) toast("Your Home screen doesn't support this")
    }

    private fun modes() {
        note("Turn on a mode for what you're doing. Routines with \"A mode is on\" follow it.")
        val routines = store.routines
        card {
            for (m in Modes) {
                val used = routines.filter { r -> r.conditions.any { it.kind == Kind.MODE && it.value == m.name } }
                row(m.name, m.about, icon(m.icon), detail = used.joinToString(" · ") { it.name }, active = store.mode == m.name, checked = store.mode == m.name,
                    onCheck = { on -> Hub.send(this@MainActivity, edit = { mode = if (on) m.name else "" }) }) {
                    edit(used.firstOrNull() ?: Routine(name = "${m.name} mode", icon = m.icon, conditions = listOf(Condition(Kind.MODE, m.name))))
                }
            }
        }
    }

    private fun discover() {
        for ((group, items) in Templates) {
            caption(group)
            card {
                for (r in items) row(r.name, Rules.summary(r).replace(": tap to set up", ""), icon(r.icon), detail = r.actions.joinToString(" · ") { Rules.describe(it) }) {
                    edit(r.copy(id = UUID.randomUUID().toString()))
                }
            }
        }
    }

    private fun history() {
        val items = store.history()
        if (items.isEmpty()) return note("When a routine starts or ends, you'll see what it did here.")
        for ((day, entries) in items.groupBy { DateUtils.formatDateTime(this, it.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY) }) {
            caption(day)
            card { entries.forEach { row(it.name, DateUtils.formatDateTime(this@MainActivity, it.at, DateUtils.FORMAT_SHOW_TIME) + " · " + it.event, detail = it.lines.joinToString("\n")) } }
        }
    }
}
