package app.oneroutine.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.Interpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.animation.SeslAnimationUtils
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import app.oneroutine.R
import app.oneroutine.device.Store
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.oneui.dividerbuttonlayout.DividerButtonLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingAware
import com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout

fun Context.dp(n: Int) = (resources.displayMetrics.density * n + 0.5f).toInt()
private val appIcons = HashMap<String, Drawable?>()
/** The app's own icon, or null when it isn't installed. */
fun Context.appIcon(id: String): Drawable? = appIcons.getOrPut(id) { runCatching { packageManager.getApplicationIcon(id) }.getOrNull() }
fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

/** A One UI screen: a large title that shrinks as rounded cards scroll beneath it. */
abstract class Screen : AppCompatActivity() {
    protected lateinit var store: Store
    protected lateinit var toolbar: Toolbar
    protected lateinit var content: LinearLayout
    protected lateinit var scroll: NestedScrollView
    /** Holds the floating tabs or a save bar. Empty on other screens. */
    protected lateinit var bottom: FrameLayout
    private lateinit var appBar: AppBarLayout
    protected lateinit var floating: FloatingToolbarLayout
    private var large = true
    private lateinit var smallTitle: TextView
    private var touchY = 0f
    private var resting = 0
    private val settle = Runnable { settle() }

