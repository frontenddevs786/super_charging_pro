package com.superchargingpro.app

import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Context
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.text.InputType
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Date

private fun celsius(c: Float) = "%.1f °C / %.0f °F".format(c, c * 9 / 5 + 32)
private fun date(context: Context, time: Long) =
    DateFormat.format("d MMM, ", time).toString() + DateFormat.getTimeFormat(context).format(Date(time))

private fun TextView.put(value: String) { if (text.toString() != value) text = value }

/** Each screen fills [root] and may return a refresh function that runs every 2 seconds. */
fun MainActivity.home(root: LinearLayout): () -> Unit {
    val hero = column().apply {
        background = rounded(R.color.accent, 0)
        setPadding(dp(20), dp(18), dp(20), dp(20))
    }
    hero.addView(label("CHARGING MASTER", 18f, R.color.on_accent, true))
    val level = label("", 40f, R.color.on_accent, true).apply { gravity = Gravity.CENTER }
    hero.addView(level, LinearLayout.LayoutParams(-1, dp(82)))
    val detect = label("DETECT", 14f, R.color.accent, true).apply {
        gravity = Gravity.CENTER
        background = rounded(R.color.card, 24)
        setPadding(dp(26), dp(10), dp(26), dp(10))
        setOnClickListener { show("check") }
    }
    hero.addView(detect, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER })
    val summary = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(16), 0, 0)
    }
    val remaining = column().apply { gravity = Gravity.CENTER }
    remaining.addView(label("Remaining time", 14f, R.color.on_accent))
    val timeValue = label("—", 16f, R.color.on_accent, true)
    remaining.addView(timeValue)
    val countBox = column().apply { gravity = Gravity.CENTER }
    countBox.addView(label("Count", 14f, R.color.on_accent))
    val countValue = label("0", 16f, R.color.on_accent, true)
    countBox.addView(countValue)
    summary.addView(remaining, LinearLayout.LayoutParams(0, -2, 1f))
    summary.addView(countBox, LinearLayout.LayoutParams(0, -2, 1f))
    hero.addView(summary)
    root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

    lateinit var values: List<TextView>
    root.card {
        values = listOf(
            "Plugged in", "Temperature", "Health", "Charging current", "Voltage",
            "Capacity", "Technology", "Model",
        ).map { row(it, "—") }
    }
    val design = Battery.designCapacity(this)
    val sessions = Store.sessions(this)

    return {
        val b = Battery.read(this)
        level.put("▯  ${b.level}%")
        timeValue.put(b.minutesToFull?.let { Logic.duration(it * 60_000) } ?: "—")
        countValue.put(sessions.size.toString())
        listOf(
            b.plug,
            celsius(b.temperatureC),
            b.health,
            b.currentMa?.let { "$it mA" } ?: "—",
            "%.3f V".format(b.voltage),
            design?.let { "$it mAh" } ?: "—",
            b.technology,
            android.os.Build.MODEL,
        ).forEachIndexed { i, v -> values[i].put(v) }
    }
}

private class Check(val title: String, val advice: String, val ok: Boolean, val settings: String)

private fun Context.checks(): List<Check> {
    fun safe(block: () -> Boolean) = try { block() } catch (e: Exception) { false }
    val location = safe {
        val manager = getSystemService(LocationManager::class.java)
        if (Build.VERSION.SDK_INT >= 28) manager.isLocationEnabled
        else manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }
    val bluetooth = safe { Settings.Global.getInt(contentResolver, Settings.Global.BLUETOOTH_ON, 0) != 0 }
    val wifi = safe { getSystemService(WifiManager::class.java).isWifiEnabled }
    val sync = safe { ContentResolver.getMasterSyncAutomatically() }
    val auto = safe {
        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) ==
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }
    val saver = getSystemService(PowerManager::class.java).isPowerSaveMode
    return listOf(
        Check("Location", if (location) "On. Turn off if not needed." else "Off", !location, Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        Check("Bluetooth", if (bluetooth) "On. Turn off if not needed." else "Off", !bluetooth, Settings.ACTION_BLUETOOTH_SETTINGS),
        Check("Wi-Fi", if (wifi) "On. Fine if you are using it." else "Off", !wifi, Settings.ACTION_WIFI_SETTINGS),
        Check("Auto sync", if (sync) "On. Apps sync in the background." else "Off", !sync, Settings.ACTION_SYNC_SETTINGS),
        Check("Adaptive brightness", if (auto) "On" else "Off. A bright screen slows charging.", auto, Settings.ACTION_DISPLAY_SETTINGS),
        Check("Battery saver", if (saver) "On" else "Off. Turning it on cuts power use.", saver, Settings.ACTION_BATTERY_SAVER_SETTINGS),
    )
}

