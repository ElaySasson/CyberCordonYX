package com.cordonyx.poc

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Phone B: records one finger from touch to release and reports it as one Stroke.
 * Sending the whole stroke at once lets phone A check the complete path before anything happens.
 */
class StrokeRecorder(
    private val onStroke: (Stroke) -> Unit,
    private val onSecondFinger: () -> Unit
) : View.OnTouchListener {
    private val points = ArrayList<Float>()
    private var recording = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (view.width == 0 || view.height == 0) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                points.clear()
                recording = true
                add(view, event.x, event.y, always = true)
            }
            MotionEvent.ACTION_MOVE -> if (recording) {
                for (i in 0 until event.historySize) {
                    add(view, event.getHistoricalX(i), event.getHistoricalY(i), always = false)
                }
                add(view, event.x, event.y, always = false)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (recording) {
                recording = false
                onSecondFinger()
            }
            MotionEvent.ACTION_CANCEL -> recording = false
            MotionEvent.ACTION_UP -> if (recording) {
                recording = false
                val ms = (event.eventTime - event.downTime).coerceIn(40, ControlPolicy.MAX_DURATION_MS)
                onStroke(Stroke(points.toFloatArray(), ms))
            }
        }
        return true
    }

    /** Skips tiny movements, so a tap stays one point and long strokes stay small. */
    private fun add(view: View, x: Float, y: Float, always: Boolean) {
        val fx = (x / view.width).coerceIn(0f, 1f)
        val fy = (y / view.height).coerceIn(0f, 1f)
        val n = points.size
        val moved = always || abs(fx - points[n - 2]) > MIN_STEP || abs(fy - points[n - 1]) > MIN_STEP
        if (moved && n < 2 * ControlPolicy.MAX_POINTS) {
            points.add(fx)
            points.add(fy)
        }
    }

    private companion object {
        const val MIN_STEP = 0.01f
    }
}