    /** SESL can leave the large title shut after a quick swipe back to the top, so this opens it once a downward swipe has come to rest there. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touchY = e.rawY; appBar.removeCallbacks(settle) }
            MotionEvent.ACTION_UP -> if (e.rawY - touchY > dp(24)) { resting = 0; appBar.postDelayed(settle, 32) }
        }
        return handled
    }

    private fun settle() {
        val at = appBar.top to scroll.scrollY
        if (at == lastAt) resting++ else resting = 0
        lastAt = at
        if (resting < 2) appBar.postDelayed(settle, 32)
        else if (appBar.top < 0 && !scroll.canScrollVertically(-1)) appBar.setExpanded(true, true)
    }
    private var lastAt = 0 to 0

    /** What scrolls under the title. */
    protected open val scroller: ViewGroup get() = scroll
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
        appBar = findViewById(R.id.app_bar)
        floating = findViewById(R.id.floating)
        floating.setNestedScrollView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(keyboard.bottom - bars.bottom, 0))
            bottom.updatePadding(bottom = bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        // Lets the last card scroll clear of whatever floats at the bottom.
        bottom.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if (scroller.paddingBottom != v.height) scroller.post { scroller.updatePadding(bottom = v.height) } }
    }

    protected fun title(text: String, back: Boolean = false) {
        collapsing.title = text
        setTitle(text)
        if (large) toolbar.title = text else smallTitle.text = text
        if (!large && !back) floating.addHideToolbarItemBackground(FloatingAware.PositionType.START_FIRST)
        if (back) {
            toolbar.setNavigationIcon(androidx.appcompat.R.drawable.sesl_ic_ab_back_light)
            toolbar.navigationContentDescription = "Back"
            toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
    }

    /** A small, fixed title for pages where people work through a form or a list. */
    protected fun compact() {
        large = false
        // SESL hides the toolbar's own title on a header this short, so this one fades with the header. Only the buttons get pills, not this.
        smallTitle = TextView(this).apply {
            textSize = 21f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(themeColor(android.R.attr.textColorPrimary))
            typeface = Typeface.create(Typeface.create("sec", Typeface.NORMAL), 700, false)
            setPadding(dp(8), 0, dp(8), 0)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        toolbar.addView(smallTitle, Toolbar.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START))
        floating.addHideToolbarItemBackground(FloatingAware.PositionType.START_SECOND)
        collapsing.isTitleEnabled = false
        val size = obtainStyledAttributes(intArrayOf(androidx.appcompat.R.attr.actionBarSize)).run { getDimensionPixelSize(0, dp(56)).also { recycle() } } + dp(8)
        appBar.seslSetCustomHeight(size)
        appBar.seslSetCollapsedHeight(size.toFloat())
        appBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { bar, y -> smallTitle.alpha = (1f + 2f * y / bar.height.coerceAtLeast(1)).coerceIn(0f, 1f) })
        (collapsing.layoutParams as AppBarLayout.LayoutParams).scrollFlags = 0
        appBar.setExpanded(false, false)
    }

    /** Content fades out behind whatever floats at the bottom instead of being cut off by it. */
    protected fun fadeBottom() {
        val page = getColor(R.color.page)
        bottom.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(page, ColorUtils.setAlphaComponent(page, 200), ColorUtils.setAlphaComponent(page, 0)))
    }

    /** One UI 9's floating pill of text buttons. */
    protected fun buttons(layout: Int, onClick: (Int) -> Unit): DividerButtonLayout {
        fadeBottom()
        layoutInflater.inflate(layout, bottom)
        val pill = bottom.getChildAt(bottom.childCount - 1) as DividerButtonLayout
        if (!pill.isBlurApplied()) pill.setBackgroundResource(R.drawable.tabs_solid)
        pill.setOnMenuItemClickListener { onClick(it.itemId); true }
        return pill
    }

    /** Adds a search icon that opens a field in the title bar. */
    protected fun searchable(hint: String, change: (String) -> Unit) {
        toolbar.inflateMenu(R.menu.search)
        val field = toolbar.menu.findItem(R.id.search).actionView as SearchView
        field.maxWidth = Int.MAX_VALUE
        field.queryHint = hint
        field.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(q: String): Boolean { field.clearFocus(); return true }
            override fun onQueryTextChange(q: String): Boolean { change(q.trim()); return true }
        })
    }

    protected fun toTop() {
        scroll.scrollTo(0, 0)
        appBar.setExpanded(true, false)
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

    /** A large heading for a part of a form. */
    private fun heading(text: String) = content.addView(TextView(this).apply {
        this.text = text
        textSize = 26f
        setTextColor(themeColor(android.R.attr.textColorPrimary))
        typeface = Typeface.create(Typeface.create("sec", Typeface.NORMAL), 600, false)
        setPadding(dp(22), dp(if (content.childCount == 0) 12 else 44), dp(22), dp(12))
        ViewCompat.setAccessibilityHeading(this, true)
    })

    protected fun note(text: String) = content.addView(TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(themeColor(android.R.attr.textColorSecondary))
        setPadding(dp(16), dp(10), dp(16), dp(6))
    })

    protected fun card(header: String = "", fill: Card.() -> Unit) {
        if (header.isNotEmpty()) heading(header)
        val card = Card(this)
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (content.childCount == 0 || content.getChildAt(content.childCount - 1) is Card) dp(12) else 0 })
        card.fill()
    }

    /** Tiles of equal height side by side, two across on a phone and more on wider screens. */
    protected fun grid(items: List<Item>): List<ViewGroup> {
        val views = mutableListOf<ViewGroup>()
        val columns = maxOf(2, resources.configuration.screenWidthDp / 200)
        for (group in items.chunked(columns)) {
            val line = LinearLayout(this)
            for (i in 0 until columns) {
                val params = LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(10) }
                val item = group.getOrNull(i)
                if (item == null) line.addView(View(this), params)
                else line.addView((layoutInflater.inflate(R.layout.tile, line, false) as ViewGroup).also { it.clipToOutline = true; bind(it, item); views += it }, params)
            }
            content.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        return views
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

/** What a row or a tile shows. [image] is an app's own icon and replaces [icon]. [plain] is for rows that add something. */
class Item(
    val title: String, val summary: String = "", val icon: Int? = null, val detail: String = "", val status: String = "", val active: Boolean = false,
    val image: Drawable? = null, val plain: Boolean = false, val checked: Boolean? = null, val onCheck: ((Boolean) -> Unit)? = null, val onRemove: (() -> Unit)? = null, val onLong: (() -> Unit)? = null, val onClick: (() -> Unit)? = null
)

fun bind(v: ViewGroup, item: Item) {
    fun text(id: Int, s: String) = v.findViewById<TextView>(id).run { text = s; isVisible = s.isNotBlank() }
    text(R.id.row_title, item.title); text(R.id.summary, item.summary); text(R.id.detail, item.detail); text(R.id.status, item.status)
    v.findViewById<ImageView>(R.id.icon).run {
        isVisible = item.icon != null
        if (item.icon != null) setImageResource(item.icon)
        setBackgroundResource(if (item.plain) 0 else if (item.active) R.drawable.tile_active else R.drawable.tile)
        if (item.plain) imageTintList = ColorStateList.valueOf(context.getColor(R.color.add))
        if (item.image != null) {
            setImageDrawable(item.image)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val inset = context.dp(if (item.active) 6 else 2)
            setPadding(inset, inset, inset, inset)
            if (!item.active) background = null
        }
    }
    val toggle = v.findViewById<SwitchCompat>(R.id.toggle)
    toggle.isVisible = item.checked != null
    toggle.isSaveEnabled = false // Rows share ids, so saved state would leak from one switch to another.
    if (item.checked != null) {
        toggle.setOnCheckedChangeListener(null)
        // Setting it again while the thumb is still sliding would make it jump.
        if (toggle.isChecked != item.checked) toggle.isChecked = item.checked
        toggle.contentDescription = item.title
        toggle.setOnCheckedChangeListener { _, on -> item.onCheck?.invoke(on) }
    }
    val click = item.onClick ?: item.checked?.let { { toggle.toggle() } }
    if (click != null) v.setOnClickListener { click() }
    if (item.onLong != null) v.setOnLongClickListener { item.onLong.invoke(); true }
}

/** The curve One UI uses for most movement. */
private val glide: Interpolator get() = SeslAnimationUtils.SINE_IN_OUT_80

/** Brings a view in with a short rise and fade. */
fun View.enter(rise: Int = 16) {
    animate().cancel()
    alpha = 0f; translationY = context.dp(rise).toFloat()
    animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(glide).start()
}

/** A small bounce to confirm that something changed. */
fun View.pop() {
    animate().cancel()
    scaleX = 0.8f; scaleY = 0.8f
    animate().scaleX(1f).scaleY(1f).setDuration(350).setInterpolator(OvershootInterpolator(2f)).start()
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
    ) = row(Item(title, summary, icon, detail, status, active, null, false, checked, onCheck, onRemove, onLong, onClick))

    /** The last row of a list, for adding to it. */
    fun add(title: String, summary: String = "", onClick: () -> Unit) = row(Item(title, summary, R.drawable.ic_plus, plain = true, onClick = onClick))

    fun row(item: Item): ViewGroup {
        if (childCount > 0) addView(View(context).apply { setBackgroundColor(context.themeColor(androidx.appcompat.R.attr.listDividerColor)) },
            LayoutParams(-1, maxOf(1, context.dp(1) / 2)).apply { marginStart = context.dp(if (item.icon != null) 74 else 16); marginEnd = context.dp(16) })
        val v = inflate(context, R.layout.row, null) as ViewGroup
        bind(v, item)
        v.findViewById<ImageButton>(R.id.remove).run {
            isVisible = item.onRemove != null
            contentDescription = "Remove ${item.title}"
            setOnClickListener { item.onRemove?.invoke() }
        }
        if (!v.hasOnClickListeners()) v.background = null
        addView(v, LayoutParams(-1, -2))
        return v
    }
}
