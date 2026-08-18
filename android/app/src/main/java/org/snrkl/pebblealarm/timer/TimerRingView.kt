package org.snrkl.pebblealarm.timer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import org.snrkl.pebblealarm.R

/**
 * Countdown ring for a timer card: a full track with an arc sweeping clockwise from 12 o'clock as
 * the timer runs down.
 *
 * Stateless with respect to time — it renders whatever [progress] it is given, so it can never
 * disagree with the authoritative remaining time held in TimerRepository.
 */
class TimerRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : View(context, attrs, defStyle) {

    /**
     * Fraction of the timer still REMAINING, 0f..1f.
     *
     * A countdown is a decrementing quantity, so the ring starts full and empties. Drawing
     * elapsed-time-growing-clockwise made it read like a stopwatch.
     */
    var remaining: Float = 1f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        color = ContextCompat.getColor(context, R.color.timer_ring_track)
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.timer_ring_progress)
    }

    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = trackPaint.strokeWidth / 2f + 1f * density
        oval.set(inset, inset, width - inset, height - inset)
        canvas.drawOval(oval, trackPaint)
        // Both ends matter here, and getting it wrong once already shipped.
        //
        // The arc is anchored at 12 o'clock and drawn CLOCKWISE for the remaining fraction, so its
        // free end sits at (-90 + 360*remaining). As the timer runs down that end travels
        // 12 -> 9 -> 6 -> 3, i.e. the ring empties ANTICLOCKWISE.
        //
        // A negative sweep also starts full and shrinks, which is why the first attempt looked
        // plausible — but it anchors the other way and the gap opens clockwise instead.
        canvas.drawArc(oval, -90f, remaining * 360f, false, arcPaint)
    }
}
