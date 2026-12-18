package com.visualsounds.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Choreographer
import android.view.View
import kotlin.math.min

class CueOverlay(context: Context) : View(context) {

    interface CueSource {
        fun snapshot(dest: FloatArray): Int
    }

    companion object {
        private const val RING_RADIUS_FRACTION = 0.30f
        private const val ARC_SWEEP = 24f
    }

    var source: CueSource? = null

    private val cueData = FloatArray(DspEngine.MAX_CUES * 4)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bandColors = intArrayOf(
        0xFFFF4433.toInt(),
        0xFFFFD34D.toInt(),
        0xFF4DD2FF.toInt()
    )
    private val bandWidth = floatArrayOf(22f, 14f, 10f)

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Choreographer.getInstance().postFrameCallback(callback)
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(callback)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val src = source ?: return
        val n = src.snapshot(cueData)
        if (n == 0) return

        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) * RING_RADIUS_FRACTION

        for (i in 0 until n) {
            val angle = cueData[i * 4]
            val strength = cueData[i * 4 + 1]
            val band = cueData[i * 4 + 2].toInt().coerceIn(0, 2)
            val fade = cueData[i * 4 + 3]

            ringPaint.color = bandColors[band]
            ringPaint.alpha = (255f * fade * (0.35f + 0.65f * strength)).toInt().coerceIn(0, 255)
            ringPaint.strokeWidth = bandWidth[band] * (0.6f + 0.8f * strength)

            val start = -90f + angle - ARC_SWEEP / 2f
            canvas.drawArc(
                cx - radius, cy - radius, cx + radius, cy + radius,
                start, ARC_SWEEP, false, ringPaint
            )
        }
    }
}
