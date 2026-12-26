package com.cordonyx.poc

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One plane (Y, U or V) of a video frame. */
class Plane(val data: ByteBuffer, val stride: Int)

/** Pure pixel code without Android or WebRTC classes, so it can be unit tested on the computer. */
object FrameMasker {
    // Black in I420 (limited range): brightness 16, neutral colour 128.
    private const val BLACK_Y: Byte = 16
    private const val NEUTRAL_UV: Byte = 128.toByte()

    /** Overwrites every pixel inside [box] with black. The old values are gone, not covered. */
    fun paintBlack(y: Plane, u: Plane, v: Plane, box: Box) {
        fill(y, box.left, box.top, box.right, box.bottom, BLACK_Y)
        // The colour planes have half the resolution. Round outwards.
        val left = box.left / 2
        val top = box.top / 2
        val right = (box.right + 1) / 2
        val bottom = (box.bottom + 1) / 2
        fill(u, left, top, right, bottom, NEUTRAL_UV)
        fill(v, left, top, right, bottom, NEUTRAL_UV)
    }

    private fun fill(p: Plane, left: Int, top: Int, right: Int, bottom: Int, value: Byte) {
        val row = ByteArray(right - left) { value }
        val out = p.data.duplicate()
        for (line in top until bottom) {
            out.position(line * p.stride + left)
            out.put(row)
        }
    }

    /** What phone B measured in a frame it received. */
    class Report(
        val insideMin: Int, val insideMax: Int, val insideColour: Int,
        val outsideMin: Int, val outsideMax: Int
    ) {
        /** Video compression adds a little noise, so allow a small deviation from pure black. */
        val squareIsBlack get() = insideMax <= 40 && insideColour <= 24
    }

    /** Used on phone B: measures the pixels that arrived, inside and outside the square. */
    fun inspect(y: Plane, u: Plane, v: Plane, width: Int, height: Int): Report {
        val inside = MaskGeometry.promisedBox(width, height)
        val painted = MaskGeometry.paintedBox(width, height)
        val gap = min(width, height) / 25 // skip the coloured frame around the square
        var inMin = 255; var inMax = 0; var colour = 0
        var outMin = 255; var outMax = 0

        for (row in 0 until height step 2) {
            for (col in 0 until width step 2) {
                val luma = y.data.get(row * y.stride + col).toInt() and 0xFF
                if (col >= inside.left && col < inside.right && row >= inside.top && row < inside.bottom) {
                    inMin = min(inMin, luma); inMax = max(inMax, luma)
                    val cu = u.data.get(row / 2 * u.stride + col / 2).toInt() and 0xFF
                    val cv = v.data.get(row / 2 * v.stride + col / 2).toInt() and 0xFF
                    colour = max(colour, max(abs(cu - 128), abs(cv - 128)))
                } else if (col < painted.left - gap || col >= painted.right + gap ||
                    row < painted.top - gap || row >= painted.bottom + gap
                ) {
                    outMin = min(outMin, luma); outMax = max(outMax, luma)
                }
            }
        }
        return Report(inMin, inMax, colour, outMin, outMax)
    }
}
