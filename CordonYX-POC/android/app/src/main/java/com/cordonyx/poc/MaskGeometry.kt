package com.cordonyx.poc

import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Pixel box. right and bottom are exclusive. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

/**
 * The single source of truth for where the blocked square is.
 * The overlay asks with the size of the real screen, the masker asks with the size of the
 * captured frame. Both use fractions of the short side, so they always describe the same area.
 */
object MaskGeometry {
    /** Side of the square, as a fraction of the short side of the screen. */
    const val SIDE_FRACTION = 0.40

    /** The mask in the stream is slightly larger than what the owner was promised. */
    private const val SAFETY_FRACTION = 0.01

    /** The area the owner is told is hidden (the inside of the coloured frame). */
    fun promisedBox(width: Int, height: Int): Box {
        val side = (min(width, height) * SIDE_FRACTION).roundToInt()
        val left = (width - side) / 2
        val top = (height - side) / 2
        return Box(left, top, left + side, top + side)
    }

    /**
     * The area that is really painted over in a frame. Always contains promisedBox().
     * Edges are rounded outwards to even numbers because a colour sample in I420 covers 2x2 pixels.
     */
    fun paintedBox(width: Int, height: Int): Box {
        val p = promisedBox(width, height)
        val margin = ceil(min(width, height) * SAFETY_FRACTION).toInt() + 1
        return Box(
            left = roundDownToEven(p.left - margin).coerceAtLeast(0),
            top = roundDownToEven(p.top - margin).coerceAtLeast(0),
            right = roundUpToEven(p.right + margin).coerceAtMost(width),
            bottom = roundUpToEven(p.bottom + margin).coerceAtMost(height)
        )
    }

    private fun roundDownToEven(v: Int) = v - Math.floorMod(v, 2)
    private fun roundUpToEven(v: Int) = v + Math.floorMod(v, 2)
}
