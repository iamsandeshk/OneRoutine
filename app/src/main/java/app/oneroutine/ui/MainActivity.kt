package app.oneroutine.ui

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.text.format.DateUtils
import android.view.MenuItem
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.appcompat.widget.SearchView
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
    // What is on screen, so that a change such as flipping a switch updates rows in place instead of rebuilding the page.
    private var shown: List<Any> = emptyList()
    private var rows = emptyList<ViewGroup>()
    private val redraw: () -> Unit = { draw() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        tab = b?.getInt("tab") ?: 0
        toolbar.inflateMenu(R.menu.main)
        view = toolbar.menu.findItem(R.id.view)
        toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.view -> { store.grid = !store.grid; draw(); content.enter() }
                R.id.settings -> startActivity(Intent(this, SettingsActivity::class.java))
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        layoutInflater.inflate(R.layout.tabs, bottom)
        fadeBottom()
        add = findViewById(R.id.add)
        add.setOnClickListener { edit(if (tab == RULES) Routine.rule() else Routine()) }
        tabs = findViewById(R.id.tabs)
        listOf("Routines" to R.drawable.tab_routines, "Rules" to R.drawable.tab_rules, "Discover" to R.drawable.tab_discover).forEachIndexed { i, (name, icon) ->
            tabs.addTab(tabs.newTab().setText(name).setIcon(icon), i == tab)
        }
        // SESL's own fallback is see-through, so list text shows behind the labels on phones without Samsung's blur.
        if (!tabs.isBlurApplied()) tabs.setBackgroundResource(R.drawable.tabs_solid)
        bottom.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> makeRoom() }
        val back = onBackPressedDispatcher.addCallback(this, tab != 0) { tabs.getTabAt(0)?.select() }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: TabLayout.Tab) { tab = t.position; back.isEnabled = tab != 0; search.collapseActionView(); draw(); toTop(); content.enter() }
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
                field.queryHint = listOf("Search routines", "Search rules", "Search ideas")[tab]
                findViewById<AppBarLayout>(R.id.app_bar).setExpanded(false)
                searching = true
                draw()
                return true
            }
            override fun onMenuItemActionCollapse(item: MenuItem): Boolean { query = ""; searching = false; draw(); return true }
        })
        if (!restored.isNullOrEmpty()) { search.expandActionView(); field.setQuery(restored, false) }
    }

    /** On narrow screens or with large text, moves the centred tab aside so the add button doesn't cover it, or lifts the button above it. */
    private fun makeRoom() {
        val gap = dp(8)
        val left = add.left >= bottom.width / 2
        val overlap = if (left) tabs.right + gap - add.left else add.right + gap - tabs.left
        val room = if (left) tabs.left else bottom.width - tabs.right
        val lift = tab != DISCOVER && overlap > room
        add.translationY = if (lift) -(tabs.height + gap).toFloat() else 0f
        tabs.translationX = if (tab == DISCOVER || overlap <= 0 || lift) 0f else if (left) -overlap.toFloat() else overlap.toFloat()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab); out.putString("query", query) }
    override fun onStart() { super.onStart(); Hub.listeners += redraw; draw(); Hub.send(this) }
    override fun onStop() { Hub.listeners -= redraw; super.onStop() }

    /** Opens the editor, picking up unsaved changes to the same routine if there are any. */
    private fun edit(r: Routine) {
        val draft = store.drafts().find { it.routine.id == r.id }?.routine
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(draft ?: r))).putExtra(EditorActivity.DRAFT, draft != null))
    }

    private fun draw() {
        title(listOf("My routines", "Rules", "Discover")[tab])
        view.isVisible = tab != DISCOVER && !searching
        toolbar.menu.findItem(R.id.settings).isVisible = !searching
        view.setIcon(if (store.grid) R.drawable.ic_rows else R.drawable.ic_grid).title = if (store.grid) "List view" else "Grid view"
        add.contentDescription = if (tab == RULES) "Add rule" else getString(R.string.add_routine)
        if (tab != DISCOVER) add.show() else add.hide()
        makeRoom()
        val items = if (tab == DISCOVER) emptyList() else saved(rules = tab == RULES)
        val drafts = if (tab == DISCOVER) emptyList() else store.drafts().filter { it.routine.rule == (tab == RULES) && matches(it.routine) }
        val next = listOf(tab, query, store.grid, store.automatic, items.map { it.first }, drafts)
        if (next == shown && tab != DISCOVER && rows.size == items.size) return items.forEachIndexed { i, (_, item) -> bind(rows[i], item) }
        shown = next
        rows = emptyList()
        content.removeAllViews()
        if (tab == DISCOVER) discover() else { drawDrafts(drafts); drawSaved(items.map { it.second }, tab == RULES) }
        if (content.childCount == 0) note("Nothing matches \"$query\"")
    }

    /** True when every word typed appears in the routine's name, conditions or actions. */
    private fun matches(r: Routine): Boolean {
        val text = "${r.name} ${Rules.summary(r)} ${Rules.effects(r)}"
        return query.split(' ').all { text.contains(it, ignoreCase = true) }
    }

    private fun drawDrafts(drafts: List<Draft>) {
        if (drafts.isEmpty()) return
        caption("Drafts")
        card {
            for (d in drafts) {
                val r = d.routine
                val hours = ((d.expires - System.currentTimeMillis() + 3_599_999) / 3_600_000).coerceAtLeast(1)
                row(r.name.ifBlank { if (r.conditions.isEmpty()) "Untitled" else Rules.suggestName(r) }, "Not saved. Deleted in $hours hour${if (hours == 1L) "" else "s"}", R.drawable.ic_pick_pencil,
                    onRemove = {
                        dialog("Delete this draft?").setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> store.dropDraft(r.id); draw() }.show()
                    }) { edit(r) }
            }
        }
    }

    private fun drawSaved(items: List<Item>, rules: Boolean) {
        if (!store.automatic && query.isEmpty()) card {
            row(Item(if (rules) "Rules are paused" else "Routines are paused", "Nothing starts by itself until you turn this on", R.drawable.ic_power, checked = false, onCheck = { Hub.send(this@MainActivity, edit = { automatic = true }) }))
        }
        if (store.routines.none { it.rule == rules }) {
            if (query.isEmpty()) card {
                if (rules) row("Add your first rule", "Choose an app and the settings to use while it's open", R.drawable.ic_add) { edit(Routine.rule()) }
                else row("Add your first routine", "Choose when it starts and what your phone does", R.drawable.ic_add) { edit(Routine()) }
                row("Browse ideas", if (rules) "Start from a ready-made rule" else "Start from a ready-made routine", R.drawable.ic_compass) { tabs.getTabAt(DISCOVER)?.select() }
            }
            return
        }
        if (items.isEmpty()) return
        if (store.drafts().any { it.routine.rule == rules }) caption(if (rules) "Rules" else "Routines")
        rows = if (store.grid) grid(items) else mutableListOf<ViewGroup>().also { all -> card { items.forEach { all += row(it) } } }
    }

    /** The saved routines or rules that match the search, by id. */
    private fun saved(rules: Boolean): List<Pair<String, Item>> {
        val active = store.state.frames
        return store.routines.filter { it.rule == rules && matches(it) }.map { r ->
            val frame = active[r.id]
            val missing = if (r.enabled) Needs.missing(this, r) else emptyList()
            r.id to Item(r.name, if (rules) Rules.effects(r) else Rules.summary(r), icon(r.icon), active = frame != null,
                // A rule named after its app doesn't need to repeat it.
                detail = if (!rules) Rules.effects(r) else r.conditions.joinToString { it.label.ifBlank { it.value } }.takeIf { it != r.name }.orEmpty(),
                image = ownIcon(r),
                status = listOfNotNull(
                    if (frame == null) null else if (frame.until in 1 until Long.MAX_VALUE) "On until ${DateUtils.formatDateTime(this, frame.until, DateUtils.FORMAT_SHOW_TIME)}" else "On now",
                    if (missing.isEmpty()) null else "Permission needed"
                ).joinToString(" · "),
                // Routines started by hand have nothing to switch on or off.
                checked = if (r.conditions.isEmpty()) null else r.enabled,
                onCheck = { on -> Hub.send(this, edit = { routines = routines.map { if (it.id == r.id) it.copy(enabled = on) else it } }) },
                onLong = { menu(r, frame != null) }, onClick = { menu(r, frame != null) })
        }
    }

    /** A rule for one app shows that app's icon unless another was chosen. */
    private fun ownIcon(r: Routine) = r.conditions.singleOrNull()?.takeIf { r.rule && r.icon == "apps" }?.let { appIcon(it.value) }

    private fun menu(r: Routine, active: Boolean) {
        val items = listOfNotNull<Pair<String, () -> Unit>>(
            // Rules follow their app, so there is nothing to start by hand.
            if (r.rule) null else (if (active) "Stop" else "Start now") to { Hub.send(this, Signal.Run(r.id)) },
            "Edit" to { edit(r) },
            "Test without changing anything" to { Hub.preview(this, r) { lines ->
                if (!isFinishing && !isDestroyed) dialog("${r.name} test").setMessage(lines.joinToString("\n\n")).setPositiveButton("OK", null).show()
            } },
            "Duplicate" to { edit(r.copy(id = UUID.randomUUID().toString(), name = r.name.take(55) + " copy")) },
            if (r.rule) null else "Add to Home screen" to { pin(r) },
            if (r.rule) null else "Use for widget and quick panel" to { Hub.send(this, edit = { quick = r.id }) { toast("The widget and quick panel button now start ${r.name}") } },
            "Delete" to { delete(r) }
        )
        dialog(r.name).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun delete(r: Routine) {
        dialog("Delete ${r.name}?").setMessage("If it's on now, your settings will be put back.").setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> Hub.send(this, edit = { routines = routines.filterNot { it.id == r.id }; if (quick == r.id) quick = ""; dropDraft(r.id) }) }.show()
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
                for (r in items) row(Item(r.name, Rules.summary(r).replace(": tap to set up", ""), icon(r.icon), detail = Rules.effects(r), image = ownIcon(r), onClick = { edit(r.copy(id = UUID.randomUUID().toString())) }))
            }
        }
    }

    private companion object { const val RULES = 1; const val DISCOVER = 2 }
}
