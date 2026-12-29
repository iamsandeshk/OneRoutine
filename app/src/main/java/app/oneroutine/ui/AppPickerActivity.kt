package app.oneroutine.ui

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.oneroutine.R
import app.oneroutine.core.Rules
import com.google.android.material.appbar.AppBarLayout
import java.util.concurrent.Executors

/** A full page of installed apps. Returns one app, or several when started with [SELECTED]. */
class AppPickerActivity : Screen() {
    private class App(val id: String, val label: String)
    private lateinit var list: RecyclerView
    override val scroller: ViewGroup get() = if (::list.isInitialized) list else super.scroller
    private val worker = Executors.newFixedThreadPool(2)
    private val icons = HashMap<String, Drawable>()
    private var all = emptyList<App>()
    private var shown = emptyList<App>()
    private var query = ""
    private val chosen = linkedSetOf<String>()
    private var many = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        compact()
        val before = intent.getStringArrayListExtra(SELECTED)
        many = before != null
        chosen += b?.getStringArrayList(SELECTED) ?: before.orEmpty()
        heading()
        searchable("Search apps") { query = it; filter() }
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = Apps()
            clipToPadding = false
            setPadding(dp(10), dp(4), dp(10), dp(24))
        }
        scroll.isVisible = false
        floating.setRecyclerView(list)
        findViewById<CoordinatorLayout>(R.id.root).addView(list, 1, CoordinatorLayout.LayoutParams(-1, -1).apply { behavior = AppBarLayout.ScrollingViewBehavior() })
        if (many) buttons(R.layout.done_bar) { if (it == R.id.done) finishWith(all.filter { a -> a.id in chosen }) else finish() }
        worker.execute {
            val found = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { App(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }.distinctBy { it.id }.filter { it.id != packageName }.sortedBy { it.label.lowercase() }
            // An app that has been uninstalled can still be part of a rule, so it stays in the list and can be removed.
            val gone = before.orEmpty().zip(intent.getStringArrayListExtra(LABELS).orEmpty()).filter { (id, _) -> found.none { it.id == id } }.map { (id, label) -> App(id, label) }
            runOnUiThread { all = gone + found; filter(); list.enter() }
        }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putStringArrayList(SELECTED, ArrayList(chosen)) }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    private fun heading() = title(if (!many) "Select app" else if (chosen.isEmpty()) "Select apps" else "${chosen.size} selected", back = true)
    private fun filter() { shown = all.filter { it.label.contains(query, ignoreCase = true) }; list.adapter?.notifyDataSetChanged() }

    private fun finishWith(apps: List<App>) {
        setResult(RESULT_OK, Intent().putStringArrayListExtra(SELECTED, ArrayList(apps.map { it.id })).putStringArrayListExtra(LABELS, ArrayList(apps.map { it.label })))
        finish()
    }

    private fun pick(app: App, box: CheckBox) {
        if (!many) return finishWith(listOf(app))
        if (app.id !in chosen && chosen.size >= Rules.MAX_ITEMS) return toast("You can choose up to ${Rules.MAX_ITEMS} apps")
        if (!chosen.remove(app.id)) chosen += app.id
        box.isChecked = app.id in chosen
        heading()
    }

    private class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.icon); val name: TextView = v.findViewById(R.id.row_title)
        val box: CheckBox = v.findViewById(R.id.box); val line: View = v.findViewById(R.id.line)
    }

    private inner class Apps : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(p: ViewGroup, type: Int) = Holder(layoutInflater.inflate(R.layout.app_row, p, false)).also { it.itemView.clipToOutline = true }
        override fun onBindViewHolder(h: Holder, i: Int) {
            val app = shown[i]
            h.name.text = app.label
            h.box.isVisible = many
            h.box.isChecked = app.id in chosen
            val last = i == shown.size - 1
            h.line.isVisible = !last
            h.itemView.setBackgroundResource(if (i == 0 && last) R.drawable.card else if (i == 0) R.drawable.card_top else if (last) R.drawable.card_bottom else R.drawable.card_middle)
            h.itemView.setOnClickListener { pick(app, h.box) }
            h.icon.tag = app.id
            h.icon.setImageDrawable(icons[app.id])
            if (app.id !in icons && !worker.isShutdown) worker.execute {
                val image = runCatching { packageManager.getApplicationIcon(app.id) }.getOrNull() ?: getDrawable(R.drawable.ic_apps)!!
                runOnUiThread { icons[app.id] = image; if (h.icon.tag == app.id) h.icon.setImageDrawable(image) }
            }
        }
    }

    companion object { const val SELECTED = "selected"; const val LABELS = "labels" }
}