fun MainActivity.check(root: LinearLayout): () -> Unit {
    lateinit var speed: android.widget.TextView
    lateinit var current: android.widget.TextView
    lateinit var source: android.widget.TextView
    val hero = column().apply {
        background = rounded(R.color.accent, 0)
        setPadding(dp(18), dp(18), dp(18), dp(18))
    }
    val gauge = SpeedGauge(this)
    hero.addView(gauge, LinearLayout.LayoutParams(-1, dp(112)))
    speed = label("General", 24f, R.color.on_accent, true).apply { gravity = Gravity.CENTER }
    hero.addView(speed)
    current = label("Input current: —", 14f, R.color.on_accent).apply { gravity = Gravity.CENTER }
    hero.addView(current)
    source = label("Power source: —", 14f, R.color.on_accent).apply { gravity = Gravity.CENTER }
    hero.addView(source)
    root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

    root.section("POWER SAVING CHECKS")
    val list = column()
    root.addView(list)
    var shown = ""
    return {
        val b = Battery.read(this)
        speed.text = when {
            b.full -> "Fully charged"
            b.charging -> Logic.speedLabel(b.currentMa)
            else -> "On battery"
        }
        gauge.level = if (b.charging) Logic.speedLevel(b.currentMa) else 0
        current.text = "Input current: ${b.currentMa?.let { "$it mA" } ?: "Not reported"}"
        source.text = "Power source: ${if (b.plug == "USB") "USB (AC adapter is faster)" else b.plug}"

        val results = checks()
        val key = results.joinToString { it.advice }
        if (key != shown) {
            shown = key
            list.removeAllViews()
            list.card {
                for (c in results) item(
                    c.title, c.advice, if (c.ok) "✓" else "Detect",
                    if (c.ok) R.color.accent else R.color.warn
                ) { open(Intent(c.settings)) }
            }
        }
    }
}

fun MainActivity.history(root: LinearLayout): (() -> Unit)? {
    val sessions = Store.sessions(this)
    val samples = Store.samples(this)

    root.section("BATTERY LEVEL")
    root.card { addView(LevelChart(context, samples), LinearLayout.LayoutParams(-1, dp(180))) }

    val design = Battery.designCapacity(this)
    val estimate = Logic.estimatedCapacity(sessions)
    val drain = Logic.drainPerHour(samples)
    root.section("INSIGHTS")
    root.card {
        row("Estimated capacity", estimate?.let { "$it mAh" } ?: "Needs more charging")
        if (estimate != null && design != null) row("Estimated health", "${minOf(100, estimate * 100 / design)}%")
        row("Average drain", drain?.let { "%.1f%% per hour".format(it) } ?: "Collecting data")
        if (drain != null && drain > 0) row("Full battery lasts", Logic.duration((100 / drain * 3_600_000).toLong()))
        item("Design capacity", "Used for the health estimate", design?.let { "$it mAh" } ?: "Set") { askCapacity() }
    }

    root.section("CHARGING SESSIONS")
    root.card {
        if (sessions.isEmpty()) item("No sessions yet", "Plug in your charger with monitoring on.", "")
        for (s in sessions.take(50)) {
            var detail = "${date(context, s.start)} · ${Logic.duration(s.end - s.start)}"
            if (s.overchargeMs > 60_000) detail += "\nPlugged in at full for ${Logic.duration(s.overchargeMs)}"
            item("${s.startLevel}% → ${s.endLevel}%", detail, if (s.addedMah > 0) "+${s.addedMah} mAh" else "", R.color.accent)
        }
    }
    return null
}

private fun MainActivity.askCapacity() {
    val input = EditText(this)
    input.inputType = InputType.TYPE_CLASS_NUMBER
    input.hint = "e.g. 5000"
    AlertDialog.Builder(this).setTitle("Design capacity (mAh)").setView(input)
        .setPositiveButton("Save") { _, _ ->
            val v = input.text.toString().toIntOrNull()
            if (v != null && v in 500..30_000) Store.prefs(this).edit().putInt("design_mah", v).apply()
            render()
        }
        .setNegativeButton("Cancel", null).show()
}

