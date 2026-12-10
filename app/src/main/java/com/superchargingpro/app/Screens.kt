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
    // Hero card: battery ring, plus the charger rating while a charger is connected.
    val hero = column()
    hero.background = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(color(R.color.hero_a), color(R.color.hero_b)),
    ).apply {
        cornerRadius = dp(28).toFloat()
        setStroke(dp(1).coerceAtLeast(1), color(R.color.line))
    }
    hero.setPadding(dp(16), dp(16), dp(16), dp(16))

    val ring = Ring(this)
    hero.addView(ring, LinearLayout.LayoutParams(-1, dp(220)))

    val panel = column()
    panel.background = rounded(R.color.panel, 18, R.color.line)
    panel.setPadding(dp(16), dp(14), dp(16), dp(16))
    val head = LinearLayout(this)
    head.gravity = Gravity.CENTER_VERTICAL
    val headTexts = column()
    headTexts.addView(label("CHARGER RATING", 11f, R.color.muted, true).apply { letterSpacing = 0.1f })
    val rating = label("—", 26f, R.color.text, true)
    headTexts.addView(rating)
    head.addView(headTexts, LinearLayout.LayoutParams(0, -2, 1f))
    val plugPill = label("", 12f, R.color.accent, true)
    head.addView(plugPill)
    panel.addView(head)
    val meter = SpeedMeter(this)
    panel.addView(meter, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(12) })
    val meterLabels = LinearLayout(this)
    for (name in listOf("Slow", "Medium", "Fast", "Very fast")) {
        meterLabels.addView(
            label(name, 11f, R.color.muted).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
    }
    panel.addView(meterLabels, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    val detail = label("", 13f, R.color.muted)
    detail.setPadding(0, dp(10), 0, 0)
    panel.addView(detail)
    panel.visibility = View.GONE
    hero.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

    val top = root.tiles("Time to full", "Current")
    val bottom = root.tiles("Temperature", "Voltage")
    lateinit var values: List<TextView>
    root.card {
        values = listOf("Power source", "Health", "Technology", "Design capacity", "Charge cycles").map { row(it, "—") }
    }
    val design = Battery.designCapacity(this)
    // The first tile shows "Time to full" while charging and "Time remaining" on battery.
    val timeLabel = (top[0].parent as LinearLayout).getChildAt(0) as TextView
    val estimator = DischargeEstimator()
    var drain = Logic.drainPerHour(Store.samples(this))
    var drainAt = System.currentTimeMillis()

    return {
        val b = Battery.read(this)
        ring.level = b.level
        ring.caption = when {
            b.full -> "Fully charged"
            b.charging -> "⚡ Charging"
            else -> "On battery"
        }

        val plugged = b.plug != "On battery"
        panel.visibility = if (plugged) View.VISIBLE else View.GONE
        if (plugged) {
            val level = if (b.charging && !b.full) Logic.speedLevel(b.currentMa) else 0
            val tone = if (b.full) R.color.accent else speedColor(level)
            rating.put(
                when {
                    b.full -> "Full"
                    b.charging -> Logic.speedLabel(b.currentMa)
                    else -> "Not charging"
                }
            )
            rating.setTextColor(color(tone))
            meter.tint = color(tone)
            meter.level = level
            plugPill.put(b.plug)
            plugPill.pill(color(tone))
            detail.put(
                when {
                    b.full -> "Battery is full"
                    !b.charging -> "Charger connected, not charging"
                    b.currentMa != null -> "%,d mA  ·  %.1f W".format(b.currentMa, b.currentMa * b.voltage / 1000f)
                    else -> "This device does not report charging current"
                }
            )
        }

        if (b.plug == "On battery") {
            timeLabel.put("Time remaining")
            estimator.add(b.currentMa)
            val now = System.currentTimeMillis()
            if (now - drainAt > 300_000) { drain = Logic.drainPerHour(Store.samples(this)); drainAt = now }
            val left = Logic.minutesToEmpty(b.chargeCounterMah, estimator.smoothedMa, b.level, drain)
            top[0].put(left?.let { Logic.approx(it) } ?: "Calculating…")
        } else {
            timeLabel.put("Time to full")
            estimator.reset()
            top[0].put(b.minutesToFull?.let { Logic.duration(it * 60_000) } ?: "—")
        }
        top[1].put(b.currentMa?.let { "$it mA" } ?: "Not reported")
        bottom[0].put(celsius(b.temperatureC).substringBefore(" /"))
        bottom[1].put("%.2f V".format(b.voltage))
        listOf(
            b.plug,
            b.health,
            b.technology,
            design?.let { "$it mAh" } ?: "Not reported",
            b.cycles?.toString() ?: "Not reported",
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
    root.section("CHARGING SPEED")
    root.card {
        speed = row("Rating", "—")
        current = row("Battery current", "—")
        source = row("Power source", "—")
    }
    root.section("POWER DRAIN CHECKS")
    val list = column()
    root.addView(list)
    var shown = ""
    return {
        val b = Battery.read(this)
        speed.text = if (b.full) "Full" else if (b.charging) Logic.speedLabel(b.currentMa) else "Plug in to test"
        speed.setTextColor(color(if (b.charging && !b.full) speedColor(Logic.speedLevel(b.currentMa)) else R.color.text))
        current.text = b.currentMa?.let { "$it mA" } ?: "Not reported"
        source.text = if (b.plug == "USB") "USB (a wall adapter is faster)" else b.plug

        val results = checks()
        val key = results.joinToString { it.advice }
        if (key != shown) {
            shown = key
            list.removeAllViews()
            list.card {
                for (c in results) item(
                    c.title, c.advice, if (c.ok) "✓" else "Fix",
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
    return null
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
    root.card { row("Architecture", Build.SUPPORTED_ABIS.firstOrNull() ?: "Unknown") }

    root.section("CORE ACTIVITY")
    val chart = CoreBars(this, cores)
    root.card { addView(chart, LinearLayout.LayoutParams(-1, dp(170))) }

    root.section("EACH CORE")
    val gauges = (0 until cores).map { CoreGauge(this, it) }
    gauges.chunked(2).forEach { pair ->
        val line = LinearLayout(this)
        pair.forEachIndexed { i, g ->
            line.addView(g, LinearLayout.LayoutParams(0, dp(132), 1f).apply {
                if (i == 0) rightMargin = dp(6) else leftMargin = dp(6)
            })
        }
        if (pair.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        root.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    fun read(path: String): Long? = try { File(path).readText().trim().toLong() } catch (e: Exception) { null }
    val maxKhz = (0 until cores).map { read("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq") }

    return {
        val now = (0 until cores).map { read("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq") }
        gauges.forEachIndexed { i, g -> g.update(now[i], maxKhz[i]) }
        chart.update(now.mapIndexed { i, cur -> if (cur == null || maxKhz[i] == null) null else cur.toFloat() / maxKhz[i]!! })
    }
}
