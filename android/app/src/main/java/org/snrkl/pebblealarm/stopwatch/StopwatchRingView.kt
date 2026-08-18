package org.snrkl.pebblealarm.stopwatch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import org.snrkl.pebblealarm.R

/**
 * The stopwatch dial: a plain ring with a tick that sweeps once per minute.
 *
 * Purely decorative — it reads [progress] and draws. It holds no timing state of its own, so it
 * cannot drift away from the authoritative elapsed time in StopwatchViewModel.
 */
class StopwatchRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : View(context, attrs, defStyle) {

    /** Sweep position, 0f..1f over one minute. */
    var progress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        color = ContextCompat.getColor(context, R.color.stopwatch_ring)
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.stopwatch_tick)
    }

    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val inset = ringPaint.strokeWidth / 2f + 2f * density
        oval.set(inset, inset, width - inset, height - inset)
        canvas.drawOval(oval, ringPaint)

        // Tick sits on the ring, sweeping clockwise from 12 o'clock.
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f) - inset
        val angle = Math.toRadians((progress * 360f - 90f).toDouble())
        val tickOuter = radius + 3f * density
        val tickInner = radius - 5f * density
        canvas.drawLine(
            cx + (Math.cos(angle) * tickInner).toFloat(),
            cy + (Math.sin(angle) * tickInner).toFloat(),
            cx + (Math.cos(angle) * tickOuter).toFloat(),
            cy + (Math.sin(angle) * tickOuter).toFloat(),
            tickPaint
        )
    }
}
