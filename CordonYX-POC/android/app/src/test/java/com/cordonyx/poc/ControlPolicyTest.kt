package com.cordonyx.poc

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlPolicyTest {
    private val w = 1920
    private val h = 1200
    private fun check(vararg xy: Float, ms: Long = 100) = ControlPolicy.check(Stroke(xy, ms), w, h)

    @Test fun tapInsideIsBlockedAndOutsideIsAllowed() {
        assertEquals(Verdict.INSIDE_SQUARE, check(0.5f, 0.5f))
        assertEquals(Verdict.ALLOWED, check(0.1f, 0.5f))
        assertEquals(Verdict.ALLOWED, check(0.5f, 0.05f))
    }

    @Test fun everyPixelOfThePromisedSquareIsBlocked() {
        val p = MaskGeometry.promisedBox(w, h)
        for (x in p.left..p.right step 3) for (y in p.top..p.bottom step 3) {
            assertEquals(Verdict.INSIDE_SQUARE, check(x / w.toFloat(), y / h.toFloat()))
        }
    }

    @Test fun swipesThatTouchTheSquareAreBlocked() {
        assertEquals("over it", Verdict.INSIDE_SQUARE, check(0.05f, 0.5f, 0.95f, 0.5f))
        assertEquals("into it", Verdict.INSIDE_SQUARE, check(0.05f, 0.5f, 0.5f, 0.5f))
        assertEquals("out of it", Verdict.INSIDE_SQUARE, check(0.5f, 0.5f, 0.05f, 0.5f))
        assertEquals("diagonal", Verdict.INSIDE_SQUARE, check(0.05f, 0.05f, 0.95f, 0.95f))
        assertEquals("beside it", Verdict.ALLOWED, check(0.1f, 0.9f, 0.1f, 0.1f))
        assertEquals("around it", Verdict.ALLOWED, check(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f))
    }

    /** Compares with a slow but obviously correct method: walk along the line in tiny steps. */
    @Test fun randomSwipesNeverSlipThrough() {
        val random = Random(5)
        val box = MaskGeometry.paintedBox(w, h)
        var blocked = 0
        repeat(20_000) {
            val xy = FloatArray(4) { random.nextFloat() }
            val touches = (0..1000).any { i ->
                val t = i / 1000.0
                val x = (xy[0] + (xy[2] - xy[0]) * t) * w
                val y = (xy[1] + (xy[3] - xy[1]) * t) * h
                x >= box.left && x <= box.right && y >= box.top && y <= box.bottom
            }
            if (touches) {
                blocked++
                assertEquals(Verdict.INSIDE_SQUARE, ControlPolicy.check(Stroke(xy, 100), w, h))
            }
        }
        assertTrue(blocked > 1000)
    }

    @Test fun nonsenseIsRefused() {
        assertEquals(Verdict.INVALID, check())
        assertEquals(Verdict.INVALID, check(0.1f))
        assertEquals(Verdict.INVALID, check(Float.NaN, 0.1f))
        assertEquals(Verdict.INVALID, check(-0.1f, 0.1f))
        assertEquals(Verdict.INVALID, check(0.1f, Float.POSITIVE_INFINITY))
        assertEquals(Verdict.INVALID, check(0.1f, 0.1f, ms = 0))
        assertEquals(Verdict.INVALID, check(0.1f, 0.1f, ms = 60_000))
        assertEquals(Verdict.INVALID, check(*FloatArray(2 * ControlPolicy.MAX_POINTS + 2)))
    }

    @Test fun touchesOnARotatedPictureAreNoticed() {
        assertTrue(ControlPolicy.sameShape(1280, 800, 1920, 1200))
        assertFalse(ControlPolicy.sameShape(800, 1280, 1920, 1200))
        assertFalse(ControlPolicy.sameShape(0, 0, 1920, 1200))
    }
}
