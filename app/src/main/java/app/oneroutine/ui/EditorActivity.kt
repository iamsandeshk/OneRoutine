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
import androidx.core.widget.doAfterTextChanged
import androidx.picker.app.SeslTimePickerDialog
import app.oneroutine.R
import app.oneroutine.core.*
import app.oneroutine.device.Hub
import app.oneroutine.device.Live
import app.oneroutine.device.Needs
import app.oneroutine.device.NfcActivity
import java.time.LocalTime
import java.util.Locale
import java.util.UUID

class EditorActivity : Screen() {
    private lateinit var original: Routine
    private lateinit var r: Routine
    private var section = 0 // Where the catalogue result goes: 0 if, 1 then, 2 when it ends.
    private var shortcut: ((String, String) -> Unit)? = null

    private val catalog = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = result.data?.getStringExtra(CatalogActivity.PICKED) ?: return@registerForActivityResult
        if (section == 0) {
            val c = Condition(Kind.valueOf(id))
            configure(c.kind.title, c.kind.input, c.value, Rules.choices(c.kind)) { v, l -> change { it.copy(conditions = it.conditions + c.copy(value = v, label = l)) }; request(c.kind.need) }
        } else {
            val a = Action(Act.valueOf(id))
            configure(a.act.title, a.act.input, a.value, Rules.choices(a.act)) { v, l -> setActions(section, actions(section) + a.copy(value = v, label = l)); request(a.act.need) }
        }
    }

    private val shortcutPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        @Suppress("DEPRECATION") val target = result.data?.getParcelableExtra<Intent>(Intent.EXTRA_SHORTCUT_INTENT)
        @Suppress("DEPRECATION") val name = result.data?.getStringExtra(Intent.EXTRA_SHORTCUT_NAME)
        if (target != null) shortcut?.invoke(target.toUri(Intent.URI_INTENT_SCHEME), name ?: "shortcut")
        else if (result.resultCode == RESULT_OK) toast("This app doesn't let others run its shortcuts")
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        original = Codec.routines(intent.getStringExtra(ROUTINE)!!).single()
        r = b?.getString("draft")?.let { Codec.routines(it).single() } ?: original
        section = b?.getInt("section") ?: 0
        val what = if (r.rule) "rule" else "routine"
        title(if (store.routines.any { it.id == r.id }) "Edit $what" else "Add $what", back = true)
        layoutInflater.inflate(R.layout.save_bar, bottom)
        findViewById<View>(R.id.cancel).setOnClickListener { leave() }
        findViewById<View>(R.id.save).setOnClickListener { save() }
        onBackPressedDispatcher.addCallback(this) { leave() }
        draw()
        if (b == null && r.rule && r.conditions.isEmpty()) addApp()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("draft", Codec.encodeRoutines(listOf(r))); out.putInt("section", section) }
    override fun onResume() { super.onResume(); draw() }

    private fun change(f: (Routine) -> Routine) { r = f(r); draw() }
    private fun actions(s: Int) = if (s == 1) r.actions else r.endActions
    private fun setActions(s: Int, a: List<Action>) = change { if (s == 1) it.copy(actions = a) else it.copy(endActions = a) }
    private fun request(n: Need?) { if (n != null && !Needs.granted(this, n)) grant(n) }
    private fun grant(n: Need) = SettingsActivity.explain(this, n) { title, text, action, run ->
        dialog(title).setMessage(text).setNegativeButton("Not now", null).setPositiveButton(action) { _, _ -> run() }.show()
    }
    private fun pick(s: Int) { section = s; catalog.launch(Intent(this, CatalogActivity::class.java).putExtra(CatalogActivity.CONDITIONS, s == 0)) }

    private fun leave() {
        if (r == original) return finish()
        dialog("Save your changes?").setNeutralButton("Cancel", null).setNegativeButton("Discard") { _, _ -> finish() }.setPositiveButton("Save") { _, _ -> save() }.show()
    }

    private fun save() {
        val done = r.copy(name = r.name.trim().ifEmpty { if (r.rule) Rules.ruleName(r) else "" })
        Rules.problem(done)?.let { return toast(it) }
        Hub.send(this, Signal.Edited(done.id), edit = {
            check(routines.size < 100 || routines.any { it.id == done.id }) { "You can have up to 100 routines and rules" }
            routines = if (routines.any { it.id == done.id }) routines.map { if (it.id == done.id) done else it } else routines + done
        }) { error -> if (error == null) finish() else toast(error.message ?: "Couldn't save") }
    }

    private fun draw() {
        val at = scroll.scrollY
        content.removeAllViews()
        if (r.rule) drawRule() else drawRoutine()
        scroll.post { scroll.scrollTo(0, at) }
    }

    private fun drawRule() {
        caption("When one of these is open")
        card {
            r.conditions.forEachIndexed { i, c ->
                row(Item(c.label.ifBlank { c.value }, icon = R.drawable.ic_apps, image = appIcon(c.value), status = missing(Need.USAGE), onClick = { request(Need.USAGE) },
                    onRemove = { change { it.copy(conditions = it.conditions.filterIndexed { n, _ -> n != i }) } }))
            }
            if (r.conditions.size < Rules.MAX_ITEMS) row("Add app", icon = R.drawable.ic_add) { addApp() }
        }
        caption("Use these settings")
        actionCard(1, "Add setting or action")
        card {
            row("Daily time limit", if (r.limit == 0) "No limit" else "${Rules.minutes(r.limit)} a day" + if (r.conditions.size > 1) ", shared by these apps" else "",
                status = if (r.limit == 0) "" else missing(Need.OVERLAY), onClick = { chooseLimit() })
        }
        caption("When it closes")
        if (r.actions.any { it.act.key != null }) card {
            row("Put settings back", "Settings you change yourself while it's open are left alone", checked = r.restore, onCheck = { on -> change { it.copy(restore = on) } })
        }
        actionCard(2, "Add closing action")
        caption("Name")
        card {
            row(r.name.ifBlank { Rules.ruleName(r).ifBlank { "Name" } }, "Tap to rename", if (r.conditions.size == 1) null else icon(r.icon)) { rename("Rule name") }
            // A rule for one app shows that app's own icon.
            if (r.conditions.size != 1) row("Icon", onClick = { chooseIcon() })
        }
    }

    private fun addApp() = apps("Choose an app") { id, label ->
        if (r.conditions.none { it.value == id }) change { it.copy(conditions = it.conditions + Condition(Kind.APP, id, label)) }
        request(Need.USAGE)
    }

    private fun chooseLimit() {
        val options = (listOf(0, 5, 10, 15, 30, 45, 60, 90, 120, 180) + r.limit).distinct().sorted()
        choose("Daily time limit", options.map { if (it == 0) "No limit" else Rules.minutes(it) }, options.indexOf(r.limit)) { i ->
            change { it.copy(limit = options[i]) }
            if (options[i] > 0) request(Need.OVERLAY)
        }
    }

    private fun rename(title: String) = ask(title, r.name, "Name") { s -> if (s.length !in (if (r.rule) 0 else 1)..60) "Use 1 to 60 characters" else { change { it.copy(name = s) }; null } }

    private fun drawRoutine() {
        card {
            row(r.name.ifBlank { "Name" }, if (r.name.isBlank()) "Tap to name your routine" else "Tap to rename", icon(r.icon)) {
                rename("Routine name")
            }
            row("Icon", onClick = { chooseIcon() })
        }

        caption("If")
        card {
            if (r.conditions.size > 1) row(if (r.matchAll) "All of these are true" else "Any of these is true", "Tap to change", onClick = {
                choose("Start when", listOf("All conditions are true", "Any condition is true"), if (r.matchAll) 0 else 1) { i -> change { it.copy(matchAll = i == 0) } }
            })
            r.conditions.forEachIndexed { i, c ->
                row(Rules.describe(c), icon = icon(c.kind.icon), status = missing(c.kind.need),
                    onRemove = { change { it.copy(conditions = it.conditions.filterIndexed { n, _ -> n != i }) } },
                    onLong = { conditionMenu(i, c) }) { conditionMenu(i, c) }
            }
            if (r.conditions.size < Rules.MAX_ITEMS) row("Add condition", if (r.conditions.isEmpty()) "Leave empty to start this routine by hand" else "", R.drawable.ic_add) { pick(0) }
        }

        caption("Then")
        actionCard(1, "Add action")

        caption("When it ends")
        val restores = r.actions.any { it.act.key != null }
        card {
            if (restores) row("Put settings back", "Settings you change yourself while it's on are left alone", checked = r.restore, onCheck = { on -> change { it.copy(restore = on) } })
            if (Rules.hasMoment(r)) row("Stay on for", if (r.duration == 0) "Until I stop it" else Rules.minutes(r.duration), onClick = {
                val options = listOf(1, 5, 15, 30, 60, 120, 240, 480, 0)
                choose("Stay on for", options.map { if (it == 0) "Until I stop it" else Rules.minutes(it) }, options.indexOf(r.duration)) { i -> change { it.copy(duration = options[i]) } }
            })
        }
        actionCard(2, "Add closing action")

        if (r.conditions.isNotEmpty()) {
            caption("Limits")
            card {
                row("Once a day at most", checked = r.oncePerDay, onCheck = { on -> r = r.copy(oncePerDay = on) })
                row("Wait before starting again", if (r.cooldown == 0) "No wait" else Rules.minutes(r.cooldown), onClick = {
                    val options = listOf(0, 5, 15, 30, 60, 180, 720)
                    choose("Wait before starting again", options.map { if (it == 0) "No wait" else Rules.minutes(it) }, options.indexOf(r.cooldown)) { i -> change { it.copy(cooldown = options[i]) } }
                })
            }
        }
    }

    private fun actionCard(s: Int, add: String) = card {
        actions(s).forEachIndexed { i, a ->
            row(Rules.describe(a), if (a.act.input == Input.MULTILINE) a.value.replace("\n", ", ") else "", icon(a.act.icon), status = missing(a.act.need),
                onRemove = { setActions(s, actions(s).filterIndexed { n, _ -> n != i }) }, onLong = { actionMenu(s, i, a) }) { edit(s, i, a) }
        }
        if (actions(s).size < Rules.MAX_ITEMS) row(add, icon = R.drawable.ic_add) { pick(s) }
    }

    private fun missing(n: Need?) = if (n == null || Needs.granted(this, n)) "" else "Needs ${n.title}"

    private fun conditionMenu(i: Int, c: Condition) {
        fun put(new: Condition) = change { it.copy(conditions = it.conditions.mapIndexed { n, old -> if (n == i) new else old }) }
        val items = mutableListOf<Pair<String, () -> Unit>>()
        val change = { configure(c.kind.title, c.kind.input, c.value, Rules.choices(c.kind)) { v, l -> put(c.copy(value = v, label = l)) } }
        if (c.kind.input != Input.NONE) items += "Change" to change
        if (!c.kind.moment) items += (if (c.not) "Require this to be true" else "Require this NOT to be true") to { put(c.copy(not = !c.not)) }
        if (missing(c.kind.need).isNotEmpty()) items += "Allow ${c.kind.need!!.title}" to { grant(c.kind.need) }
        if (!Rules.valid(c)) return change()
        if (items.isNotEmpty()) dialog(c.kind.title).setItems(items.map { it.first }.toTypedArray()) { _, n -> items[n].second() }.show()
    }

    private fun edit(s: Int, i: Int, a: Action) {
        if (missing(a.act.need).isNotEmpty() && Rules.valid(a)) return actionMenu(s, i, a)
        if (a.act.input != Input.NONE) configure(a.act.title, a.act.input, a.value, Rules.choices(a.act)) { v, l -> replace(s, i, a.copy(value = v, label = l)) }
    }
    private fun replace(s: Int, i: Int, a: Action) = setActions(s, actions(s).mapIndexed { n, old -> if (n == i) a else old })

    private fun actionMenu(s: Int, i: Int, a: Action) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (a.act.input != Input.NONE) items += "Change" to { configure(a.act.title, a.act.input, a.value, Rules.choices(a.act)) { v, l -> replace(s, i, a.copy(value = v, label = l)) } }
        if (i > 0) items += "Move up" to { setActions(s, actions(s).toMutableList().apply { add(i - 1, removeAt(i)) }) }
        if (i < actions(s).size - 1) items += "Move down" to { setActions(s, actions(s).toMutableList().apply { add(i + 1, removeAt(i)) }) }
        if (missing(a.act.need).isNotEmpty()) items += "Allow ${a.act.need!!.title}" to { grant(a.act.need) }
        if (items.isNotEmpty()) dialog(a.act.title).setItems(items.map { it.first }.toTypedArray()) { _, n -> items[n].second() }.show()
    }

    private fun chooseIcon() {
        val names = Icons.keys.toList()
        val grid = android.widget.GridLayout(this).apply { columnCount = 5 }
        var d: AlertDialog? = null
        for (n in names) grid.addView(android.widget.ImageButton(this).apply {
            setImageResource(icon(n)); contentDescription = n
            setBackgroundResource(if (n == r.icon) R.drawable.tile_active else android.R.color.transparent)
            setOnClickListener { change { it.copy(icon = n) }; d?.dismiss() }
        }, android.widget.GridLayout.LayoutParams().apply { width = 0; height = dp(52); columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f) })
        d = dialog("Icon", androidx.core.widget.NestedScrollView(this).apply { addView(grid) }).setNegativeButton("Cancel", null).show()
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
            Input.APP -> apps(title, done)
            Input.WIFI -> ask(title, value.ifBlank { Live.wifiName.orEmpty() }, "Network name, exactly as shown in Wi-Fi settings", InputType.TYPE_CLASS_TEXT) { s -> if (s.isBlank()) "Enter a network name" else { done(s, ""); null } }
            Input.BLUETOOTH -> bluetooth(title, done)
            Input.PLACE -> place(value, done)
            Input.NFC -> nfc(done)
            Input.SHORTCUT -> shortcuts(title, done)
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

    private fun apps(title: String, done: (String, String) -> Unit) {
        Thread {
            val list = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }.distinctBy { it.first }.filter { it.first != packageName }.sortedBy { it.second.lowercase() }
            runOnUiThread { if (!isFinishing) search(title, list, done) }
        }.start()
    }

    private fun search(title: String, all: List<Pair<String, String>>, done: (String, String) -> Unit) {
        val shown = all.toMutableList()
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, shown.map { it.second }.toMutableList())
        val list = android.widget.ListView(this).apply { this.adapter = adapter; divider = null }
        val field = EditText(this).apply {
            hint = "Search"; inputType = InputType.TYPE_CLASS_TEXT
            doAfterTextChanged { q ->
                shown.clear(); shown += all.filter { it.second.contains(q.toString().trim(), true) }
                adapter.clear(); adapter.addAll(shown.map { it.second })
            }
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(field, LinearLayout.LayoutParams(-1, -2)); addView(list, LinearLayout.LayoutParams(-1, dp(360))) }
        val d = dialog(title, box).setNegativeButton("Cancel", null).show()
        list.setOnItemClickListener { _, _, i, _ -> d.dismiss(); done(shown[i].first, shown[i].second) }
    }

    @SuppressLint("MissingPermission")
    private fun bluetooth(title: String, done: (String, String) -> Unit) {
        if (!Needs.granted(this, Need.BLUETOOTH)) { toast("Allow Nearby devices, then choose again"); return Needs.request(this, Need.BLUETOOTH) }
        val devices = getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().map { it.address to (it.name ?: it.address) }.sortedBy { it.second }
        if (devices.isEmpty()) toast("Turn on Bluetooth and pair a device first")
        else choose(title, devices.map { it.second }) { done(devices[it].first, devices[it].second) }
    }

    private fun place(value: String, done: (String, String) -> Unit) {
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

    private fun shortcuts(title: String, done: (String, String) -> Unit) {
        val found = packageManager.queryIntentActivities(Intent(Intent.ACTION_CREATE_SHORTCUT), 0).filter { it.activityInfo.exported }.sortedBy { it.loadLabel(packageManager).toString().lowercase() }
        if (found.isEmpty()) return toast("None of your apps offer shortcuts")
        choose(title, found.map { it.loadLabel(packageManager).toString() }) { i ->
            shortcut = done
            runCatching { shortcutPicker.launch(Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(ComponentName(found[i].activityInfo.packageName, found[i].activityInfo.name))) }
                .onFailure { toast("Couldn't open this shortcut") }
        }
    }
    // endregion

    companion object { const val ROUTINE = "routine" }
}
