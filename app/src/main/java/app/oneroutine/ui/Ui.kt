package app.oneroutine.ui

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import app.oneroutine.R
import app.oneroutine.device.Store
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout

fun Context.dp(n: Int) = (resources.displayMetrics.density * n + 0.5f).toInt()
fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

/** A One UI screen: a large title that shrinks as rounded cards scroll beneath it. */
abstract class Screen : AppCompatActivity() {
    protected lateinit var store: Store
    protected lateinit var toolbar: Toolbar
    protected lateinit var content: LinearLayout
    protected lateinit var scroll: NestedScrollView
    /** Holds the floating tabs or a save bar. Empty on other screens. */
    protected lateinit var bottom: FrameLayout
    private lateinit var collapsing: CollapsingToolbarLayout

    override fun onCreate(b: Bundle?) {
        store = Store(this)
        AppCompatDelegate.setDefaultNightMode(when (store.theme) {
            1 -> AppCompatDelegate.MODE_NIGHT_NO; 2 -> AppCompatDelegate.MODE_NIGHT_YES; else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        })
        enableEdgeToEdge()
        super.onCreate(b)
        setContentView(R.layout.screen)
        toolbar = findViewById(R.id.toolbar)
        content = findViewById(R.id.content)
        scroll = findViewById(R.id.scroll)
        bottom = findViewById(R.id.bottom)
        collapsing = findViewById(R.id.collapsing)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(keyboard.bottom - bars.bottom, 0))
            bottom.updatePadding(bottom = bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        // Lets the last card scroll clear of whatever floats at the bottom.
        bottom.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if (scroll.paddingBottom != v.height) scroll.post { scroll.updatePadding(bottom = v.height) } }
    }

    protected fun title(text: String, back: Boolean = false) {
        collapsing.title = text
        toolbar.title = text
        setTitle(text)
        if (back) {
            toolbar.setNavigationIcon(androidx.appcompat.R.drawable.sesl_ic_ab_back_light)
            toolbar.navigationContentDescription = "Back"
            toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
    }

    protected fun toTop() {
        scroll.scrollTo(0, 0)
        findViewById<AppBarLayout>(R.id.app_bar).setExpanded(true, false)
    }

    /** Heading above a card. */
    protected fun caption(text: String) = content.addView(TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(themeColor(android.R.attr.textColorSecondary))
        typeface = android.graphics.Typeface.create("sec", android.graphics.Typeface.BOLD)
        setPadding(dp(16), dp(20), dp(16), dp(8))
        ViewCompat.setAccessibilityHeading(this, true)
    })

    protected fun note(text: String) = content.addView(TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(themeColor(android.R.attr.textColorSecondary))
        setPadding(dp(16), dp(10), dp(16), dp(6))
    })

    protected fun card(fill: Card.() -> Unit) {
        val card = Card(this)
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (content.childCount == 0 || content.getChildAt(content.childCount - 1) is Card) dp(12) else 0 })
        card.fill()
    }

    protected fun dialog(title: String, view: View? = null): AlertDialog.Builder = AlertDialog.Builder(this).setTitle(title).apply {
        if (view != null) setView(FrameLayout(context).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(view) })
    }

    protected fun choose(title: String, options: List<String>, selected: Int = -1, pick: (Int) -> Unit) {
        dialog(title).setSingleChoiceItems(options.toTypedArray(), selected) { d, i -> d.dismiss(); pick(i) }.setNegativeButton("Cancel", null).show()
    }

    /** Asks for text and keeps the dialog open, with a message, until [accept] returns null. */
    protected fun ask(title: String, value: String, hint: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, accept: (String) -> String?) {
        val field = EditText(themed()).apply {
            this.hint = hint; inputType = type; setText(value); setSelection(text.length)
            if (type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) { minLines = 3; gravity = Gravity.TOP }
        }
        val d = dialog(title, field).setNegativeButton("Cancel", null).setPositiveButton("Done", null).create()
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        field.requestFocus()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val problem = accept(field.text.toString().trim())
            if (problem == null) d.dismiss() else field.error = problem
        }
    }

    private fun themed(): Context = this
}

fun Context.themeColor(attr: Int): Int {
    val a = obtainStyledAttributes(intArrayOf(attr))
    return a.getColor(0, 0).also { a.recycle() }
}

/** A rounded group of rows separated by hairlines. */
class Card(context: Context) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.card)
        clipToOutline = true
    }

    fun row(
        title: String, summary: String = "", icon: Int? = null, detail: String = "", status: String = "", active: Boolean = false,
        checked: Boolean? = null, onCheck: ((Boolean) -> Unit)? = null, onRemove: (() -> Unit)? = null, onLong: (() -> Unit)? = null, onClick: (() -> Unit)? = null
    ): View {
        if (childCount > 0) addView(View(context).apply { setBackgroundColor(context.themeColor(androidx.appcompat.R.attr.listDividerColor)) },
            LayoutParams(-1, maxOf(1, context.dp(1) / 2)).apply { marginStart = context.dp(if (icon != null) 74 else 16); marginEnd = context.dp(16) })
        val v = inflate(context, R.layout.row, null) as ViewGroup
        fun text(id: Int, s: String) = v.findViewById<TextView>(id).run { text = s; isVisible = s.isNotBlank() }
        text(R.id.row_title, title); text(R.id.summary, summary); text(R.id.detail, detail); text(R.id.status, status)
        v.findViewById<ImageView>(R.id.icon).run {
            isVisible = icon != null
            if (icon != null) setImageResource(icon)
            if (active) setBackgroundResource(R.drawable.tile_active)
        }
        v.findViewById<SwitchCompat>(R.id.toggle).run {
            isVisible = checked != null
            isSaveEnabled = false // Rows share ids, so saved state would leak from one switch to another.
            if (checked != null) {
                isChecked = checked
                contentDescription = title
                setOnCheckedChangeListener { _, on -> onCheck?.invoke(on) }
            }
        }
        v.findViewById<ImageButton>(R.id.remove).run {
            isVisible = onRemove != null
            contentDescription = "Remove $title"
            setOnClickListener { onRemove?.invoke() }
        }
        val click = onClick ?: checked?.let { { v.findViewById<SwitchCompat>(R.id.toggle).toggle() } }
        if (click != null) v.setOnClickListener { click() } else v.background = null
        if (onLong != null) v.setOnLongClickListener { onLong(); true }
        addView(v, LayoutParams(-1, -2))
        return v
    }
}
