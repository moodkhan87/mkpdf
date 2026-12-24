package com.mkpdf.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RectConvertTest {

    private fun assertRect(expected: List<Double>, actual: List<Double>) {
        assertEquals("size", 4, actual.size)
        for (i in 0..3) {
            assertEquals("index $i", expected[i], actual[i], 1e-3)
        }
    }

    // ---- rotation 0° : page displayed 595 x 842 ----

    @Test fun rot0_topLeft() {
        assertRect(listOf(0.0, 832.0, 10.0, 842.0),
            displayRectToUserRect(0f, 0f, 10f, 10f, 595f, 842f, 0))
    }

    @Test fun rot0_topRight() {
        assertRect(listOf(585.0, 832.0, 595.0, 842.0),
            displayRectToUserRect(585f, 0f, 595f, 10f, 595f, 842f, 0))
    }

    @Test fun rot0_bottomLeft() {
        assertRect(listOf(0.0, 0.0, 10.0, 10.0),
            displayRectToUserRect(0f, 832f, 10f, 842f, 595f, 842f, 0))
    }

    @Test fun rot0_bottomRight() {
        assertRect(listOf(585.0, 0.0, 595.0, 10.0),
            displayRectToUserRect(585f, 832f, 595f, 842f, 595f, 842f, 0))
    }

    // ---- rotation 90° : page displayed 842 x 595 ----

    @Test fun rot90_topLeft() {
        assertRect(listOf(0.0, 0.0, 10.0, 10.0),
            displayRectToUserRect(0f, 0f, 10f, 10f, 842f, 595f, 90))
    }

    @Test fun rot90_topRight() {
        assertRect(listOf(0.0, 832.0, 10.0, 842.0),
            displayRectToUserRect(832f, 0f, 842f, 10f, 842f, 595f, 90))
    }

    @Test fun rot90_bottomLeft() {
        assertRect(listOf(585.0, 0.0, 595.0, 10.0),
            displayRectToUserRect(0f, 585f, 10f, 595f, 842f, 595f, 90))
    }

    @Test fun rot90_bottomRight() {
        assertRect(listOf(585.0, 832.0, 595.0, 842.0),
            displayRectToUserRect(832f, 585f, 842f, 595f, 842f, 595f, 90))
    }

    // ---- rotation 180° : page displayed 595 x 842 ----

    @Test fun rot180_topLeft() {
        assertRect(listOf(585.0, 0.0, 595.0, 10.0),
            displayRectToUserRect(0f, 0f, 10f, 10f, 595f, 842f, 180))
    }

    @Test fun rot180_bottomRight() {
        assertRect(listOf(0.0, 832.0, 10.0, 842.0),
            displayRectToUserRect(585f, 832f, 595f, 842f, 595f, 842f, 180))
    }

    // ---- rotation 270° : page displayed 842 x 595 ----

    @Test fun rot270_topLeft() {
        assertRect(listOf(585.0, 832.0, 595.0, 842.0),
            displayRectToUserRect(0f, 0f, 10f, 10f, 842f, 595f, 270))
    }

    @Test fun rot270_bottomRight() {
        assertRect(listOf(0.0, 0.0, 10.0, 10.0),
            displayRectToUserRect(832f, 585f, 842f, 595f, 842f, 595f, 270))
    }

    // ---- normalisation & edge cases ----

    @Test fun rotation360_equals0() {
        val r0 = displayRectToUserRect(10f, 20f, 30f, 40f, 595f, 842f, 0)
        val r360 = displayRectToUserRect(10f, 20f, 30f, 40f, 595f, 842f, 360)
        assertRect(r0, r360)
    }

    @Test fun rotationNegative90_equals270() {
        val r270 = displayRectToUserRect(10f, 20f, 30f, 40f, 842f, 595f, 270)
        val rm90 = displayRectToUserRect(10f, 20f, 30f, 40f, 842f, 595f, -90)
        assertRect(r270, rm90)
    }

    @Test fun rotation45_roundsTo90() {
        val r45 = displayRectToUserRect(10f, 20f, 30f, 40f, 842f, 595f, 45)
        val r90 = displayRectToUserRect(10f, 20f, 30f, 40f, 842f, 595f, 90)
        assertRect(r90, r45)
    }

    @Test fun rotation44_roundsTo0() {
        val r44 = displayRectToUserRect(10f, 20f, 30f, 40f, 595f, 842f, 44)
        val r0 = displayRectToUserRect(10f, 20f, 30f, 40f, 595f, 842f, 0)
        assertRect(r0, r44)
    }

    @Test fun rotation135_roundsTo180() {
        val r135 = displayRectToUserRect(10f, 20f, 30f, 40f, 595f, 842f, 135)
        val r180 = displayRectToUserRect(10f, 20f, 30f, 40f, 595f, 842f, 180)
        assertRect(r180, r135)
    }

    @Test fun zeroAreaRect_stillReturnsFourCoords() {
        val r = displayRectToUserRect(100f, 100f, 100f, 100f, 595f, 842f, 0)
        assertEquals(4, r.size)
        assertRect(listOf(100.0, 742.0, 100.0, 742.0), r)
    }
}