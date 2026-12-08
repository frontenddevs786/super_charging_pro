package com.superchargingpro.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.DashPathEffect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun Context.color(id: Int) = resources.getColor(id, theme)

fun Context.label(
    text: String, size: Float = 15f, colorId: Int = R.color.text, bold: Boolean = false,
) = TextView(this).also {
    it.text = text
    it.textSize = size
    it.setTextColor(color(colorId))
    if (bold) it.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun Context.rounded(colorId: Int, radius: Int, strokeId: Int? = null) = GradientDrawable().apply {
    setColor(color(colorId))
    cornerRadius = dp(radius).toFloat()
    if (strokeId != null) setStroke(dp(1).coerceAtLeast(1), color(strokeId))
}

/** A soft, translucent fill in the given colour. */
fun Context.tinted(colorInt: Int, radius: Int, alpha: Int = 0x26) = GradientDrawable().apply {
    setColor((colorInt and 0x00FFFFFF) or (alpha shl 24))
    cornerRadius = dp(radius).toFloat()
}

/** Turns a TextView into a small rounded badge in [colorInt]. */
fun TextView.pill(colorInt: Int) {
    setTextColor(colorInt)
    background = context.tinted(colorInt, 20)
    setPadding(context.dp(12), context.dp(5), context.dp(12), context.dp(5))
}

fun speedColor(level: Int) = when (level) {
    1 -> R.color.warn
    2 -> R.color.info
    3 -> R.color.accent
    4 -> R.color.boost
    else -> R.color.muted
}

fun LinearLayout.card(build: LinearLayout.() -> Unit): LinearLayout {
    val c = context.column()
    c.background = context.rounded(R.color.card, 10, R.color.line)
    c.setPadding(context.dp(18), context.dp(6), context.dp(18), context.dp(6))
    c.build()
    addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
    return c
}

fun LinearLayout.section(title: String) {
    val t = context.label(title, 12f, R.color.muted, true)
    t.letterSpacing = 0.1f
    t.setPadding(context.dp(6), context.dp(12), 0, context.dp(8))
    addView(t)
}

private fun LinearLayout.divider() {
    if (childCount == 0) return
    val line = View(context)
    line.setBackgroundColor(context.color(R.color.line))
    addView(line, LinearLayout.LayoutParams(-1, 1))
}

/** A label/value line. Returns the value view so it can be refreshed. */
fun LinearLayout.row(name: String, value: String): TextView {
    divider()
    val r = LinearLayout(context)
    r.gravity = Gravity.CENTER_VERTICAL
    r.minimumHeight = context.dp(48)
    r.addView(context.label(name, 15f, R.color.muted), LinearLayout.LayoutParams(0, -2, 1f))
    val v = context.label(value, 15f, R.color.text, true)
    v.gravity = Gravity.END
    v.setTextIsSelectable(true)
    r.addView(v, LinearLayout.LayoutParams(0, -2, 1.3f))
    addView(r)
    return v
}

fun LinearLayout.item(
    title: String, subtitle: String, trailing: String = "›",
    trailingColor: Int = R.color.muted, onClick: (() -> Unit)? = null,
) {
    divider()
    val r = LinearLayout(context)
    r.gravity = Gravity.CENTER_VERTICAL
    r.setPadding(0, context.dp(12), 0, context.dp(12))
    val texts = context.column()
    texts.addView(context.label(title, 15f, R.color.text, true))
    if (subtitle.isNotEmpty()) texts.addView(context.label(subtitle, 13f, R.color.muted))
    r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
    r.addView(context.label(trailing, 14f, trailingColor, true).apply { setPadding(context.dp(12), 0, 0, 0) })
    if (onClick != null) {
        r.background = RippleDrawable(ColorStateList.valueOf(context.color(R.color.line)), null, context.rounded(R.color.card, 8))
        r.setOnClickListener { onClick() }
    }
    addView(r)
}

/** Two side-by-side stat tiles. Returns the value views so they can be refreshed. */
fun LinearLayout.tiles(first: String, second: String): List<TextView> {
    val row = LinearLayout(context)
    val values = mutableListOf<TextView>()
    listOf(first, second).forEachIndexed { i, name ->
        val tile = context.column()
        tile.background = context.rounded(R.color.card, 18, R.color.line)
        tile.setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
        tile.addView(context.label(name, 12f, R.color.muted))
        val value = context.label("—", 19f, R.color.text, true)
        value.setPadding(0, context.dp(4), 0, 0)
        tile.addView(value)
        values += value
        row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
            if (i == 0) rightMargin = context.dp(6) else leftMargin = context.dp(6)
        })
    }
    addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
    return values
}

fun LinearLayout.toggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    divider()
    val s = Switch(context)
    s.text = title
    s.textSize = 15f
    s.setTextColor(context.color(R.color.text))
    s.isChecked = checked
    s.minHeight = context.dp(52)
    s.setOnCheckedChangeListener { _, value -> onChange(value) }
    addView(s, LinearLayout.LayoutParams(-1, -2))
}

/** Circular battery level indicator with a gradient arc. */
class Ring(context: Context) : View(context) {
    var level = 0
        set(value) { field = value; contentDescription = "Battery $value percent"; invalidate() }
    var caption = ""
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val stroke = context.dp(14).toFloat()
        val size = minOf(width, height) - stroke
        val cx = width / 2f
        val cy = height / 2f
        val box = RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = context.color(R.color.track)
        canvas.drawOval(box, paint)

