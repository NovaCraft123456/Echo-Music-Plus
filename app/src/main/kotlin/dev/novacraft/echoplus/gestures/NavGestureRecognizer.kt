package dev.novacraft.echoplus.gestures

import dev.novacraft.echoplus.data.GestureAction
import kotlin.math.abs

/** Screen-space rectangle of Echo Music's floating pill navigation bar. */
data class BarRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun contains(x: Float, y: Float): Boolean =
        !x.isNaN() && !y.isNaN() && x >= left && x <= right && y >= top && y <= bottom

    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * Geometry of Echo Music 1.4.12's bottom navigation bar, taken from the v1.4.12 source:
 *
 * - classic `FloatingNavigationToolbar`: 72 dp high, 16 dp side margins, max 480 dp wide,
 *   bottom padding = navigation bar inset + 12 dp;
 * - optional `AppFloatingNavBar`: same size and side margins, bottom padding = inset + 8 dp.
 *
 * The union of both layouts is used so the strip works without knowing Echo's
 * `UseFloatingNavBarKey` preference. A touch outside this union is never inspected.
 */
object NavBarGeometry {
    const val HORIZONTAL_MARGIN_DP = 16f
    const val MAX_WIDTH_DP = 480f
    const val BAR_HEIGHT_DP = 72f
    const val FLOATING_BOTTOM_PADDING_DP = 8f
    const val CLASSIC_BOTTOM_PADDING_DP = 12f

    fun barRect(
        screenWidthPx: Float,
        screenHeightPx: Float,
        density: Float,
        navInsetPx: Float,
    ): BarRect? {
        if (screenWidthPx <= 0f || screenHeightPx <= 0f || density <= 0f || navInsetPx < 0f) return null
        val margin = HORIZONTAL_MARGIN_DP * density
        val width = minOf(screenWidthPx - margin * 2f, MAX_WIDTH_DP * density)
        if (width <= 0f) return null
        val left = (screenWidthPx - width) / 2f
        val bottom = screenHeightPx - navInsetPx - FLOATING_BOTTOM_PADDING_DP * density
        val height = (BAR_HEIGHT_DP + CLASSIC_BOTTOM_PADDING_DP - FLOATING_BOTTOM_PADDING_DP) * density
        val top = bottom - height
        if (top < 0f || bottom > screenHeightPx) return null
        return BarRect(left, top, left + width, bottom)
    }

    /** Equal-width slot under [x], or null for invalid input. Clamps to the outer slots. */
    fun slotAt(x: Float, rect: BarRect, slots: Int): Int? {
        if (slots <= 0 || rect.width <= 0f || x.isNaN()) return null
        val raw = ((x - rect.left) / rect.width * slots).toInt()
        return raw.coerceIn(0, slots - 1)
    }
}

/**
 * Pure state machine for double/triple taps on Echo's bottom navigation strip.
 *
 * The recognizer only ever sees a sequence of single-pointer touch events and the configured
 * double/triple actions. It never consumes the first tap; it only returns `consume = true` when a
 * repeated tap resolved to a real action, and the caller decides whether the action actually ran.
 * Multi-touch, movement beyond touch slop, long holds, and touches outside the bar all cancel the
 * sequence. OFF and DEFAULT always pass through to Echo untouched.
 */
class NavGestureRecognizer(
    private val tapTimeoutMs: Long = 340L,
    private val maxTapMs: Long = 260L,
) {
    data class Decision(
        val consume: Boolean = false,
        val action: GestureAction? = null,
        val tapSequence: Int = 0,
        val slot: Int = -1,
        val note: String = "",
    )

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var slopPx = 0f
    private var tracking = false
    private var moved = false
    private var multiTouch = false

    private var lastSlot = -1
    private var sequence = 0
    private var lastTapAt = 0L

    /** Number of consecutive taps on the same slot currently counted (0 when idle). */
    val activeSequence: Int get() = sequence

    @Synchronized
    fun reset() {
        tracking = false
        moved = false
        multiTouch = false
        lastSlot = -1
        sequence = 0
        lastTapAt = 0L
    }

    /** Starts tracking a gesture. Returns true when the down landed inside the bar. */
    @Synchronized
    fun onDown(x: Float, y: Float, timeMs: Long, slop: Float, inBar: Boolean): Boolean {
        tracking = inBar
        downX = x
        downY = y
        downAt = timeMs
        slopPx = if (slop > 0f) slop else 0f
        moved = false
        multiTouch = false
        return inBar
    }

    @Synchronized
    fun onMove(x: Float, y: Float, pointerCount: Int) {
        if (pointerCount > 1) multiTouch = true
        if (tracking && (abs(x - downX) > slopPx || abs(y - downY) > slopPx)) moved = true
    }

    @Synchronized
    fun onMultiTouch() {
        multiTouch = true
    }

    @Synchronized
    fun onCancel() {
        tracking = false
        moved = false
        multiTouch = false
    }

    /**
     * Finishes a gesture on pointer up. [bar] is the current bar rectangle (or null when the
     * window metrics are not usable) and [slots] the number of equal tap slots across it.
     */
    @Synchronized
    fun onUp(
        upX: Float,
        upY: Float,
        timeMs: Long,
        bar: BarRect?,
        slots: Int,
        doubleAction: GestureAction,
        tripleAction: GestureAction,
    ): Decision {
        val wasTracking = tracking
        tracking = false
        if (!wasTracking) return Decision(note = "outside bar")
        if (moved) return Decision(note = "moved")
        if (multiTouch) return Decision(note = "multi-touch")
        val duration = timeMs - downAt
        if (duration < 0L || duration > maxTapMs) return Decision(note = "hold")
        if (bar == null || !bar.contains(downX, downY) || !bar.contains(upX, upY)) {
            return Decision(note = "outside bar")
        }
        val slotDown = NavBarGeometry.slotAt(downX, bar, slots) ?: return Decision(note = "no slot")
        val slotUp = NavBarGeometry.slotAt(upX, bar, slots) ?: return Decision(note = "no slot")
        if (slotDown != slotUp) return Decision(note = "crossed slot")
        val slot = slotUp

        if (slot == lastSlot && timeMs >= lastTapAt && timeMs - lastTapAt <= tapTimeoutMs) {
            sequence++
        } else {
            lastSlot = slot
            sequence = 1
        }
        // After a third tap the next tap starts a fresh sequence.
        if (sequence > 3) sequence = 1
        lastTapAt = timeMs
        if (sequence == 1) return Decision(tapSequence = 1, slot = slot, note = "tap")

        val action = if (sequence == 2) doubleAction else tripleAction
        if (action == GestureAction.OFF || action == GestureAction.DEFAULT) {
            return Decision(
                consume = false,
                action = action,
                tapSequence = sequence,
                slot = slot,
                note = "pass-through",
            )
        }
        return Decision(
            consume = true,
            action = action,
            tapSequence = sequence,
            slot = slot,
            note = "action",
        )
    }
}
