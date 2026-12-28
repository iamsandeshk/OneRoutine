package app.oneroutine.ui

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import app.oneroutine.R
import app.oneroutine.core.*
import app.oneroutine.device.Hub

/** The last step of saving: a name and an icon for a routine or rule. */
class NameActivity : Screen() {
    private lateinit var r: Routine
    private lateinit var field: EditText
    private lateinit var preview: ImageView
    private val suggestion by lazy { Rules.suggestName(r) }
    private var saving = false
    /** A rule for one app can use that app's own icon, which is stored as "apps". */
    private val appImage: Drawable? by lazy { if (r.rule) r.conditions.singleOrNull()?.let { appIcon(it.value) } else null }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        compact()
        r = Codec.routines(b?.getString(ROUTINE) ?: intent.getStringExtra(ROUTINE)!!).single()
        val new = store.routines.none { it.id == r.id }
        // Start from an icon that fits, unless one was already chosen.
        if (b == null && new && !r.rule && r.icon == Routine().icon) r.conditions.firstOrNull()?.let { r = r.copy(icon = it.kind.icon) }
        title("Name and icon", back = true)
        buttons(R.layout.save_bar) { if (it == R.id.save) save() else onBackPressedDispatcher.onBackPressed() }

        val head = layoutInflater.inflate(R.layout.name_header, content, false)
        content.addView(head)
        preview = head.findViewById(R.id.big_icon)
        field = head.findViewById(R.id.name)
        field.hint = suggestion
        field.setText(r.name.ifBlank { suggestion })
        field.setSelection(field.text.length)
        field.doAfterTextChanged { remember() }
        val all = mutableListOf<Pair<String, View>>()
        if (appImage != null) { caption("App icon"); icons(mapOf("apps" to R.drawable.ic_apps), all, appImage) }
        for ((name, icons) in IconGroups) { caption(name); icons(if (appImage != null) icons - "apps" else icons, all, null) }
        select(all, r.icon, false)
        content.enter()
    }

    private fun icons(icons: Map<String, Int>, all: MutableList<Pair<String, View>>, image: Drawable?) = card {
        val grid = GridLayout(context).apply { columnCount = 6; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        for ((name, id) in icons) {
            val v = ImageButton(context).apply {
                if (image != null) setImageDrawable(image) else setImageResource(id)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val inset = dp(if (image != null) 8 else 14); setPadding(inset, inset, inset, inset)
                contentDescription = if (image != null) "App icon" else name
                setOnClickListener { select(all, name, true) }
            }
            all += name to v
            grid.addView(v, GridLayout.LayoutParams().apply { width = 0; height = dp(52); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f) })
        }
        // Empty cells keep a short last row, or a lone icon, the same width as the rest.
        repeat(maxOf(0, 6 - icons.size)) { grid.addView(View(context), GridLayout.LayoutParams().apply { width = 0; height = 1; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f) }) }
        addView(grid, LinearLayout.LayoutParams(-1, -2))
    }

    private fun select(all: List<Pair<String, View>>, name: String, animate: Boolean) {
        r = r.copy(icon = name)
        for ((n, v) in all) { v.isSelected = n == name; v.setBackgroundResource(if (n == name) R.drawable.tile_active else android.R.color.transparent) }
        val image = appImage.takeIf { name == "apps" }
        if (image != null) preview.setImageDrawable(image) else preview.setImageResource(icon(name))
        preview.setBackgroundResource(if (image != null) 0 else R.drawable.big_icon)
        val inset = dp(if (image != null) 4 else 24); preview.setPadding(inset, inset, inset, inset)
        if (animate) { preview.pop(); remember() }
    }

    /** Goes back to the editor with what was typed. An untouched suggestion isn't a name yet, so it can still follow later changes. */
    private fun remember() {
        val text = field.text.toString().trim()
        r = r.copy(name = if (text == suggestion) "" else text)
        setResult(RESULT_CANCELED, Intent().putExtra(ROUTINE, Codec.encodeRoutines(listOf(r))))
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString(ROUTINE, Codec.encodeRoutines(listOf(r))) }
    /** Leaving the app from here keeps the work, just like leaving from the editor. */
    override fun onPause() { super.onPause(); if (!saving && !isFinishing) store.keepDraft(r) }

    private fun save() {
        if (saving) return
        val done = r.copy(name = field.text.toString().trim().ifEmpty { suggestion })
        Rules.problem(done)?.let { return toast(it) }
        saving = true
        Hub.send(this, Signal.Edited(done.id), edit = {
            check(routines.size < 100 || routines.any { it.id == done.id }) { "You can have up to 100 routines and rules" }
            routines = if (routines.any { it.id == done.id }) routines.map { if (it.id == done.id) done else it } else routines + done
            dropDraft(done.id)
        }) { error ->
            // Straight back to the list, closing the editor underneath.
            if (error == null) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            else { saving = false; toast(error.message ?: "Couldn't save") }
        }
    }

    companion object { const val ROUTINE = "routine" }
}
