package com.superchargingpro.app

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import org.json.JSONObject

/** Records sessions and level samples, and fires the charge and temperature alarms. */
class MonitorService : Service() {

    private var lastLevel = -1
    private var lastCharging: Boolean? = null
    private var lastSampleAt = 0L
    private var lastPlugged: Boolean? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = update(Battery.read(context, intent))
    }

    private val handler = Handler(Looper.getMainLooper())

    // Screen off: show the charging screen (after a short delay so Android treats the phone as
    // idle, which is when a full-screen intent launches). Screen on while locked: show it again,
    // so pressing the power button also brings it up.
    private val screenEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (Battery.read(context).plug == "On battery") return
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                handler.removeCallbacksAndMessages(null)
                handler.postDelayed({ if (Battery.read(this@MonitorService).plug != "On battery") showChargingScreen() }, 800)
            } else {
                showChargingScreen()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        val notification = status("Monitoring battery")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
        // System broadcast: delivered even to a non-exported receiver.
        registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        registerReceiver(
            screenEvents,
            IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) },
        )
    }

    // The app was swiped away from recent apps: stop, unless the user chose to keep running.
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!Store.prefs(this).getBoolean("keep_bg", false)) stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        unregisterReceiver(receiver)
        handler.removeCallbacksAndMessages(null)
        unregisterReceiver(screenEvents)
        super.onDestroy()
    }

    private fun update(info: BatteryInfo) {
        val now = System.currentTimeMillis()
        if (info.level != lastLevel || info.charging != lastCharging || now - lastSampleAt > 900_000) {
            Store.addSample(this, Sample(now, info.level, info.charging))
            lastSampleAt = now
            val state = if (info.charging) "Charging" else "On battery"
            getSystemService(NotificationManager::class.java)
                .notify(1, status("$state · ${info.level}% · ${"%.1f".format(info.temperatureC)}°C"))
        }
        lastLevel = info.level
        lastCharging = info.charging
        val plugged = info.plug != "On battery"
        if (lastPlugged == false && plugged) showChargingScreen()
        if (lastPlugged == true && !plugged) getSystemService(NotificationManager::class.java).cancel(4)
        lastPlugged = plugged
        trackSession(info, now)
        checkAlarms(info)
    }

    // The open session is persisted so it survives the service being restarted.
    private fun trackSession(info: BatteryInfo, now: Long) {
        val prefs = Store.prefs(this)
        val open = prefs.getString("open", null)?.let { JSONObject(it) }
        val plugged = info.plug != "On battery"
        if (plugged && open == null) {
            val o = JSONObject().put("s", now).put("a", info.level)
                .put("c", info.chargeCounterMah ?: 0).put("f", 0L)
                .put("seen", now).put("b", info.level).put("last", info.chargeCounterMah ?: 0)
            prefs.edit().putString("open", o.toString()).apply()
        } else if (plugged && open != null) {
            if (info.level >= 100 && open.getLong("f") == 0L) open.put("f", now)
            open.put("seen", now).put("b", info.level).put("last", info.chargeCounterMah ?: 0)
            prefs.edit().putString("open", open.toString()).apply()
        } else if (!plugged && open != null) {
            prefs.edit().remove("open").remove("alarmed").apply()
            val start = open.getLong("s")
            // If the unplug event was missed (service was stopped), end at the last reading.
            val seen = open.getLong("seen")
            val end = if (now - seen > 1_800_000) seen else now
            if (end - start < 60_000) return
            val before = open.getInt("c")
            val after = open.getInt("last")
            val added = if (before > 0 && after > before) after - before else 0
            Store.addSession(this, Session(start, end, open.getInt("a"), open.getInt("b"), added, open.getLong("f")))
        }
    }

    /** Opens the charging screen over the lock screen when a charger is plugged in. */
    private fun showChargingScreen() {
        if (!Store.prefs(this).getBoolean("lock_screen_on", true)) return
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(PowerManager::class.java).isInteractive
        if (!locked || ChargingActivity.visible) return
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 34 && !manager.canUseFullScreenIntent()) return
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, ChargingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, "charging_screen")
            .setSmallIcon(R.drawable.ic_bolt).setContentTitle("Charging")
            .setContentText("Tap to open the charging screen")
            .setContentIntent(open).setFullScreenIntent(open, true)
            .setAutoCancel(true).setTimeoutAfter(20_000).build()
        manager.notify(4, n)
    }

    private fun checkAlarms(info: BatteryInfo) {
        val prefs = Store.prefs(this)
        val target = prefs.getInt("alarm_level", 80)
        if (prefs.getBoolean("alarm_on", false) && info.plug != "On battery" &&
            info.level >= target && !prefs.getBoolean("alarmed", false)
        ) {
            prefs.edit().putBoolean("alarmed", true).apply()
            alert(2, "Battery at ${info.level}%", "Unplug your charger to reduce battery wear.")
        }
        if (prefs.getBoolean("temp_on", true)) {
            val hot = info.temperatureC >= prefs.getInt("temp_limit", 43)
            if (hot && !prefs.getBoolean("hot", false)) {
                alert(3, "Battery is hot", "${"%.1f".format(info.temperatureC)}°C. Unplug and let the phone cool.")
                prefs.edit().putBoolean("hot", true).apply()
            } else if (!hot && info.temperatureC < prefs.getInt("temp_limit", 43) - 3) {
                prefs.edit().putBoolean("hot", false).apply()
            }
        }
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("monitor", "Battery monitor", NotificationManager.IMPORTANCE_LOW)
        )
        val alarms = NotificationChannel("alarms", "Charge and heat alarms", NotificationManager.IMPORTANCE_HIGH)
        alarms.setSound(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        )
        alarms.enableVibration(true)
        manager.createNotificationChannel(alarms)
        val screen = NotificationChannel("charging_screen", "Charging screen", NotificationManager.IMPORTANCE_HIGH)
        screen.setSound(null, null)
        screen.enableVibration(false)
        manager.createNotificationChannel(screen)
    }

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun status(text: String): Notification = Notification.Builder(this, "monitor")
        .setSmallIcon(R.drawable.ic_bolt).setContentTitle("Super Charging Pro").setContentText(text)
        .setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true).build()

    private fun alert(id: Int, title: String, text: String) {
        val n = Notification.Builder(this, "alarms")
            .setSmallIcon(R.drawable.ic_bolt).setContentTitle(title).setContentText(text)
            .setContentIntent(openApp()).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }

    companion object {
        fun sync(context: Context) {
            val intent = Intent(context, MonitorService::class.java)
            if (Store.prefs(context).getBoolean("monitor_on", true)) {
                context.startForegroundService(intent)
            } else {
                context.stopService(intent)
                Store.prefs(context).edit().remove("open").apply()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // Only restart on boot if the user chose to keep monitoring after the app is closed.
            if (Store.prefs(context).getBoolean("keep_bg", false)) MonitorService.sync(context)
        }
    }
}
