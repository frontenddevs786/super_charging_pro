package com.superchargingpro.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

class MainActivity : Activity() {

    private val tabs = listOf("home" to "Home", "check" to "Check", "history" to "History", "tools" to "Tools")
    private val titles = mapOf(
        "home" to "Super Charging Pro", "check" to "Charging check", "history" to "History",
        "tools" to "Tools", "device" to "Device information", "cpu" to "Processor",
    )
    private var screen = "home"
    private var refresh: (() -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refresh?.invoke()
            handler.postDelayed(this, 2000)
        }
    }

    private lateinit var title: TextView
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var bar: LinearLayout
    private var backCallback: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen = savedInstanceState?.getString("screen") ?: "home"

        val page = column()
        title = label("", 20f, R.color.on_accent, true)
        title.setPadding(dp(20), dp(16), dp(20), dp(16))
        title.setBackgroundColor(color(R.color.accent))
        title.setOnClickListener { if (isSubScreen()) show("tools") }
        page.addView(title)
        content = column()
        content.setPadding(dp(16), dp(12), dp(16), dp(16))
        scroll = ScrollView(this)
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val barWrap = column()
        barWrap.setBackgroundColor(color(R.color.card))
        val topLine = View(this)
        topLine.setBackgroundColor(color(R.color.line))
        barWrap.addView(topLine, LinearLayout.LayoutParams(-1, 1))
        bar = LinearLayout(this)
        barWrap.addView(bar, LinearLayout.LayoutParams(-1, dp(64)))
        page.addView(barWrap, LinearLayout.LayoutParams(-1, -2))
        setContentView(page)

        // Newer Android versions draw behind the system bars, so pad for them.
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            page.setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                insets
            }
        }

        render()
        MonitorService.sync(this)
        if (savedInstanceState == null) askNotifications()
    }

    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    fun show(name: String) {
        screen = name
        render()
        scroll.scrollTo(0, 0)
    }

    private fun isSubScreen() = screen == "device" || screen == "cpu"

    fun render() {
        title.text = (if (isSubScreen()) "←  " else "") + titles[screen]
        content.removeAllViews()
        refresh = when (screen) {
            "check" -> check(content)
            "history" -> history(content)
            "tools" -> tools(content)
            "device" -> device(content)
            "cpu" -> cpu(content)
            else -> home(content)
        }
        refresh?.invoke()

        bar.removeAllViews()
        val active = if (isSubScreen()) "tools" else screen
        for ((id, name) in tabs) {
            val tab = label(name, 13f, if (id == active) R.color.accent else R.color.muted, true)
            tab.gravity = Gravity.CENTER
            tab.isSelected = id == active
            if (id == active) tab.background = tinted(color(R.color.accent), 16, 0x1F)
            tab.setOnClickListener { show(id) }
            bar.addView(tab, LinearLayout.LayoutParams(0, -1, 1f).apply {
                setMargins(dp(6), dp(9), dp(6), dp(9))
            })
        }
        updateBack()
    }

    // Android 13+ predictive back. Registered only while there is somewhere to go back to.
    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val current = backCallback as OnBackInvokedCallback?
        if (screen != "home" && current == null) {
            val callback = OnBackInvokedCallback { goBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        } else if (screen == "home" && current != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(current)
            backCallback = null
        }
    }

    private fun goBack() = show(if (isSubScreen()) "tools" else "home")

    @Deprecated("Used below Android 13")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (screen != "home") goBack() else super.onBackPressed()
    }

    fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Not available on this device", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (screen == "history" || screen == "tools") render()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("screen", screen)
        super.onSaveInstanceState(outState)
    }
}
