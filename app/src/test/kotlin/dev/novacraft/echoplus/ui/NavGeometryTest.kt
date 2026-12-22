package dev.novacraft.echoplus.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavGeometryTest {

    private val width = 400f
    private val pad = 10f
    private val count = 4
    private val item = (width - pad * 2) / count // 95
    private val tol = 0.001f

    @Test
    fun itemWidthSubtractsPaddingAndHandlesDegenerateInput() {
        assertEquals(item, NavGeometry.itemWidth(width, pad, count), tol)
        assertEquals(0f, NavGeometry.itemWidth(0f, pad, count), 0f)
        assertEquals(0f, NavGeometry.itemWidth(width, pad, 0), 0f)
        // Padding wider than the bar clamps to zero instead of going negative.
        assertEquals(0f, NavGeometry.itemWidth(10f, 20f, count), 0f)
    }

    @Test
    fun centersLandInTheMiddleOfEachTab() {
        for (i in 0 until count) {
            val expected = pad + item * (i + 0.5f)
            assertEquals(expected, NavGeometry.centerOf(i, width, pad, count), tol)
        }
        // Out-of-range indices clamp to the first/last tab.
        assertEquals(NavGeometry.centerOf(0, width, pad, count), NavGeometry.centerOf(-5, width, pad, count), tol)
        assertEquals(NavGeometry.centerOf(count - 1, width, pad, count), NavGeometry.centerOf(99, width, pad, count), tol)
    }

    @Test
    fun hitTestMapsPointsInsideTheBarAndRejectsOutside() {
        assertEquals(0, NavGeometry.hitIndex(0f, width, pad, count))
        assertEquals(0, NavGeometry.hitIndex(pad, width, pad, count))
        assertEquals(0, NavGeometry.hitIndex(pad + item - 0.01f, width, pad, count))
        assertEquals(1, NavGeometry.hitIndex(pad + item, width, pad, count))
        assertEquals(3, NavGeometry.hitIndex(width, width, pad, count))
        assertEquals(3, NavGeometry.hitIndex(width - 0.01f, width, pad, count))
        assertNull(NavGeometry.hitIndex(-0.1f, width, pad, count))
        assertNull(NavGeometry.hitIndex(width + 0.1f, width, pad, count))
        assertNull(NavGeometry.hitIndex(Float.NaN, width, pad, count))
        assertNull(NavGeometry.hitIndex(10f, 0f, pad, count))
        assertNull(NavGeometry.hitIndex(10f, width, pad, 0))
    }

    @Test
    fun verticalHitTestRejectsTouchesOutsideTheBarHeight() {
        val height = 72f
        assertEquals(1, NavGeometry.hitIndexInBar(pad + item + 5f, 10f, width, height, pad, count))
        assertNull(NavGeometry.hitIndexInBar(pad + item + 5f, -1f, width, height, pad, count))
        assertNull(NavGeometry.hitIndexInBar(pad + item + 5f, height + 1f, width, height, pad, count))
        assertNull(NavGeometry.hitIndexInBar(-1f, 10f, width, height, pad, count))
    }

    @Test
    fun dragCenterClampsBetweenFirstAndLastTabCenters() {
        val first = NavGeometry.centerOf(0, width, pad, count)
        val last = NavGeometry.centerOf(count - 1, width, pad, count)
        assertEquals(first, NavGeometry.clampCenter(-50f, width, pad, count), tol)
        assertEquals(last, NavGeometry.clampCenter(width + 50f, width, pad, count), tol)
        assertEquals(200f, NavGeometry.clampCenter(200f, width, pad, count), tol)
    }

    @Test
    fun bubbleIsCenteredOnTheIndicatorAndNeverWiderThanTheBar() {
        assertEquals(95f, NavGeometry.bubbleLeft(150f, 110f), tol)
        assertEquals(item + 18f, NavGeometry.bubbleWidth(width, pad, count, 18f), tol)
        assertEquals(width, NavGeometry.bubbleWidth(width, pad, 1, 1000f), tol)
        assertEquals(0f, NavGeometry.bubbleWidth(0f, pad, count, 18f), 0f)
    }

    @Test
    fun tabLabelsIncludeSelectionState() {
        assertEquals("Home, selected tab", NavGeometry.tabLabel("Home", true))
        assertEquals("Home, tab", NavGeometry.tabLabel("Home", false))
    }
}
