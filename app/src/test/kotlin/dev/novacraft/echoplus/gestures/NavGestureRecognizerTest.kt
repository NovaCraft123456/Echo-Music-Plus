package dev.novacraft.echoplus.gestures

import dev.novacraft.echoplus.data.GestureAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavGestureRecognizerTest {

    private val density = 3f
    private val width = 1080f
    private val height = 2400f
    private val inset = 72f
    private val bar = NavBarGeometry.barRect(width, height, density, inset)!!
    private val slots = 5
    private val slop = 24f

    private fun slotCenter(index: Int): Float =
        bar.left + bar.width * (index + 0.5f) / slots

    private fun tap(
        r: NavGestureRecognizer,
        slot: Int,
        startMs: Long,
        durationMs: Long = 60L,
        offsetY: Float = 20f,
        double: GestureAction = GestureAction.PLAY_PAUSE,
        triple: GestureAction = GestureAction.NEXT,
    ): NavGestureRecognizer.Decision {
        val x = slotCenter(slot)
        val y = bar.top + offsetY
        r.onDown(x, y, startMs, slop, true)
        return r.onUp(x, y, startMs + durationMs, bar, slots, double, triple)
    }

    // ---------------------------------------------------------------- geometry

    @Test
    fun barRectIsTheUnionOfClassicAndFloatingBars() {
        // 16 dp margins, max 480 dp, bottom 8 dp above the nav inset, 76 dp tall (72 + 4 dp).
        assertEquals(48f, bar.left, 0.01f)
        assertEquals(984f, bar.width, 0.01f) // min(1080 - 96, 1440)
        assertEquals(2304f, bar.bottom, 0.01f) // 2400 - 72 - 24
        assertEquals(228f, bar.height, 0.01f)
        assertEquals(2076f, bar.top, 0.01f)
    }

    @Test
    fun barRectIsCenteredAndCappedOnWideScreens() {
        val wide = NavBarGeometry.barRect(2400f, 1600f, density, 0f)!!
        assertEquals(1440f, wide.width, 0.01f) // 480 dp cap
        assertEquals(480f, wide.left, 0.01f)
        assertEquals(1600f - 8f * density - 76f * density, wide.top, 0.01f)
    }

    @Test
    fun barRectRejectsDegenerateWindowMetrics() {
        assertNull(NavBarGeometry.barRect(0f, height, density, inset))
        assertNull(NavBarGeometry.barRect(width, 0f, density, inset))
        assertNull(NavBarGeometry.barRect(width, height, 0f, inset))
        assertNull(NavBarGeometry.barRect(20f, height, density, inset)) // margins exceed width
        assertNull(NavBarGeometry.barRect(width, 100f, density, inset)) // bar above the screen
    }

    @Test
    fun slotsDivideTheBarAndClampToOuterTabs() {
        assertEquals(0, NavBarGeometry.slotAt(bar.left, bar, slots))
        assertEquals(4, NavBarGeometry.slotAt(bar.right, bar, slots))
        assertEquals(4, NavBarGeometry.slotAt(bar.right + 500f, bar, slots))
        assertEquals(0, NavBarGeometry.slotAt(bar.left - 500f, bar, slots))
        for (i in 0 until slots) assertEquals(i, NavBarGeometry.slotAt(slotCenter(i), bar, slots))
        assertNull(NavBarGeometry.slotAt(Float.NaN, bar, slots))
        assertNull(NavBarGeometry.slotAt(100f, bar, 0))
    }

    @Test
    fun hitTestRejectsPointsOutsideTheBar() {
        assertTrue(bar.contains(slotCenter(2), bar.top))
        assertTrue(bar.contains(slotCenter(2), bar.bottom))
        assertFalse(bar.contains(bar.left - 1f, bar.top + 10f))
        assertFalse(bar.contains(slotCenter(2), bar.bottom + 1f))
        assertFalse(bar.contains(Float.NaN, bar.top + 10f))
    }

    // ---------------------------------------------------------------- tap sequences

    @Test
    fun firstTapIsNeverConsumed() {
        val r = NavGestureRecognizer()
        val d = tap(r, 2, 1000L)
        assertFalse(d.consume)
        assertEquals(1, d.tapSequence)
        assertEquals(2, d.slot)
    }

    @Test
    fun doubleTapRunsDoubleActionOnSameSlot() {
        val r = NavGestureRecognizer()
        tap(r, 1, 1000L)
        val d = tap(r, 1, 1100L)
        assertTrue(d.consume)
        assertEquals(2, d.tapSequence)
        assertEquals(GestureAction.PLAY_PAUSE, d.action)
    }

    @Test
    fun tripleTapRunsTripleActionAfterConsumedDouble() {
        val r = NavGestureRecognizer()
        tap(r, 3, 1000L)
        assertEquals(GestureAction.PLAY_PAUSE, tap(r, 3, 1100L).action)
        val third = tap(r, 3, 1200L)
        assertTrue(third.consume)
        assertEquals(3, third.tapSequence)
        assertEquals(GestureAction.NEXT, third.action)
    }

    @Test
    fun tripleActionStillAppliesWhenDoubleIsOff() {
        val r = NavGestureRecognizer()
        tap(r, 0, 1000L, double = GestureAction.OFF)
        val second = tap(r, 0, 1100L, double = GestureAction.OFF)
        assertFalse(second.consume)
        assertEquals(GestureAction.OFF, second.action) // OFF is pass-through
        val third = tap(r, 0, 1200L, double = GestureAction.OFF)
        assertTrue(third.consume)
        assertEquals(GestureAction.NEXT, third.action)
    }

    @Test
    fun offAndDefaultAlwaysPassThrough() {
        val r = NavGestureRecognizer()
        tap(r, 2, 1000L, double = GestureAction.DEFAULT, triple = GestureAction.DEFAULT)
        assertFalse(tap(r, 2, 1100L, double = GestureAction.DEFAULT, triple = GestureAction.DEFAULT).consume)
        val third = tap(r, 2, 1200L, double = GestureAction.DEFAULT, triple = GestureAction.DEFAULT)
        assertFalse(third.consume)
        assertEquals(GestureAction.DEFAULT, third.action)
    }

    @Test
    fun tapsOnDifferentSlotsDoNotCombine() {
        val r = NavGestureRecognizer()
        tap(r, 1, 1000L)
        val d = tap(r, 2, 1100L)
        assertFalse(d.consume)
        assertEquals(1, d.tapSequence)
        assertEquals(2, d.slot)
    }

    @Test
    fun gapLongerThanTimeoutRestartsTheSequence() {
        val r = NavGestureRecognizer()
        tap(r, 1, 1000L)
        val d = tap(r, 1, 1000L + 341L)
        assertFalse(d.consume)
        assertEquals(1, d.tapSequence)
        // Exactly at the timeout still counts as a repeated tap.
        val r2 = NavGestureRecognizer()
        tap(r2, 1, 1000L)
        assertTrue(tap(r2, 1, 1000L + 340L).consume)
    }

    @Test
    fun movedGestureIsNotATap() {
        val r = NavGestureRecognizer()
        val x = slotCenter(1)
        val y = bar.top + 20f
        r.onDown(x, y, 1000L, slop, true)
        r.onMove(x + slop + 1f, y, 1)
        val d = r.onUp(x, y, 1060L, bar, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(d.consume)
        assertEquals(0, d.tapSequence)
    }

    @Test
    fun smallMovementWithinSlopIsStillATap() {
        val r = NavGestureRecognizer()
        val x = slotCenter(1)
        val y = bar.top + 20f
        r.onDown(x, y, 1000L, slop, true)
        r.onMove(x + slop * 0.5f, y - slop * 0.5f, 1)
        val d = r.onUp(x + slop * 0.5f, y - slop * 0.5f, 1060L, bar, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(d.consume)
        assertEquals(1, d.tapSequence)
    }

    @Test
    fun multiTouchCancelsTheGesture() {
        val r = NavGestureRecognizer()
        val x = slotCenter(2)
        val y = bar.top + 20f
        r.onDown(x, y, 1000L, slop, true)
        r.onMultiTouch()
        val d = r.onUp(x, y, 1060L, bar, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(d.consume)
        assertEquals(0, d.tapSequence)
    }

    @Test
    fun longHoldIsIgnored() {
        val r = NavGestureRecognizer()
        val d = tap(r, 2, 1000L, durationMs = 261L)
        assertFalse(d.consume)
        assertEquals(0, d.tapSequence)
    }

    @Test
    fun downsOutsideBarAreIgnored() {
        val r = NavGestureRecognizer()
        val x = slotCenter(2)
        val y = bar.top + 20f
        assertFalse(r.onDown(x, y, 1000L, slop, false))
        val d = r.onUp(x, y, 1060L, bar, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(d.consume)
        assertEquals(0, d.tapSequence)
    }

    @Test
    fun upOutsideBarOrCrossingASlotBoundaryIsNotATap() {
        val r = NavGestureRecognizer()
        val x = slotCenter(2)
        val y = bar.top + 20f
        r.onDown(x, y, 1000L, slop, true)
        val outside = r.onUp(x, bar.top - 5f, 1060L, bar, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(outside.consume)
        assertEquals(0, outside.tapSequence)

        // Down just inside slot 1 and up just inside slot 2: within slop is impossible for this
        // bar width, but the recognizer still rejects it if the slot differs.
        val boundary = bar.left + bar.width / slots
        r.onDown(boundary - 2f, y, 2000L, 10f, true)
        val crossed = r.onUp(boundary + 2f, y, 2060L, bar, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(crossed.consume)
        assertEquals(0, crossed.tapSequence)
    }

    @Test
    fun fourthTapStartsANewSequence() {
        val r = NavGestureRecognizer()
        tap(r, 4, 1000L)
        assertTrue(tap(r, 4, 1100L).consume)
        assertTrue(tap(r, 4, 1200L).consume)
        val fourth = tap(r, 4, 1300L)
        assertFalse(fourth.consume)
        assertEquals(1, fourth.tapSequence)
    }

    @Test
    fun cancelAndResetClearTracking() {
        val r = NavGestureRecognizer()
        val x = slotCenter(2)
        val y = bar.top + 20f
        r.onDown(x, y, 1000L, slop, true)
        r.onCancel()
        assertFalse(r.onUp(x, y, 1060L, bar, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT).consume)

        tap(r, 2, 2000L)
        assertEquals(1, r.activeSequence)
        r.reset()
        assertEquals(0, r.activeSequence)
        // After reset the next tap is a first tap again.
        assertEquals(1, tap(r, 2, 2100L).tapSequence)
    }

    @Test
    fun nullBarOrZeroSlotsNeverThrows() {
        val r = NavGestureRecognizer()
        val x = slotCenter(2)
        val y = bar.top + 20f
        r.onDown(x, y, 1000L, 0f, true)
        val d = r.onUp(x, y, 1060L, null, slots, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(d.consume)
        r.onDown(x, y, 2000L, 0f, true)
        val d2 = r.onUp(x, y, 2060L, bar, 0, GestureAction.PLAY_PAUSE, GestureAction.NEXT)
        assertFalse(d2.consume)
    }

    @Test
    fun supportedActionListMatchesWhatTheControllerCanRun() {
        assertTrue(GestureAction.supportedOnEchoBar.contains(GestureAction.PLAY_PAUSE))
        assertTrue(GestureAction.supportedOnEchoBar.contains(GestureAction.SPATIAL_TOGGLE))
        assertTrue(GestureAction.supportedOnEchoBar.contains(GestureAction.OFF))
        // Route actions stay out of the selectable list until a reliable mechanism exists.
        assertFalse(GestureAction.supportedOnEchoBar.contains(GestureAction.HOME))
        assertFalse(GestureAction.supportedOnEchoBar.contains(GestureAction.QUEUE))
        assertNotNull(NavBarGeometry.barRect(width, height, density, inset))
    }
}
