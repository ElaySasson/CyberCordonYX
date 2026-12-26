package com.cordonyx.poc

import java.nio.ByteBuffer
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskTest {
    private val sizes = listOf(576 to 1280, 1280 to 576, 590 to 1280, 720 to 1280, 1079 to 2399, 801 to 1280)

    /** A frame laid out like WebRTC does it: rows of U and V share one block of memory. */
    private class TestFrame(val w: Int, val h: Int, seed: Long) {
        val stride = (w + 7) / 8 * 8
        val bytes = ByteArray(stride * (h + (h + 1) / 2)).also { Random(seed).nextBytes(it) }
        private fun from(offset: Int): ByteBuffer =
            (ByteBuffer.wrap(bytes).position(offset) as ByteBuffer).slice()
        val y = Plane(from(0), stride)
        val u = Plane(from(stride * h), stride)
        val v = Plane(from(stride * h + stride / 2), stride)
        fun mask() = FrameMasker.paintBlack(y, u, v, MaskGeometry.paintedBox(w, h))
    }

    @Test fun paintedAreaContainsThePromisedArea() {
        for ((w, h) in sizes) {
            val promised = MaskGeometry.promisedBox(w, h)
            val painted = MaskGeometry.paintedBox(w, h)
            assertTrue(painted.left < promised.left && painted.top < promised.top)
            assertTrue(painted.right > promised.right && painted.bottom > promised.bottom)
        }
    }

    @Test fun squareIsCentredAnd40PercentOfTheShortSide() {
        assertEquals(Box(324, 984, 756, 1416), MaskGeometry.promisedBox(1080, 2400))
    }

    /** The key security test: the output must not depend on what was under the square. */
    @Test fun differentHiddenContentGivesIdenticalFrames() {
        for ((w, h) in sizes) {
            val first = TestFrame(w, h, 1)
            val second = TestFrame(w, h, 1)
            // Change everything under the promised square in the second frame.
            val p = MaskGeometry.promisedBox(w, h)
            for (row in p.top until p.bottom) for (col in p.left until p.right) {
                invert(second.y, row, col)
                invert(second.u, row / 2, col / 2)
                invert(second.v, row / 2, col / 2)
            }
            assertFalse(first.bytes.contentEquals(second.bytes))
            first.mask()
            second.mask()
            assertArrayEquals(first.bytes, second.bytes)
        }
    }

    @Test fun pixelsOutsideTheSquareAreUntouched() {
        for ((w, h) in sizes) {
            val original = TestFrame(w, h, 7)
            val masked = TestFrame(w, h, 7).also { it.mask() }
            val b = MaskGeometry.paintedBox(w, h)
            for (row in 0 until h) for (col in 0 until w) {
                if (row in b.top until b.bottom && col in b.left until b.right) continue
                assertEquals(get(original.y, row, col), get(masked.y, row, col))
                assertEquals(get(original.u, row / 2, col / 2), get(masked.u, row / 2, col / 2))
                assertEquals(get(original.v, row / 2, col / 2), get(masked.v, row / 2, col / 2))
            }
        }
    }

    /** Shows that the check on phone B can really fail and not only pass. */
    @Test fun inspectDetectsAMissingMask() {
        for ((w, h) in sizes) {
            val f = TestFrame(w, h, 3)
            assertFalse(FrameMasker.inspect(f.y, f.u, f.v, w, h).squareIsBlack)
            f.mask()
            assertTrue(FrameMasker.inspect(f.y, f.u, f.v, w, h).squareIsBlack)
        }
    }

    private fun get(p: Plane, row: Int, col: Int) = p.data.get(row * p.stride + col)
    private fun invert(p: Plane, row: Int, col: Int) {
        val i = row * p.stride + col
        p.data.put(i, (p.data.get(i).toInt() xor 0x55).toByte())
    }
}
