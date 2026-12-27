package app.oneroutine.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import app.oneroutine.BuildConfig
import app.oneroutine.R
import app.oneroutine.core.*
import app.oneroutine.device.Hub
import app.oneroutine.device.Needs

class SettingsActivity : Screen() {
    private val redraw: () -> Unit = { draw() }
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Codec.export(store.routines).toByteArray()) } }
            .onSuccess { toast("Routines saved") }.onFailure { toast("Couldn't save the file") }
    }
    private val import = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val bytes = contentResolver.openInputStream(uri)!!.use { s ->
                // Reads one byte past the limit at most, however large the file is.
                val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
                while (out.size() <= 500_000) { val n = s.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                out.toByteArray()
            }
            Codec.import(bytes.toString(Charsets.UTF_8))
        }.onSuccess { items -> Hub.send(this, edit = { routines = routines + items }) { toast("${items.size} routines added. They're off until you turn them on") } }
            .onFailure { toast(if (it is IllegalArgumentException) it.message ?: "Couldn't read the file" else "Couldn't read the file") }
    }

    override fun onCreate(b: Bundle?) { super.onCreate(b); title(getString(R.string.settings), back = true) }
    override fun onResume() { super.onResume(); Hub.listeners += redraw; draw(); Hub.send(this) }
    override fun onPause() { Hub.listeners -= redraw; super.onPause() }

    private fun draw() {
        content.removeAllViews()
        val routines = store.routines
        card {
            row("Run routines automatically", "Start and end routines when their conditions change", checked = store.automatic, onCheck = { on -> Hub.send(this@SettingsActivity, edit = { automatic = on }) })
            row("Stop everything", "End active routines, put settings back and pause", onClick = {
                dialog("Stop everything?").setMessage("Active routines end without running their closing actions. Nothing starts by itself until you turn routines on again.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Stop") { _, _ -> Hub.send(this@SettingsActivity, Signal.StopAll) }.show()
            })
        }
        caption("Personalize")
        card {
            row("Widget and quick panel button", routines.firstOrNull { it.id == store.quick }?.name ?: "Not set", onClick = {
                if (routines.isEmpty()) toast("Add a routine first")
                else choose("Start from widget", routines.map { it.name }, routines.indexOfFirst { it.id == store.quick }) { i -> Hub.send(this@SettingsActivity, edit = { quick = routines[i].id }) }
            })
            val themes = listOf("Same as phone", "Light", "Dark")
            row("Theme", themes[store.theme], onClick = { choose("Theme", themes, store.theme) { store.theme = it; recreate() } })
        }
        val used = routines.filter { it.enabled }.flatMap { Needs.missing(this, it) }.toSet()
        caption("Permissions")
        card {
            for (n in Need.entries) {
                val ok = Needs.granted(this@SettingsActivity, n)
                row(n.title, n.why, status = if (ok) "Allowed" else if (n in used) "Needed by your routines" else "", onClick = { grant(n) })
            }
        }
        caption("Your data")
        card {
            row("Export routines", "Save a copy to a file. May include places, Wi-Fi names and device addresses", onClick = { if (routines.isEmpty()) toast("There's nothing to export yet") else export.launch("OneRoutine.json") })
            row("Import routines", "Add routines from a OneRoutine file", onClick = { import.launch(arrayOf("application/json", "text/*", "application/octet-stream")) })
            row("Clear history", onClick = { Hub.send(this@SettingsActivity, edit = { clearHistory() }) { toast("History cleared") } })
        }
        note("OneRoutine ${BuildConfig.VERSION_NAME}. Everything stays on this phone.")
    }

    private fun grant(n: Need) = explain(this, n) { title, text, action, run -> dialog(title).setMessage(text).setNegativeButton("Cancel", null).setPositiveButton(action) { _, _ -> run() }.show() }

    companion object {
        /** Sensitive access is explained before Android's own screen appears. */
        fun explain(a: Screen, n: Need, show: (String, String, String, () -> Unit) -> Unit) = when (n) {
            Need.SECURE -> show("Advanced settings", "Android only allows this from a computer. Connect your phone with USB debugging on, then run:\n\n${Needs.ADB}", "Copy command") {
                a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ADB command", Needs.ADB))
            }
            Need.LOCATION -> show(n.title, "OneRoutine uses your location, even when the app is closed, to tell when you're at a place or on a Wi-Fi network you chose. It never leaves your phone.\n\nAllow it while using the app first, then tap here again and choose \"Allow all the time\".", "Continue") { Needs.request(a, n) }
            Need.LISTENER -> show(n.title, "OneRoutine only checks which app sent a notification. It doesn't read or save what it says.", "Continue") { Needs.request(a, n) }
            Need.USAGE -> show(n.title, "OneRoutine only checks which app is open right now, and doesn't keep a record.", "Continue") { Needs.request(a, n) }
            else -> Needs.request(a, n)
        }
    }
}