private fun MainActivity.choose(title: String, key: String, options: List<Int>, unit: String) {
    AlertDialog.Builder(this).setTitle(title)
        .setItems(options.map { "$it$unit" }.toTypedArray()) { _, i ->
            Store.prefs(this).edit().putInt(key, options[i]).remove("alarmed").remove("hot").apply()
            MonitorService.sync(this)
            render()
        }.show()
}

fun MainActivity.tools(root: LinearLayout): (() -> Unit)? {
    val prefs = Store.prefs(this)
    fun set(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).remove("alarmed").remove("hot").apply()
        MonitorService.sync(this)
    }

    val status = LinearLayout(this).apply {
        background = rounded(R.color.accent, 0)
        setPadding(dp(10), dp(20), dp(10), dp(20))
    }
    val batteryValue = label("—", 22f, R.color.on_accent, true)
    val memoryValue = label("—", 22f, R.color.on_accent, true)
    val temperatureValue = label("—", 22f, R.color.on_accent, true)
    listOf("Battery" to batteryValue, "Free RAM" to memoryValue, "Temperature" to temperatureValue).forEach { (name, value) ->
        val stat = column().apply {
            gravity = Gravity.CENTER
            addView(value.apply { gravity = Gravity.CENTER })
            addView(label(name, 12f, R.color.on_accent).apply { gravity = Gravity.CENTER })
        }
        status.addView(stat, LinearLayout.LayoutParams(0, -2, 1f))
    }
    root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

    root.section("QUICK TOOLS")
    val shortcuts = listOf(
        Triple("⚡", "Charging check", "check"), Triple("◷", "Charging history", "history"),
        Triple("▣", "Device info", "device"), Triple("◉", "Processor", "cpu"),
    )
    shortcuts.chunked(3).forEach { group ->
        val row = LinearLayout(this)
        group.forEachIndexed { index, (icon, name, destination) ->
            val tile = column().apply {
                gravity = Gravity.CENTER
                background = rounded(R.color.card, 8, R.color.line)
                setPadding(dp(8), dp(14), dp(8), dp(14))
                addView(label(icon, 24f, R.color.accent, true).apply { gravity = Gravity.CENTER })
                addView(label(name, 12f, R.color.text).apply { gravity = Gravity.CENTER })
                setOnClickListener { show(destination) }
            }
            row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) leftMargin = dp(8)
            })
        }
        while (row.childCount < 3) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    root.section("ALARMS")
    root.card {
        toggle("Charge alarm", prefs.getBoolean("alarm_on", false)) { set("alarm_on", it); if (it) askNotifications() }
        item("Alarm level", "", "${prefs.getInt("alarm_level", 80)}%") {
            choose("Alarm level", "alarm_level", listOf(70, 75, 80, 85, 90, 95, 100), "%")
        }
        toggle("High temperature alert", prefs.getBoolean("temp_on", true)) { set("temp_on", it) }
        item("Temperature limit", "", "${prefs.getInt("temp_limit", 43)} °C") {
            choose("Temperature limit", "temp_limit", listOf(40, 43, 45, 48), " °C")
        }
    }
    root.section("LOCK SCREEN")
    root.card {
        val lockOn = prefs.getBoolean("lock_screen_on", true)
        toggle("Show charging screen when locked", lockOn) {
            prefs.edit().putBoolean("lock_screen_on", it).apply()
            if (it) askNotifications()
            render()
        }
        item("Plug in while locked", "Shows rating, speed and time to full. Needs background monitoring.", "")
        if (lockOn && Build.VERSION.SDK_INT >= 34 &&
            !getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        ) {
            item("Allow full-screen display", "Android needs this to show over the lock screen", "Allow", R.color.warn) {
                open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            }
        }
        item("Preview charging screen", "See how it looks now") {
            open(Intent(context, ChargingActivity::class.java).putExtra("preview", true))
        }
    }
    root.section("MONITORING")
    root.card {
        toggle("Background monitoring", prefs.getBoolean("monitor_on", true)) { set("monitor_on", it) }
        toggle("Keep running after app is closed", prefs.getBoolean("keep_bg", false)) {
            prefs.edit().putBoolean("keep_bg", it).apply()
        }
        item("Needed for history, alarms and lock screen", "Runs while the app is open or minimized. Turn on the option above to keep it running after you close the app.", "")
    }
    root.section("DEVICE")
    root.card {
        item("Device information", "Model, Android, display, memory") { show("device") }
        item("Processor", "Cores and live frequency") { show("cpu") }
    }
    root.section("DATA")
    root.card {
        item("Clear history", "All data stays on this phone") {
            AlertDialog.Builder(context).setTitle("Clear all history?")
                .setPositiveButton("Clear") { _, _ -> Store.clear(context); render() }
                .setNegativeButton("Cancel", null).show()
        }
    }
    return {
        val b = Battery.read(this)
        batteryValue.put("${b.level}%")
        val memory = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        memoryValue.put(Formatter.formatFileSize(this, memory.availMem))
        temperatureValue.put(celsius(b.temperatureC).substringBefore(" /"))
    }
}

