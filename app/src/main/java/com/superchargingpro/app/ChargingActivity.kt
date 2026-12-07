package com.superchargingpro.app

import android.app.Activity
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextClock

/** Full-screen charging display shown over the lock screen while a charger is connected. */
class ChargingActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var refresh: (() -> Unit)? = null
    private val ticker = object : Runnable {
        override fun run() {
            refresh?.invoke()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The screen is open now, so the launching notification is no longer needed.
        getSystemService(NotificationManager::class.java).cancel(4)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val preview = intent.getBooleanExtra("preview", false)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val startedLocked = keyguard.isKeyguardLocked

        // This screen is always dark, whatever the phone's theme is.
        val night = Configuration(resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val ui = createConfigurationContext(night)

        val root = ui.column()
        root.setBackgroundColor(Color.BLACK)
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24))
        root.setOnClickListener { finish() }

        val clock = TextClock(ui).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 64f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(ui.color(R.color.text))
            gravity = Gravity.CENTER
        }
        val date = TextClock(ui).apply {
            format12Hour = "EEEE, d MMMM"
            format24Hour = "EEEE, d MMMM"
            textSize = 15f
            setTextColor(ui.color(R.color.muted))
            gravity = Gravity.CENTER
        }
        root.addView(clock, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(24) })
        root.addView(date, LinearLayout.LayoutParams(-2, -2))

        val ring = Ring(ui)
        root.addView(ring, LinearLayout.LayoutParams(ui.dp(240), ui.dp(240)).apply { topMargin = ui.dp(28) })

        val rating = ui.label("—", 28f, R.color.text, true).apply { gravity = Gravity.CENTER }
        root.addView(rating, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(20) })
        val meter = SpeedMeter(ui)
        root.addView(meter, LinearLayout.LayoutParams(ui.dp(220), ui.dp(8)).apply { topMargin = ui.dp(12) })
        val detail = ui.label("", 15f, R.color.muted).apply { gravity = Gravity.CENTER }
        root.addView(detail, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(12) })
        val remaining = ui.label("", 15f, R.color.text, true).apply { gravity = Gravity.CENTER }
        root.addView(remaining, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(4) })

        root.addView(android.view.View(ui), LinearLayout.LayoutParams(0, 0, 1f))
        root.addView(
            ui.label("Tap anywhere to close", 12f, R.color.muted).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-2, -2),
        )
        setContentView(root)

        // Newer Android versions draw behind the system bars, so pad for them.
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(i.left + ui.dp(24), i.top + ui.dp(24), i.right + ui.dp(24), i.bottom + ui.dp(24))
                insets
            }
        }

        refresh = {
            val b = Battery.read(this)
            if (!preview && b.plug == "On battery") {
                finish()
            } else if (!preview && startedLocked && !keyguard.isKeyguardLocked) {
                finish() // the phone was unlocked
            } else {
                ring.level = b.level
                ring.caption = if (b.full) "Fully charged" else if (b.charging) "⚡ Charging" else "On battery"
                val level = if (b.charging && !b.full) Logic.speedLevel(b.currentMa) else 0
                val tone = if (b.full) R.color.accent else speedColor(level)
                rating.text = when {
                    b.full -> "Full"
                    b.charging -> Logic.speedLabel(b.currentMa)
                    b.plug != "On battery" -> "Not charging"
                    else -> "Preview: plug in a charger"
                }
                rating.setTextColor(ui.color(tone))
                meter.tint = ui.color(tone)
                meter.level = level
                detail.text = when {
                    b.charging && !b.full && b.currentMa != null ->
                        "%,d mA  ·  %.1f W".format(b.currentMa, b.currentMa * b.voltage / 1000f)
                    else -> b.plug
                }
                remaining.text = b.minutesToFull?.let { "${Logic.duration(it * 60_000)} to full" } ?: ""
            }
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        getSystemService(NotificationManager::class.java).cancel(4)
    }

    override fun onStop() {
        visible = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    companion object {
        @Volatile var visible = false
    }
}
