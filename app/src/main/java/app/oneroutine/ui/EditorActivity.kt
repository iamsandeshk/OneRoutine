package app.oneroutine.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Intent
import android.location.LocationManager
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.text.InputType
import android.text.format.DateFormat
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SeslSeekBar
import androidx.picker.app.SeslTimePickerDialog
import app.oneroutine.R
import app.oneroutine.core.*
import com.google.android.material.oneui.dividerbuttonlayout.DividerButtonLayout
import app.oneroutine.device.Live
import app.oneroutine.device.Needs
import app.oneroutine.device.NfcActivity
import java.time.LocalTime
import java.util.Locale
import java.util.UUID

class EditorActivity : Screen() {
    private lateinit var original: Routine
    private lateinit var r: Routine
    // What a picker on another page is filling in: 0 if, 1 then, 2 when it ends; the row, or -1 for a new one; and what it holds.
    private var section = 0
    private var index = -1
    private var kind = ""
    private lateinit var pill: DividerButtonLayout

    private val catalog = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringExtra(CatalogActivity.PICKED)?.let { setUp(section, -1, it) }
    }
    private val appPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val ids = result.data?.getStringArrayListExtra(AppPickerActivity.SELECTED) ?: return@registerForActivityResult
        val labels = result.data?.getStringArrayListExtra(AppPickerActivity.LABELS).orEmpty()
        if (kind == APPS) { change { it.copy(conditions = ids.zip(labels) { id, l -> Condition(Kind.APP, id, l) }) }; if (ids.isNotEmpty()) request(Need.USAGE) }
        else if (ids.isNotEmpty()) place(ids[0], labels[0])
    }
    private val shortcutPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        @Suppress("DEPRECATION") val target = result.data?.getParcelableExtra<Intent>(Intent.EXTRA_SHORTCUT_INTENT)
        @Suppress("DEPRECATION") val name = result.data?.getStringExtra(Intent.EXTRA_SHORTCUT_NAME)
        if (target != null) place(target.toUri(Intent.URI_INTENT_SCHEME), name ?: "shortcut")
        else if (result.resultCode == RESULT_OK) toast("This app doesn't let others run its shortcuts")
    }
    private val namePage = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringExtra(NameActivity.ROUTINE)?.let { r = Codec.routines(it).single() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        compact()
        val given = Codec.routines(intent.getStringExtra(ROUTINE)!!).single()
        val saved = store.routines.find { it.id == given.id }
        // A draft is compared with what is saved, or with an empty page, so that it stays a draft until it is saved.
        original = if (!intent.getBooleanExtra(DRAFT, false)) given else saved ?: (if (given.rule) Routine.rule() else Routine()).copy(id = given.id)
        r = b?.getString("draft")?.let { Codec.routines(it).single() } ?: given
        section = b?.getInt("section") ?: 0
        index = b?.getInt("index") ?: -1
        kind = b?.getString("kind").orEmpty()
        val what = if (r.rule) "rule" else "routine"
        // No back button: Cancel and Save are the ways out, as in Modes and Routines.
        title(if (saved != null) "Edit $what" else "Create $what")
        pill = buttons(R.layout.save_bar) { if (it == R.id.save) save() else leave() }
        onBackPressedDispatcher.addCallback(this) { leave() }
        draw()
        content.enter()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("draft", Codec.encodeRoutines(listOf(r))); out.putInt("section", section); out.putInt("index", index); out.putString("kind", kind)
    }
    override fun onResume() { super.onResume(); draw() }
    /** Runs however the page is left, including switching apps, so work is never lost. */
    override fun onPause() { super.onPause(); if (r == original) store.dropDraft(r.id) else store.keepDraft(r) }

    private fun change(f: (Routine) -> Routine) { r = f(r); draw() }
    private fun actions(s: Int) = if (s == 1) r.actions else r.endActions
    private fun setActions(s: Int, a: List<Action>) = change { if (s == 1) it.copy(actions = a) else it.copy(endActions = a) }
    private fun request(n: Need?) { if (n != null && !Needs.granted(this, n)) grant(n) }
    private fun grant(n: Need) = SettingsActivity.explain(this, n) { title, text, action, run ->
        dialog(title).setMessage(text).setNegativeButton("Not now", null).setPositiveButton(action) { _, _ -> run() }.show()
    }
    private fun pick(s: Int) { section = s; catalog.launch(Intent(this, CatalogActivity::class.java).putExtra(CatalogActivity.CONDITIONS, s == 0)) }

    /** Asks for the value of a condition or action named [id], new when [i] is -1. */
    private fun setUp(s: Int, i: Int, id: String) {
        section = s; index = i; kind = id
        if (s == 0) Kind.valueOf(id).let { k -> configure(k.title, k.input, r.conditions.getOrNull(i)?.value ?: k.default, Rules.choices(k), ::place) }
        else Act.valueOf(id).let { a -> configure(a.title, a.input, actions(s).getOrNull(i)?.value ?: a.default, Rules.choices(a), ::place) }
    }

    /** Puts the value where [setUp] said it belongs. */
    private fun place(value: String, label: String) {
        fun <T> List<T>.with(new: T) = if (index in indices) toMutableList().also { it[index] = new } else this + new
        if (section == 0) {
            val k = Kind.valueOf(kind)
            change { it.copy(conditions = it.conditions.with(Condition(k, value, label, it.conditions.getOrNull(index)?.not ?: false))) }
            request(k.need)
        } else {
            val a = Act.valueOf(kind)
            setActions(section, actions(section).with(Action(a, value, label)))
            request(a.need)
        }
    }

    private fun leave() {
        if (r != original) toast("Kept in drafts for 48 hours")
        finish()
    }

    private fun save() {
        Rules.contentProblem(r)?.let { return toast(it) }
        namePage.launch(Intent(this, NameActivity::class.java).putExtra(NameActivity.ROUTINE, Codec.encodeRoutines(listOf(r))))
    }

    private fun draw() {
        val at = scroll.scrollY
        content.removeAllViews()
        if (r.rule) drawRule() else drawRoutine()
        // Greyed out until there is something to save. Smaller problems are explained when it is tapped.
        pill.getMenu().findItem(R.id.save).isEnabled = (r.actions.isNotEmpty() || r.limit > 0) && (!r.rule || r.conditions.isNotEmpty())
        scroll.post { scroll.scrollTo(0, at) }
    }

    private fun drawRule() {
        card("If") {
            r.conditions.forEachIndexed { i, c ->
                row(Item(c.label.ifBlank { c.value }, "App is open", R.drawable.ic_apps, image = appIcon(c.value), status = missing(Need.USAGE), onClick = { if (missing(Need.USAGE).isEmpty()) chooseApps() else grant(Need.USAGE) },
                    onRemove = { change { it.copy(conditions = it.conditions.filterIndexed { n, _ -> n != i }) } }))
            }
            add(if (r.conditions.isEmpty()) "Add apps" else "Add or remove apps", if (r.conditions.isEmpty()) "This rule turns on when one of them is open" else "") { chooseApps() }
        }
        actionCard(1, "Then", "Add what this rule will do")
        card {
            row("Daily time limit", if (r.limit == 0) "No limit" else "${Rules.minutes(r.limit)} a day" + if (r.conditions.size > 1) ", shared by these apps" else "",
                R.drawable.ic_pick_hourglass, status = if (r.limit == 0) "" else missing(Need.OVERLAY)) { chooseLimit() }
        }
        endCard("When the app closes", "Settings you change yourself while it's open are left alone")
    }

    private fun chooseApps() {
        kind = APPS
        appPicker.launch(Intent(this, AppPickerActivity::class.java).putStringArrayListExtra(AppPickerActivity.SELECTED, ArrayList(r.conditions.map { it.value }))
            .putStringArrayListExtra(AppPickerActivity.LABELS, ArrayList(r.conditions.map { it.label.ifBlank { it.value } })))
    }

    private fun chooseLimit() {
        val options = (listOf(0, 5, 10, 15, 30, 45, 60, 90, 120, 180) + r.limit).distinct().sorted()
        choose("Daily time limit", options.map { if (it == 0) "No limit" else Rules.minutes(it) }, options.indexOf(r.limit)) { i ->
            change { it.copy(limit = options[i]) }
            if (options[i] > 0) request(Need.OVERLAY)
        }
    }

    private fun drawRoutine() {
        card("If") {
            if (r.conditions.size > 1) row(if (r.matchAll) "All of these are true" else "Any of these is true", "Tap to change", onClick = {
                choose("Start when", listOf("All conditions are true", "Any condition is true"), if (r.matchAll) 0 else 1) { i -> change { it.copy(matchAll = i == 0) } }
            })
            r.conditions.forEachIndexed { i, c ->
                row(Rules.describe(c), icon = icon(c.kind.icon), status = missing(c.kind.need),
                    onRemove = { change { it.copy(conditions = it.conditions.filterIndexed { n, _ -> n != i }) } },
                    onLong = { conditionMenu(i, c) }) { conditionMenu(i, c) }
            }
            if (r.conditions.size < Rules.MAX_ITEMS) add("Add what will trigger this routine", if (r.conditions.isEmpty()) "Leave empty to start it by hand" else "") { pick(0) }
        }
        actionCard(1, "Then", "Add what this routine will do")
        endCard("When it ends", "Settings you change yourself while it's on are left alone")
        if (r.conditions.isNotEmpty()) {
            card("Limits") {
                row("Once a day at most", checked = r.oncePerDay, onCheck = { on -> r = r.copy(oncePerDay = on) })
                row("Wait before starting again", if (r.cooldown == 0) "No wait" else Rules.minutes(r.cooldown), onClick = {
                    val options = listOf(0, 5, 15, 30, 60, 180, 720)
                    choose("Wait before starting again", options.map { if (it == 0) "No wait" else Rules.minutes(it) }, options.indexOf(r.cooldown)) { i -> change { it.copy(cooldown = options[i]) } }
                })
            }
        }
    }

    private fun endCard(header: String, restoreNote: String) = card(header) {
        if (r.actions.any { it.act.key != null }) row("Put settings back", restoreNote, checked = r.restore, onCheck = { on -> r = r.copy(restore = on) })
        if (!r.rule && Rules.hasMoment(r)) row("Stay on for", if (r.duration == 0) "Until I stop it" else Rules.minutes(r.duration), onClick = {
            val options = listOf(1, 5, 15, 30, 60, 120, 240, 480, 0)
            choose("Stay on for", options.map { if (it == 0) "Until I stop it" else Rules.minutes(it) }, options.indexOf(r.duration)) { i -> change { it.copy(duration = options[i]) } }
        })
        actionRows(2, if (r.rule) "Add what happens when it closes" else "Add what happens when it ends")
    }
    private fun actionCard(s: Int, header: String, add: String) = card(header) { actionRows(s, add) }
    private fun Card.actionRows(s: Int, add: String) {
        actions(s).forEachIndexed { i, a ->
            row(Rules.describe(a), if (a.act.input == Input.MULTILINE) a.value.replace("\n", ", ") else "", icon(a.act.icon), status = missing(a.act.need),
                onRemove = { setActions(s, actions(s).filterIndexed { n, _ -> n != i }) }, onLong = { actionMenu(s, i, a) }) { edit(s, i, a) }
        }
        if (actions(s).size < Rules.MAX_ITEMS) add(add) { pick(s) }
    }

    private fun missing(n: Need?) = if (n == null || Needs.granted(this, n)) "" else "Needs ${n.title}"

    private fun conditionMenu(i: Int, c: Condition) {
        fun put(new: Condition) = change { it.copy(conditions = it.conditions.mapIndexed { n, old -> if (n == i) new else old }) }
        val items = mutableListOf<Pair<String, () -> Unit>>()
        val change = { setUp(0, i, c.kind.name) }
        if (c.kind.input != Input.NONE) items += "Change" to change
        if (!c.kind.moment) items += (if (c.not) "Require this to be true" else "Require this NOT to be true") to { put(c.copy(not = !c.not)) }
        if (missing(c.kind.need).isNotEmpty()) items += "Allow ${c.kind.need!!.title}" to { grant(c.kind.need) }
        if (!Rules.valid(c)) return change()
        if (items.isNotEmpty()) dialog(c.kind.title).setItems(items.map { it.first }.toTypedArray()) { _, n -> items[n].second() }.show()
    }

    private fun edit(s: Int, i: Int, a: Action) {
        if (missing(a.act.need).isNotEmpty() && Rules.valid(a)) return actionMenu(s, i, a)
        if (a.act.input != Input.NONE) setUp(s, i, a.act.name)
    }

    private fun actionMenu(s: Int, i: Int, a: Action) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (a.act.input != Input.NONE) items += "Change" to { setUp(s, i, a.act.name) }
        if (i > 0) items += "Move up" to { setActions(s, actions(s).toMutableList().apply { add(i - 1, removeAt(i)) }) }
        if (i < actions(s).size - 1) items += "Move down" to { setActions(s, actions(s).toMutableList().apply { add(i + 1, removeAt(i)) }) }
        if (missing(a.act.need).isNotEmpty()) items += "Allow ${a.act.need!!.title}" to { grant(a.act.need) }
        if (items.isNotEmpty()) dialog(a.act.title).setItems(items.map { it.first }.toTypedArray()) { _, n -> items[n].second() }.show()
    }

    // region Value pickers

    /** Opens the right picker for [input] and returns the value with a readable label. */
    private fun configure(title: String, input: Input, value: String, choices: Map<String, String>, done: (String, String) -> Unit) {
        when (input) {
            Input.NONE -> done("", "")
            Input.TIME -> time(parseClock(value)) { done("$it", "") }
            Input.TIME_RANGE -> {
                val now = Rules.range(value)
                toast("Choose when it starts")
                time(now?.first) { from -> toast("Choose when it ends"); time(now?.second) { to -> if (from == to) toast("Choose two different times") else done("$from-$to", "") } }
            }
            Input.DAYS -> days(value) { done(it, "") }
            Input.PERCENT -> percent(title, value.toIntOrNull() ?: 50) { done("$it", "") }
            Input.NUMBER -> ask(title, value, "Number", InputType.TYPE_CLASS_NUMBER) { s ->
                val min = if (title == Act.TIMEOUT.title) 15 else 1
                if ((s.toIntOrNull() ?: 0) !in min..1440) "Enter $min to 1440" else { done("${s.toInt()}", ""); null }
            }
            Input.CHOICE -> choose(title, choices.values.toList(), choices.keys.indexOf(value)) { done(choices.keys.toList()[it], "") }
            Input.TEXT -> ask(title, value, "Text. {time}, {date} and {battery} are filled in") { s -> if (s.isBlank()) "Enter some text" else { done(s, ""); null } }
            Input.OPTIONAL_TEXT -> ask(title, value, "Title contains (optional)") { s -> done(s, ""); null }
            Input.MULTILINE -> ask(title, value, "One task per line", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) { s -> if (s.isBlank()) "Add at least one task" else { done(s, ""); null } }
            Input.URL -> ask(title, value, "https://example.com", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { s ->
                val url = if ("://" in s) s else "https://$s"
                if (!Rules.valid(Action(Act.OPEN_URL, url))) "Enter a web address" else { done(url, url.substringAfter("://")); null }
            }
            Input.APP -> appPicker.launch(Intent(this, AppPickerActivity::class.java))
            Input.WIFI -> ask(title, value.ifBlank { Live.wifiName.orEmpty() }, "Network name, exactly as shown in Wi-Fi settings", InputType.TYPE_CLASS_TEXT) { s -> if (s.isBlank()) "Enter a network name" else { done(s, ""); null } }
            Input.BLUETOOTH -> bluetooth(title, done)
            Input.PLACE -> choosePlace(value, done)
            Input.NFC -> nfc(done)
            Input.SHORTCUT -> shortcuts(title)
        }
    }

    private fun parseClock(s: String) = runCatching { LocalTime.parse(s) }.getOrNull()
    private fun time(start: LocalTime?, done: (LocalTime) -> Unit) {
        val t = start ?: LocalTime.of(8, 0)
        SeslTimePickerDialog(this, { _, h, m -> done(LocalTime.of(h, m)) }, t.hour, t.minute, DateFormat.is24HourFormat(this)).show()
    }

    private fun days(value: String, done: (String) -> Unit) {
        val on = BooleanArray(7) { it + 1 in Rules.days(value).orEmpty() }
        val names = (1..7).map { java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault()) }
        dialog("Days of the week").setMultiChoiceItems(names.toTypedArray(), on) { _, i, c -> on[i] = c }.setNegativeButton("Cancel", null)
            .setPositiveButton("Done") { _, _ -> if (on.none { it }) toast("Choose at least one day") else done((1..7).filter { on[it - 1] }.joinToString(",")) }.show()
    }

    private fun percent(title: String, value: Int, done: (Int) -> Unit) {
        val label = TextView(this).apply { textSize = 22f; gravity = android.view.Gravity.CENTER; setTextColor(themeColor(android.R.attr.textColorPrimary)); text = "$value%" }
        val bar = SeslSeekBar(this).apply {
            max = 100; progress = value
            setOnSeekBarChangeListener(object : SeslSeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeslSeekBar, n: Int, user: Boolean) { label.text = "$n%" }
                override fun onStartTrackingTouch(b: SeslSeekBar) = Unit
                override fun onStopTrackingTouch(b: SeslSeekBar) = Unit
            })
        }
        val box = column(label, bar)
        dialog(title, box).setNegativeButton("Cancel", null).setPositiveButton("Done") { _, _ -> done(bar.progress) }.show()
    }
    private fun column(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; v.forEach { addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }) } }

    @SuppressLint("MissingPermission")
    private fun bluetooth(title: String, done: (String, String) -> Unit) {
        if (!Needs.granted(this, Need.BLUETOOTH)) { toast("Allow Nearby devices, then choose again"); return Needs.request(this, Need.BLUETOOTH) }
        val devices = getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().map { it.address to (it.name ?: it.address) }.sortedBy { it.second }
        if (devices.isEmpty()) toast("Turn on Bluetooth and pair a device first")
        else choose(title, devices.map { it.second }) { done(devices[it].first, devices[it].second) }
    }

    private fun choosePlace(value: String, done: (String, String) -> Unit) {
        val old = Rules.place(value)
        fun field(hint: String, text: String, type: Int) = EditText(this).apply { this.hint = hint; setText(text); inputType = type }
        val decimal = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        val name = field("Name, such as Home", r.conditions.firstOrNull { it.kind == Kind.PLACE && it.value == value }?.label.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val lat = field("Latitude", old?.lat?.toString().orEmpty(), decimal)
        val lng = field("Longitude", old?.lng?.toString().orEmpty(), decimal)
        val radius = field("Radius in metres (50 to 5000)", "${old?.radius ?: 200}", InputType.TYPE_CLASS_NUMBER)
        val here = androidx.appcompat.widget.AppCompatButton(this).apply { text = "Use where I am now"; setOnClickListener { locate { a, b -> lat.setText("$a"); lng.setText("$b") } } }
        val box = androidx.core.widget.NestedScrollView(this).apply { addView(column(name, here, lat, lng, radius)) }
        val d = dialog("Place", box).setNegativeButton("Cancel", null).setPositiveButton("Done", null).show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val v = "${lat.text},${lng.text},${radius.text}"
            if (name.text.isBlank()) name.error = "Name this place"
            else if (Rules.place(v) == null) toast("Check the location and radius")
            else { d.dismiss(); done(v, name.text.toString().trim()) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun locate(found: (Double, Double) -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return grant(Need.LOCATION)
        val m = getSystemService(LocationManager::class.java)
        if (!m.isLocationEnabled) return toast("Turn on Location first")
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in m.getProviders(true) } ?: return toast("Couldn't find your location")
        toast("Finding where you are")
        val result = { l: android.location.Location? -> if (l == null) toast("Couldn't find your location. Try again") else found(l.latitude, l.longitude) }
        if (Build.VERSION.SDK_INT >= 30) m.getCurrentLocation(provider, CancellationSignal(), mainExecutor) { result(it) }
        else @Suppress("DEPRECATION") m.requestSingleUpdate(provider, object : android.location.LocationListener {
            override fun onLocationChanged(l: android.location.Location) = result(l)
            override fun onProviderEnabled(p: String) = Unit
            override fun onProviderDisabled(p: String) = Unit
            @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) = Unit
        }, mainLooper)
    }

    /** Writes a random token to a tag, so Android opens OneRoutine when it is tapped. */
    private fun nfc(done: (String, String) -> Unit) {
        val adapter = NfcAdapter.getDefaultAdapter(this) ?: return toast("This phone doesn't have NFC")
        if (!adapter.isEnabled) { toast("Turn on NFC first"); return startActivity(Intent(android.provider.Settings.ACTION_NFC_SETTINGS)) }
        val token = UUID.randomUUID().toString()
        val d = dialog("Hold a tag to your phone").setMessage("OneRoutine will set up the tag. Anything saved on it will be replaced.").setNegativeButton("Cancel", null).show()
        d.setOnDismissListener { adapter.disableReaderMode(this) }
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V
        adapter.enableReaderMode(this, { tag ->
            val problem = write(tag, NdefMessage(NdefRecord.createMime(NfcActivity.MIME, token.toByteArray())))
            runOnUiThread {
                if (problem != null) toast(problem)
                else if (d.isShowing) { d.dismiss(); ask("Name this tag", "", "Such as Bedside") { s -> done(token, s.ifBlank { "NFC tag" }); null } }
            }
        }, flags, null)
    }

    private fun write(tag: Tag, message: NdefMessage): String? = runCatching {
        val ndef = Ndef.get(tag)
        if (ndef != null) ndef.use {
            it.connect()
            when {
                !it.isWritable -> "This tag is locked. Try another"
                it.maxSize < message.toByteArray().size -> "This tag is too small. Try another"
                else -> { it.writeNdefMessage(message); null }
            }
        } else NdefFormatable.get(tag)?.use { it.connect(); it.format(message); null } ?: if (NdefFormatable.get(tag) == null) "This tag isn't supported" else null
    }.getOrElse { "Couldn't write to the tag. Hold it still and try again" }

    private fun shortcuts(title: String) {
        val found = packageManager.queryIntentActivities(Intent(Intent.ACTION_CREATE_SHORTCUT), 0).filter { it.activityInfo.exported }.sortedBy { it.loadLabel(packageManager).toString().lowercase() }
        if (found.isEmpty()) return toast("None of your apps offer shortcuts")
        choose(title, found.map { it.loadLabel(packageManager).toString() }) { i ->
            runCatching { shortcutPicker.launch(Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(ComponentName(found[i].activityInfo.packageName, found[i].activityInfo.name))) }
                .onFailure { toast("Couldn't open this shortcut") }
        }
    }
    // endregion

    companion object {
        const val ROUTINE = "routine"
        /** Set when [ROUTINE] is a draft being picked up again. */
        const val DRAFT = "is_draft"
        private const val APPS = "apps"
    }
}
