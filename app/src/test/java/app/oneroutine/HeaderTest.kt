package app.oneroutine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.core.widget.NestedScrollView
import app.oneroutine.core.*
import app.oneroutine.device.Store
import app.oneroutine.ui.CatalogActivity
import app.oneroutine.ui.MainActivity
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingToolbarLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** Swipes the home page like a finger would and checks that the large title always comes back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class HeaderTest {
    private val context: Context = org.robolectric.RuntimeEnvironment.getApplication()
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun swipe(a: AppCompatActivity, from: Float, to: Float, ms: Long) {
        val v = a.window.decorView; val down = SystemClock.uptimeMillis(); val x = v.width / 2f; val steps = (ms / 16).toInt()
        fun send(action: Int, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y * v.height, 0).let { a.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, from)
        for (i in 1..steps) { pass(16); send(MotionEvent.ACTION_MOVE, from + (to - from) * i / steps) }
        send(MotionEvent.ACTION_UP, to)
        pass(3000)
    }

    private fun save(a: AppCompatActivity, name: String) = System.getenv("SCREENSHOTS")?.let { folder ->
        val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        repeat(2) { v.draw(Canvas(b)) }
        File(folder).mkdirs(); File(folder, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun check(count: Int) {
        for (up in listOf(100L, 250, 700)) for (down in listOf(100L, 250, 700)) for (ups in 1..3) {
            Store(context).routines = List(count) { Routine(name = "Routine $it", actions = listOf(Action(Act.VIBRATE))) }
            val c = Robolectric.buildActivity(MainActivity::class.java).setup(); val a = c.get()
            val bar = a.findViewById<AppBarLayout>(R.id.app_bar); val scroll = a.findViewById<NestedScrollView>(R.id.scroll)
            pass(1000)
            val pills = a.findViewById<FloatingToolbarLayout>(R.id.floating)
            assertEquals("no pills until something scrolls behind the buttons", 0f, pills.projectionView.alpha)
            repeat(ups) { swipe(a, 0.75f, 0.35f, up) }
            val case = "$count routines, $ups swipes up in $up ms, down in $down ms"
            assertTrue("$case: the title should have scrolled away", bar.top < 0)
            val buttons = a.findViewById<View>(R.id.toolbar); val seen = Rect()
            assertTrue("$case: the buttons should stay on screen", buttons.getGlobalVisibleRect(seen) && seen.height() == buttons.height)
            assertTrue("$case: the buttons should float in pills", pills.isShowingFloatingItemBackground())
            if (count > 3 && ups == 1) save(a, "scrolled")
            var pulls = 0
            do { swipe(a, 0.45f, 0.8f, down); pulls++ } while (scroll.scrollY > 0 && pulls < 12)
            assertEquals("$case: the title should be open once the list is at its top", 0, bar.top)
            assertEquals("$case: the pills should be gone again", 0f, pills.projectionView.alpha)
            c.pause().stop().destroy()
        }
    }

    @Test fun smallTitlePage() {
        for (speed in listOf(100L, 250, 700)) {
            val a = Robolectric.buildActivity(CatalogActivity::class.java).setup().get()
            val pills = a.findViewById<FloatingToolbarLayout>(R.id.floating); val bar = a.findViewById<AppBarLayout>(R.id.app_bar); val scroll = a.findViewById<NestedScrollView>(R.id.scroll)
            pass(1000)
            assertEquals(0f, pills.projectionView.alpha)
            swipe(a, 0.75f, 0.35f, speed)
            assertEquals("$speed ms: pills", 1f, pills.projectionView.alpha)
            save(a, "scrolled-small")
            var pulls = 0
            do { swipe(a, 0.45f, 0.8f, speed); pulls++ } while (scroll.scrollY > 0 && pulls < 12)
            assertEquals("$speed ms: title back", 0, bar.top)
            assertEquals("$speed ms: pills gone", 0f, pills.projectionView.alpha)
            a.finish()
        }
    }
    @Test fun shortList() = check(3)
    @Test fun longList() = check(25)
}
