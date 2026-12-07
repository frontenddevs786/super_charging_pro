package com.superchargingpro.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build

data class BatteryInfo(
    val level: Int,
    val charging: Boolean,
    val full: Boolean,
    val plug: String,
    val temperatureC: Float,
    val voltage: Float,
    val health: String,
    val technology: String,
    val currentMa: Int?,
    val chargeCounterMah: Int?,
    val minutesToFull: Long?,
    val cycles: Int?,
)

object Battery {
    fun read(context: Context, sticky: Intent? = null): BatteryInfo {
        val i = sticky ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val manager = context.getSystemService(BatteryManager::class.java)
        fun extra(name: String, default: Int = 0) = i?.getIntExtra(name, default) ?: default

        val status = extra(BatteryManager.EXTRA_STATUS)
        val plugged = extra(BatteryManager.EXTRA_PLUGGED)
        val full = status == BatteryManager.BATTERY_STATUS_FULL
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || full
        val scale = extra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val counter = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val remaining = if (Build.VERSION.SDK_INT >= 28 && charging && !full) manager.computeChargeTimeRemaining() else -1L

        return BatteryInfo(
            level = extra(BatteryManager.EXTRA_LEVEL) * 100 / scale,
            charging = charging,
            full = full,
            plug = when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "AC adapter"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                0 -> "On battery"
                else -> "External"
            },
            temperatureC = extra(BatteryManager.EXTRA_TEMPERATURE) / 10f,
            voltage = extra(BatteryManager.EXTRA_VOLTAGE) / 1000f,
            health = when (extra(BatteryManager.EXTRA_HEALTH)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                else -> "Unknown"
            },
            technology = i?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orEmpty().ifEmpty { "Unknown" },
            currentMa = Logic.currentMa(manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), charging),
            chargeCounterMah = if (counter > 0) (if (counter > 100_000) counter / 1000 else counter) else null,
            minutesToFull = if (remaining > 0) remaining / 60_000 else null,
            // "android.os.extra.CYCLE_COUNT", Android 14+
            cycles = extra("android.os.extra.CYCLE_COUNT", -1).takeIf { it > 0 },
        )
    }

    /** Factory capacity from the system power profile. Not available on every device. */
    fun designCapacity(context: Context): Int? {
        val custom = Store.prefs(context).getInt("design_mah", 0)
        if (custom > 0) return custom
        return try {
            val type = Class.forName("com.android.internal.os.PowerProfile")
            val profile = type.getConstructor(Context::class.java).newInstance(context)
            val value = type.getMethod("getBatteryCapacity").invoke(profile) as Double
            value.toInt().takeIf { it > 500 }
        } catch (e: Exception) {
            null
        }
    }
}