        if (level > 0) {
            if (level <= 15) {
                paint.color = context.color(R.color.warn)
            } else {
                paint.shader = SweepGradient(
                    cx, cy,
                    intArrayOf(context.color(R.color.accent2), context.color(R.color.accent)),
                    floatArrayOf(0f, (level / 100f).coerceIn(0.02f, 1f)),
                )
            }
            canvas.save()
            canvas.rotate(-90f, cx, cy)
            canvas.drawArc(box, 0f, level * 3.6f, false, paint)
            canvas.restore()
            paint.shader = null
        }

        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.color = context.color(R.color.on_accent)
        paint.textSize = size * 0.27f
        paint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        canvas.drawText("$level%", cx, cy + size * 0.06f, paint)
        paint.color = context.color(R.color.muted)
        paint.textSize = size * 0.075f
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        canvas.drawText(caption, cx, cy + size * 0.21f, paint)
    }
}

/** Four-step charging speed meter: slow, medium, fast, very fast. */
class SpeedMeter(context: Context) : View(context) {
    var level = 0
        set(value) { field = value; invalidate() }
    var tint = 0
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val gap = context.dp(6).toFloat()
        val w = (width - gap * 3) / 4f
        val r = height / 2f
        for (i in 0 until 4) {
            paint.color = if (i < level) tint else context.color(R.color.line)
            val x = i * (w + gap)
            canvas.drawRoundRect(RectF(x, 0f, x + w, height.toFloat()), r, r, paint)
        }
    }
}

/** Dashed half-circle used as the charging-check speed dial. */
class SpeedGauge(context: Context) : View(context) {
    var level = 0
        set(value) { field = value.coerceIn(0, 4); invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        val stroke = context.dp(5).toFloat()
        val box = RectF(stroke, stroke, width - stroke, height * 1.75f)
        paint.strokeWidth = stroke
        paint.pathEffect = DashPathEffect(floatArrayOf(context.dp(8).toFloat(), context.dp(6).toFloat()), 0f)
        paint.color = context.color(R.color.on_accent)
        canvas.drawArc(box, 190f, 160f, false, paint)
        if (level > 0) {
            paint.color = context.color(R.color.accent2)
            canvas.drawArc(box, 190f, 40f * level, false, paint)
        }
        paint.pathEffect = null
    }
}

/** Compact 0–100% utilization graph for a single processor core. */
class CpuUsageChart(context: Context) : View(context) {
    var points: List<Float> = emptyList()
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val left = context.dp(26).toFloat()
        val right = (width - context.dp(6)).toFloat()
        val top = context.dp(6).toFloat()
        val bottom = (height - context.dp(18)).toFloat()
        paint.textSize = context.dp(9).toFloat()
        paint.strokeWidth = context.dp(1).toFloat()
        paint.color = context.color(R.color.line)
        for (percent in 0..100 step 20) {
            val y = bottom - (bottom - top) * percent / 100f
            canvas.drawLine(left, y, right, y, paint)
            paint.color = context.color(R.color.muted)
            canvas.drawText("$percent%", 0f, y + context.dp(3), paint)
            paint.color = context.color(R.color.line)
        }
        if (points.isEmpty()) return
        val xStep = (right - left) / maxOf(points.size - 1, 1)
        val line = Path().apply {
            moveTo(left, bottom)
            points.forEachIndexed { index, value ->
                val x = left + index * xStep
                val y = bottom - (bottom - top) * value.coerceIn(0f, 100f) / 100f
                lineTo(x, y)
            }
            lineTo(right, bottom)
            close()
        }
        paint.color = context.color(R.color.accent2)
        paint.alpha = 48
        paint.style = Paint.Style.FILL
        canvas.drawPath(line, paint)
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2).toFloat()
        canvas.drawPath(line, paint)
        paint.style = Paint.Style.FILL
    }
}

/** Battery level over the last 24 hours. Breaks the line where there is no data. */
class LevelChart(context: Context, private val samples: List<Sample>) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val left = context.dp(34).toFloat()
        val bottom = height - context.dp(20).toFloat()
        val top = context.dp(8).toFloat()
        val right = width - context.dp(4).toFloat()
        paint.textSize = context.dp(11).toFloat()
        for (p in 0..100 step 25) {
            val y = bottom - (bottom - top) * p / 100
            paint.style = Paint.Style.FILL
            paint.color = context.color(R.color.line)
            canvas.drawRect(left, y, right, y + 1, paint)
            paint.color = context.color(R.color.muted)
            canvas.drawText("$p", 0f, y + context.dp(4), paint)
        }
        canvas.drawText("24h ago", left, height - 4f, paint)
        canvas.drawText("Now", right - paint.measureText("Now"), height - 4f, paint)

        val now = System.currentTimeMillis()
        val from = now - 86_400_000L
        val path = Path()
        var previous = 0L
        for (s in samples.filter { it.time >= from }) {
            val x = left + (right - left) * (s.time - from) / 86_400_000f
            val y = bottom - (bottom - top) * s.level / 100f
            if (previous == 0L || s.time - previous > 3_600_000) path.moveTo(x, y) else path.lineTo(x, y)
            previous = s.time
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2).toFloat()
        paint.color = context.color(R.color.accent)
        canvas.drawPath(path, paint)
    }
}
