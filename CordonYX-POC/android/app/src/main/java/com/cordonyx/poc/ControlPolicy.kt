package com.cordonyx.poc

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One finger stroke. x and y are fractions (0..1) of the picture; they alternate in [xy]. */
class Stroke(val xy: FloatArray, val durationMs: Long) {
    val size get() = xy.size / 2
    fun x(i: Int) = xy[2 * i]
    fun y(i: Int) = xy[2 * i + 1]
}

enum class Verdict { ALLOWED, INSIDE_SQUARE, INVALID }

/**
 * Decides whether the helper may perform a touch. Pure code, so it can be unit tested.
 *
 * Phone A calls this before every touch: that is the enforcement.
 * Phone B calls it too, but only to give the helper quick feedback.
 */
object ControlPolicy {
    const val MAX_POINTS = 300
    const val MAX_DURATION_MS = 10_000L

    /** [width] and [height] are the size of the screen (phone A) or of the video (phone B). */
    fun check(stroke: Stroke, width: Int, height: Int): Verdict {
        if (width <= 0 || height <= 0) return Verdict.INVALID
        if (stroke.xy.size % 2 != 0 || stroke.size !in 1..MAX_POINTS) return Verdict.INVALID
        if (stroke.durationMs !in 1..MAX_DURATION_MS) return Verdict.INVALID
        // The range check also refuses NaN and infinity.
        if (stroke.xy.any { it !in 0f..1f }) return Verdict.INVALID

        // Same box as the black square in the video: what the helper cannot see, he cannot touch.
        val box = MaskGeometry.paintedBox(width, height)
        // Check the lines between the points too, or a fast swipe could jump over the square.
        for (i in 0 until stroke.size) {
            val j = min(i + 1, stroke.size - 1)
            if (crosses(
                    box,
                    stroke.x(i).toDouble() * width, stroke.y(i).toDouble() * height,
                    stroke.x(j).toDouble() * width, stroke.y(j).toDouble() * height
                )
            ) return Verdict.INSIDE_SQUARE
        }
        return Verdict.ALLOWED
    }

    /** True if the video and the screen have the same shape and orientation. */
    fun sameShape(w1: Int, h1: Int, w2: Int, h2: Int): Boolean {
        if (w1 <= 0 || h1 <= 0 || w2 <= 0 || h2 <= 0) return false
        val a = w1.toDouble() / h1
        val b = w2.toDouble() / h2
        return abs(a - b) / max(a, b) < 0.03
    }

    /** Does the line from (x1,y1) to (x2,y2) touch the box? (Liang-Barsky clipping) */
    private fun crosses(box: Box, x1: Double, y1: Double, x2: Double, y2: Double): Boolean {
        var enter = 0.0
        var leave = 1.0
        fun clip(start: Double, delta: Double, low: Int, high: Int): Boolean {
            if (delta == 0.0) return start >= low && start <= high
            val a = (low - start) / delta
            val b = (high - start) / delta
            enter = max(enter, min(a, b))
            leave = min(leave, max(a, b))
            return enter <= leave
        }
        return clip(x1, x2 - x1, box.left, box.right) && clip(y1, y2 - y1, box.top, box.bottom)
    }
}
