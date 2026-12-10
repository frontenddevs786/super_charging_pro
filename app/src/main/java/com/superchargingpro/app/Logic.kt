package com.superchargingpro.app

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure logic with no Android dependencies, so it can be unit tested. */
object Logic {
    /** Devices report current in µA or mA, with either sign. Returns mA, positive while charging. */
    fun currentMa(raw: Long, charging: Boolean): Int? {
        if (raw == 0L || raw == Long.MIN_VALUE || raw == Int.MIN_VALUE.toLong()) return null
        val magnitude = abs(raw)
        val ma = (if (magnitude > 20_000) magnitude / 1000 else magnitude).toInt()
        return if (charging) ma else -ma
    }

    /** 0 = none, 1 = slow, 2 = medium, 3 = fast, 4 = very fast. */
    fun speedLevel(ma: Int?): Int = when {
        ma == null || ma <= 0 -> 0
        ma < 500 -> 1
        ma < 1500 -> 2
        ma < 3000 -> 3
        else -> 4
    }

    fun speedLabel(ma: Int?): String = when {
        ma == null -> "Unavailable"
        ma <= 0 -> "Not charging"
        else -> listOf("", "Slow", "Medium", "Fast", "Very fast")[speedLevel(ma)]
    }

    fun duration(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = s % 3600 / 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s % 60}s"
            else -> "${s}s"
        }
    }

    /** Rounded hours/minutes for estimates, e.g. "~5h 20m" or "~42m". Never shows seconds. */
    fun approx(minutes: Long): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 -> "~${h}h ${m}m"
            else -> "~${minutes.coerceAtLeast(1)}m"
        }
    }

    /**
     * Minutes of battery left while unplugged. Blends two estimates, since either can be missing:
     * live (charge left / smoothed current) and history (level / average drain per hour).
     */
    fun minutesToEmpty(chargeMah: Int?, smoothedMa: Double?, level: Int, drainPerHour: Double?): Long? {
        val live = if (chargeMah != null && chargeMah > 0 && smoothedMa != null && smoothedMa > 20.0)
            chargeMah / smoothedMa * 60.0 else null
        val history = if (drainPerHour != null && drainPerHour > 0.1) level / drainPerHour * 60.0 else null
        val minutes = when {
            live != null && history != null -> (live + history) / 2
            else -> live ?: history
        } ?: return null
        return minutes.toLong().takeIf { it in 1..(7 * 24 * 60) }
    }

    /** Full capacity estimated from charge-counter gain. Needs 10%+ gained in total to be meaningful. */
    fun estimatedCapacity(sessions: List<Session>): Int? {
        val usable = sessions.filter { it.addedMah > 0 && it.endLevel - it.startLevel >= 5 }
        val percent = usable.sumOf { it.endLevel - it.startLevel }
        if (percent < 10) return null
        return (usable.sumOf { it.addedMah } * 100.0 / percent).roundToInt()
    }

    /** Average discharge in % per hour. Gaps over 2 h and charging intervals are ignored. */
    fun drainPerHour(samples: List<Sample>): Double? {
        var drop = 0
        var time = 0L
        samples.zipWithNext { a, b ->
            val dt = b.time - a.time
            if (!a.charging && !b.charging && dt in 1..7_200_000L && b.level <= a.level) {
                drop += a.level - b.level
                time += dt
            }
        }
        if (time < 1_800_000L) return null
        return drop * 3_600_000.0 / time
    }
}

/** Smooths the noisy instantaneous discharge current. Call [reset] when a charger is connected. */
class DischargeEstimator(private val alpha: Double = 0.1) {
    var smoothedMa: Double? = null
        private set

    fun add(currentMa: Int?) {
        val draw = currentMa?.takeIf { it < 0 }?.let { -it.toDouble() } ?: return
        smoothedMa = smoothedMa?.let { it + alpha * (draw - it) } ?: draw
    }

    fun reset() { smoothedMa = null }
}

data class Session(
    val start: Long,
    val end: Long,
    val startLevel: Int,
    val endLevel: Int,
    val addedMah: Int,
    val fullAt: Long = 0L,
) {
    val overchargeMs: Long get() = if (fullAt > 0) end - fullAt else 0L
}

data class Sample(val time: Long, val level: Int, val charging: Boolean)
