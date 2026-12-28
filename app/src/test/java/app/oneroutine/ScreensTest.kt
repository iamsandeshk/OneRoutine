package app.oneroutine

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import app.oneroutine.core.*
import app.oneroutine.device.Store
import app.oneroutine.ui.*
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** Opens every screen. Set SCREENSHOTS to a folder to also save what each one looks like. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class ScreensTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun routines() {
        Store(context).routines = Templates.first().second.map { r ->
            r.copy(conditions = r.conditions.map {
                when (it.kind) {
                    Kind.WIFI_NAME -> it.copy(value = "Office")
                    Kind.BT_DEVICE -> it.copy(value = "AA:BB:CC:DD:EE:FF", label = "My car")
                    else -> it
                }
            })
        } + Templates.first { it.first == "Rules for apps" }.second.map { r -> if (r.conditions.isEmpty()) r.copy(conditions = listOf(Condition(Kind.APP, "com.example.one", "One"), Condition(Kind.APP, "com.example.two", "Two"))) else r }
    }

    private fun <T : AppCompatActivity> open(type: Class<T>, name: String, intent: Intent = Intent(context, type), then: (T) -> Unit = {}) {
        val a = Robolectric.buildActivity(type, intent).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        then(a)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        System.getenv("SCREENSHOTS")?.let { folder ->
            val v = a.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            repeat(2) { v.draw(Canvas(b)) } // SESL sizes the selected tab's highlight during the first draw.
            File(folder).mkdirs()
            File(folder, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        a.finish()
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.isShown) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun mainTabs() = open(MainActivity::class.java, "routines") { a ->
        val tabs = a.findViewById<TabLayout>(R.id.tabs)
        assertEquals(TabLayout.SESL_MODE_MAIN, tabs.tabMode)
        assertTrue("Sleep routine" in texts(a.findViewById(R.id.content)))
        for ((i, expected) in listOf(1 to "Instagram", 2 to "Flip to focus", 0 to "Low battery")) {
            tabs.getTabAt(i)!!.select()
            assertTrue(expected in texts(a.findViewById(R.id.content)))
        }
    }
    @Test fun grid() = open(MainActivity::class.java, "grid") { a ->
        val menu = a.findViewById<Toolbar>(R.id.toolbar).menu
        assertTrue(menu.performIdentifierAction(R.id.view, 0))
        assertTrue(Store(context).grid)
        assertTrue("Office routine" in texts(a.findViewById(R.id.content)))
    }
    @Test fun search() = open(MainActivity::class.java, "search") { a ->
        val item = a.findViewById<Toolbar>(R.id.toolbar).menu.findItem(R.id.search)
        fun shown() = texts(a.findViewById(R.id.content))
        item.expandActionView()
        assertFalse(a.findViewById<Toolbar>(R.id.toolbar).menu.findItem(R.id.settings).isVisible)
        (item.actionView as SearchView).setQuery("zzz", false); assertEquals(listOf("Nothing matches \"zzz\""), shown())
        (item.actionView as SearchView).setQuery("bright bat", false)
        assertTrue("Low battery" in shown()); assertFalse("Sleep routine" in shown())
    }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f) fun addButtonClearsTabsOnSmallScreens() = open(MainActivity::class.java, "small") { a ->
        val tabs = a.findViewById<View>(R.id.tabs); val add = a.findViewById<View>(R.id.add)
        assertTrue("${tabs.right + tabs.translationX} ${add.left}", (tabs.right + tabs.translationX <= add.left || add.bottom + add.translationY <= tabs.top) && tabs.left + tabs.translationX >= 0)
    }
    @Test fun discover() = open(MainActivity::class.java, "discover") { it.findViewById<TabLayout>(R.id.tabs).getTabAt(2)!!.select() }
    @Test fun rules() = open(MainActivity::class.java, "rules") { a ->
        a.findViewById<TabLayout>(R.id.tabs).getTabAt(1)!!.select()
        val shown = texts(a.findViewById(R.id.content))
        assertTrue("$shown", "Media volume 20% · 15 minutes a day" in shown); assertFalse("Sleep routine" in shown)
    }
    @Test fun ruleEditor() {
        val i = Intent(context, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(Store(context).routines.first { it.name == "Instagram" })))
        open(EditorActivity::class.java, "rule-editor", i) { assertTrue("15 minutes a day" in texts(it.findViewById(R.id.content))) }
        assertTrue("looking is not a change", Store(context).drafts().isEmpty())
    }
    @Test fun leavingUnsavedKeepsADraft() {
        val new = Routine.rule(apps = listOf("com.example.one" to "Reader"), actions = listOf(Action(Act.BRIGHTNESS, "25")))
        val i = Intent(context, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(new))).putExtra(EditorActivity.DRAFT, true)
        Robolectric.buildActivity(EditorActivity::class.java, i).setup().get().onBackPressedDispatcher.onBackPressed()
        Robolectric.buildActivity(EditorActivity::class.java, i).setup().pause()
        assertEquals(new, Store(context).drafts().single().routine)
        open(MainActivity::class.java, "drafts") { a ->
            a.findViewById<TabLayout>(R.id.tabs).getTabAt(1)!!.select()
            assertTrue("Reader" in texts(a.findViewById(R.id.content))); assertTrue("Not saved. Deleted in 48 hours" in texts(a.findViewById(R.id.content)))
        }
    }
    @Test fun savingAsksForNameAndIconThenStores() {
        val r = Routine(conditions = listOf(Condition(Kind.CHARGING)), actions = listOf(Action(Act.VIBRATE)))
        Store(context).keepDraft(r)
        val e = Robolectric.buildActivity(EditorActivity::class.java, Intent(context, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(r))).putExtra(EditorActivity.DRAFT, true)).setup().get()
        e.findViewById<android.view.View>(R.id.save).performClick()
        val next = shadowOf(e).nextStartedActivity
        assertEquals(NameActivity::class.java.name, next.component!!.className)
        val n = Robolectric.buildActivity(NameActivity::class.java, next).setup().get()
        n.findViewById<TextView>(R.id.name).text = "Plugged in"
        n.findViewById<android.view.View>(R.id.save).performClick()
        repeat(50) { if (Store(context).routines.none { it.id == r.id }) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle() } }
        val saved = Store(context).routines.single { it.id == r.id }
        assertEquals("Plugged in", saved.name); assertEquals(Kind.CHARGING.icon, saved.icon)
        assertTrue(Store(context).drafts().isEmpty())
    }
    @Test fun smallTitlesStayVisible() {
        val r = Intent(context, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(Routine())))
        open(EditorActivity::class.java, "new-routine", r) { a ->
            assertTrue("Create routine" in texts(a.findViewById(R.id.toolbar)))
            assertNull(a.findViewById<Toolbar>(R.id.toolbar).navigationIcon)
            assertFalse("nothing to save yet", a.findViewById<View>(R.id.save).isEnabled)
        }
        open(CatalogActivity::class.java, "conditions-after-search") { a ->
            val search = a.findViewById<Toolbar>(R.id.toolbar).menu.findItem(R.id.search)
            search.expandActionView(); shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS); search.collapseActionView()
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            assertTrue("Add condition" in texts(a.findViewById(R.id.toolbar)))
        }
    }
    @Test fun draftsExpireAfter48Hours() {
        val s = Store(context); val hour = 3_600_000L; val r = Routine(name = "D")
        s.keepDraft(r, 0); s.keepDraft(r, 40 * hour)
        assertEquals("opening it again must not extend it", 1, s.drafts(47 * hour).size); assertTrue(s.drafts(48 * hour).isEmpty())
        s.purgeDrafts(48 * hour); assertTrue("deleted, not just hidden", s.drafts(0).isEmpty())
        s.keepDraft(r); s.dropDraft(r.id); assertTrue(s.drafts().isEmpty())
    }
    @Test fun nameAndIcon() {
        val r = Routine(conditions = listOf(Condition(Kind.CHARGING)), actions = listOf(Action(Act.VIBRATE)))
        val i = Intent(context, NameActivity::class.java).putExtra(NameActivity.ROUTINE, Codec.encodeRoutines(listOf(r)))
        open(NameActivity::class.java, "name", i) { a ->
            assertEquals("Charging", a.findViewById<TextView>(R.id.name).text.toString())
            assertTrue(IconGroups.sumOf { it.second.size } >= 50)
        }
    }
    @Test @Config(qualifiers = "+night") fun newRule() = open(EditorActivity::class.java, "new-rule-dark", Intent(context, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(Routine.rule()))))
    @Test @Config(qualifiers = "+night") fun newRoutine() = open(EditorActivity::class.java, "new-routine-dark", Intent(context, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(Routine()))))
    @Test fun appPicker() {
        val pm = shadowOf(context.packageManager)
        for ((n, id) in listOf("Maps" to R.drawable.ic_place, "Camera" to R.drawable.ic_camera, "YouTube" to R.drawable.ic_movie, "Books" to R.drawable.ic_book)) {
            val c = android.content.ComponentName("com.example.${n.lowercase()}", "Main")
            pm.addOrUpdateActivity(android.content.pm.ActivityInfo().apply { packageName = c.packageName; name = c.className; nonLocalizedLabel = n })
            pm.addIntentFilterForActivity(c, android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
            pm.setApplicationIcon(c.packageName, context.getDrawable(id)!!)
        }
        val i = Intent(context, AppPickerActivity::class.java).putStringArrayListExtra(AppPickerActivity.SELECTED, arrayListOf("com.example.maps", "gone.app")).putStringArrayListExtra(AppPickerActivity.LABELS, arrayListOf("Maps", "Old app"))
        open(AppPickerActivity::class.java, "apps", i) { a ->
            Thread.sleep(500); shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            Thread.sleep(300); shadowOf(Looper.getMainLooper()).idle()
            val shown = texts(a.findViewById(R.id.root))
            assertTrue("$shown", "2 selected" in shown && "Old app" in shown && "Books" in shown)
        }
    }
    @Test @Config(qualifiers = "+night") fun dark() = open(MainActivity::class.java, "routines-dark")
    @Test fun editor() {
        val i = Intent(context, EditorActivity::class.java).putExtra(EditorActivity.ROUTINE, Codec.encodeRoutines(listOf(Store(context).routines[2])))
        open(EditorActivity::class.java, "editor", i) { assertTrue("Not charging" in texts(it.findViewById(R.id.content))) }
    }
    @Test @Config(qualifiers = "+night") fun conditions() = open(CatalogActivity::class.java, "conditions-dark")
    @Test fun actions() = open(CatalogActivity::class.java, "actions", Intent(context, CatalogActivity::class.java).putExtra(CatalogActivity.CONDITIONS, false))
    @Test fun settings() = open(SettingsActivity::class.java, "settings")
}
