package app.oneroutine.ui

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.text.format.DateUtils
import android.view.MenuItem
import androidx.activity.addCallback
import androidx.appcompat.widget.SearchView
import androidx.core.graphics.ColorUtils
import app.oneroutine.R
import app.oneroutine.core.*
import app.oneroutine.device.Hub
import app.oneroutine.device.Needs
import app.oneroutine.device.RunActivity
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.tabs.TabLayout
import java.util.UUID

class MainActivity : Screen() {
    private var tab = 0
    private var query = ""
    private var searching = false
    private lateinit var tabs: TabLayout
    private lateinit var add: FloatingActionButton
    private lateinit var search: MenuItem
    private lateinit var view: MenuItem
    private val redraw: () -> Unit = { draw() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        tab = b?.getInt("tab") ?: 0
        toolbar.inflateMenu(R.menu.main)
        view = toolbar.menu.findItem(R.id.view)
        toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.view -> { store.grid = !store.grid; draw() }
                R.id.settings -> startActivity(Intent(this, SettingsActivity::class.java))
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        layoutInflater.inflate(R.layout.tabs, bottom)
        // Cards fade out behind the floating tab instead of being cut off by it.
        val page = getColor(R.color.page)
        bottom.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(page, ColorUtils.setAlphaComponent(page, 200), ColorUtils.setAlphaComponent(page, 0)))
        add = findViewById(R.id.add)
        add.setOnClickListener { edit(Routine()) }
        tabs = findViewById(R.id.tabs)
        listOf("Routines" to R.drawable.tab_routines, "Discover" to R.drawable.tab_discover).forEachIndexed { i, (name, icon) ->
            tabs.addTab(tabs.newTab().setText(name).setIcon(icon), i == tab)
        }
        // SESL's own fallback is see-through, so list text shows behind the labels on phones without Samsung's blur.
        if (!tabs.isBlurApplied()) tabs.setBackgroundResource(R.drawable.tabs_solid)
        bottom.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> makeRoom() }
        val back = onBackPressedDispatcher.addCallback(this, tab != 0) { tabs.getTabAt(0)?.select() }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: TabLayout.Tab) { tab = t.position; back.isEnabled = tab != 0; search.collapseActionView(); draw(); toTop() }
            override fun onTabUnselected(t: TabLayout.Tab) = Unit
            override fun onTabReselected(t: TabLayout.Tab) = toTop()
        })
        setUpSearch(b?.getString("query"))
    }

    private fun setUpSearch(restored: String?) {
        search = toolbar.menu.findItem(R.id.search)
        val field = search.actionView as SearchView
        field.maxWidth = Int.MAX_VALUE
        field.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(q: String): Boolean { field.clearFocus(); return true }
            override fun onQueryTextChange(q: String): Boolean { if (searching) { query = q.trim(); draw() }; return true }
        })
        search.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                field.queryHint = if (tab == 0) "Search routines" else "Search ideas"
                findViewById<AppBarLayout>(R.id.app_bar).setExpanded(false)
                searching = true
                draw()
                return true
            }
            override fun onMenuItemActionCollapse(item: MenuItem): Boolean { query = ""; searching = false; draw(); return true }
        })
        if (!restored.isNullOrEmpty()) { search.expandActionView(); field.setQuery(restored, false) }
    }

    /** On narrow screens or with large text, moves the centred tab aside so the add button doesn't cover it. */
    private fun makeRoom() {
        val gap = dp(8)
        val left = add.left >= bottom.width / 2
        val overlap = if (left) tabs.right + gap - add.left else add.right + gap - tabs.left
        tabs.translationX = if (tab != 0 || overlap <= 0) 0f else if (left) -overlap.toFloat() else overlap.toFloat()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab); out.putString("query", query) }
    override fun onStart() { super.onStart(); Hub.listeners += redraw; draw(); Hub.send(this) }
    override fun onStop() { Hub.listeners -= redraw; super.onStop() }

    private fun edit(r: Routine) = startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(r))))

    private fun draw() {
        title(if (tab == 0) "My routines" else "Discover")
        view.isVisible = tab == 0 && !searching
        toolbar.menu.findItem(R.id.settings).isVisible = !searching
        view.setIcon(if (store.grid) R.drawable.ic_rows else R.drawable.ic_grid).title = if (store.grid) "List view" else "Grid view"
        if (tab == 0) add.show() else add.hide()
        makeRoom()
        content.removeAllViews()
        if (tab == 0) routines() else discover()
        if (content.childCount == 0) note("Nothing matches \"$query\"")
    }

    private fun actions(r: Routine) = r.actions.joinToString(" · ") { Rules.describe(it) }

    /** True when every word typed appears in the routine's name, conditions or actions. */
    private fun matches(r: Routine): Boolean {
        val text = "${r.name} ${Rules.summary(r)} ${actions(r)}"
        return query.split(' ').all { text.contains(it, ignoreCase = true) }
    }

    private fun routines() {
        val all = store.routines
        val active = store.state.frames
        if (!store.automatic && query.isEmpty()) card {
            row(Item("Routines are paused", "Nothing starts by itself until you turn this on", R.drawable.ic_power, checked = false, onCheck = { Hub.send(this@MainActivity, edit = { automatic = true }) }))
        }
        if (all.isEmpty()) {
            card {
                row("Add your first routine", "Choose when it starts and what your phone does", R.drawable.ic_add) { edit(Routine()) }
                row("Browse ideas", "Start from a ready-made routine", R.drawable.ic_compass) { tabs.getTabAt(1)?.select() }
            }
            return
        }
        val items = all.filter(::matches).map { r ->
            val frame = active[r.id]
            val missing = if (r.enabled) Needs.missing(this, r) else emptyList()
            Item(r.name, Rules.summary(r), icon(r.icon), detail = actions(r), active = frame != null,
                status = listOfNotNull(
                    if (frame == null) null else if (frame.until in 1 until Long.MAX_VALUE) "On until ${DateUtils.formatDateTime(this, frame.until, DateUtils.FORMAT_SHOW_TIME)}" else "On now",
                    if (missing.isEmpty()) null else "Permission needed"
                ).joinToString(" · "),
                // Routines started by hand have nothing to switch on or off.
                checked = if (r.conditions.isEmpty()) null else r.enabled,
                onCheck = { on -> Hub.send(this, edit = { routines = routines.map { if (it.id == r.id) it.copy(enabled = on) else it } }) },
                onLong = { menu(r, frame != null) }, onClick = { menu(r, frame != null) })
        }
        if (items.isEmpty()) return
        if (store.grid) grid(items) else card { items.forEach(::row) }
    }

    private fun menu(r: Routine, active: Boolean) {
        val items = listOf<Pair<String, () -> Unit>>(
            (if (active) "Stop" else "Start now") to { Hub.send(this, Signal.Run(r.id)) },
            "Edit" to { edit(r) },
            "Test without changing anything" to { Hub.preview(this, r) { lines ->
                if (!isFinishing && !isDestroyed) dialog("${r.name} test").setMessage(lines.joinToString("\n\n")).setPositiveButton("OK", null).show()
            } },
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

    private fun discover() {
        for ((group, all) in Templates) {
            val items = all.filter(::matches)
            if (items.isEmpty()) continue
            caption(group)
            card {
                for (r in items) row(r.name, Rules.summary(r).replace(": tap to set up", ""), icon(r.icon), detail = actions(r)) {
                    edit(r.copy(id = UUID.randomUUID().toString()))
                }
            }
        }
    }
}