fun MainActivity.device(root: LinearLayout): (() -> Unit)? {
    val memory = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    val disk = StatFs(Environment.getDataDirectory().path)
    val screen = resources.displayMetrics
    fun size(v: Long) = Formatter.formatFileSize(this, v)
    root.card {
        row("Manufacturer", Build.MANUFACTURER)
        row("Model", Build.MODEL)
        row("Android", Build.VERSION.RELEASE)
        row("API level", Build.VERSION.SDK_INT.toString())
        row("Security patch", Build.VERSION.SECURITY_PATCH)
        row("Hardware", Build.HARDWARE)
        row("Resolution", "${screen.widthPixels} × ${screen.heightPixels} (app area)")
        row("Density", "${screen.densityDpi} dpi")
        row("RAM free", "${size(memory.availMem)} of ${size(memory.totalMem)}")
        row("Storage free", "${size(disk.availableBytes)} of ${size(disk.totalBytes)}")
    }
    return null
}

fun MainActivity.cpu(root: LinearLayout): () -> Unit {
    val cores = Runtime.getRuntime().availableProcessors()
    fun counters(): List<LongArray> = try {
        File("/proc/stat").readLines()
            .filter { it.startsWith("cpu") && it.getOrNull(3)?.isDigit() == true }
            .map { line -> line.trim().split(Regex("\\s+")).drop(1).mapNotNull(String::toLongOrNull).toLongArray() }
    } catch (_: Exception) { emptyList() }

    val frequency = label("CPU Frequency: —", 15f)
    val charts = (0 until cores).map { CpuUsageChart(this) }
    val histories = List(cores) { mutableListOf<Float>() }
    var previous = counters()
    root.card {
        addView(frequency)
        row("CPU Cores", cores.toString())
        row("Architecture", Build.SUPPORTED_ABIS.firstOrNull() ?: "Unknown")
    }
    root.section("CPU USAGE")
    charts.chunked(2).forEachIndexed { rowIndex, group ->
        val gridRow = LinearLayout(this)
        group.forEachIndexed { columnIndex, chart ->
            val core = rowIndex * 2 + columnIndex
            val tile = column().apply {
                background = rounded(R.color.card, 8, R.color.line)
                setPadding(dp(8), dp(8), dp(8), dp(4))
                addView(label("CPU Core $core", 13f, R.color.text, true))
                addView(chart, LinearLayout.LayoutParams(-1, dp(126)))
            }
            gridRow.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (columnIndex > 0) leftMargin = dp(8)
            })
        }
        if (group.size == 1) gridRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        root.addView(gridRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }
    return {
        val now = counters()
        for (i in 0 until minOf(cores, previous.size, now.size)) {
            val old = previous[i]
            val current = now[i]
            val oldTotal = old.sum()
            val newTotal = current.sum()
            val delta = newTotal - oldTotal
            if (delta > 0) {
                val oldIdle = old.getOrElse(3) { 0L } + old.getOrElse(4) { 0L }
                val newIdle = current.getOrElse(3) { 0L } + current.getOrElse(4) { 0L }
                histories[i].add(((delta - (newIdle - oldIdle)) * 100f / delta).coerceIn(0f, 100f))
                if (histories[i].size > 48) histories[i].removeAt(0)
                charts[i].points = histories[i].toList()
            }
        }
        previous = now
        val frequencies = (0 until cores).mapNotNull { i ->
            try { File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq").readText().trim().toLong() }
            catch (_: Exception) { null }
        }
        frequency.text = if (frequencies.isEmpty()) "CPU Frequency: Not available"
        else "CPU Frequency: ${frequencies.min() / 1000}–${frequencies.max() / 1000} MHz"
    }
}
