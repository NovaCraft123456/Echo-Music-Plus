package dev.novacraft.echoplus.ui

/**
 * Pure geometry for the dashboard navigation bar. Kept free of Compose types so the edge cases
 * (zero width, padding, out-of-bar touches, clamping) are unit-tested on the JVM.
 */
object NavGeometry {

    /** Width of one tab inside the horizontal padding. */
    fun itemWidth(totalWidth: Float, padPx: Float, count: Int): Float {
        if (count <= 0 || totalWidth <= 0f) return 0f
        return ((totalWidth - padPx * 2f) / count).coerceAtLeast(0f)
    }

    /** Center x of a tab, with the index clamped to the valid range. */
    fun centerOf(index: Int, totalWidth: Float, padPx: Float, count: Int): Float {
        if (count <= 0 || totalWidth <= 0f) return 0f
        val i = index.coerceIn(0, count - 1)
        return padPx + itemWidth(totalWidth, padPx, count) * (i + 0.5f)
    }

    /**
     * Returns the tab under [x], or null when the touch is outside the bar or the bar has no
     * content width yet. Horizontal padding belongs to the nearest outer tab.
     */
    fun hitIndex(x: Float, totalWidth: Float, padPx: Float, count: Int): Int? {
        if (count <= 0 || totalWidth <= 0f) return null
        if (x.isNaN() || x < 0f || x > totalWidth) return null
        val w = itemWidth(totalWidth, padPx, count)
        if (w <= 0f) return null
        return ((x - padPx) / w).toInt().coerceIn(0, count - 1)
    }

    /** Full bar hit test: rejects touches above or below the bar as well as outside its width. */
    fun hitIndexInBar(
        x: Float,
        y: Float,
        totalWidth: Float,
        totalHeight: Float,
        padPx: Float,
        count: Int,
    ): Int? {
        if (y < 0f || y > totalHeight) return null
        return hitIndex(x, totalWidth, padPx, count)
    }

    /** Clamps a drag position to the center range of the first and last tab. */
    fun clampCenter(x: Float, totalWidth: Float, padPx: Float, count: Int): Float {
        if (count <= 0 || totalWidth <= 0f) return 0f
        val first = centerOf(0, totalWidth, padPx, count)
        val last = centerOf(count - 1, totalWidth, padPx, count)
        return x.coerceIn(first, last)
    }

    /** Position of the glass bubble's left edge so its center sits on [centerX]. */
    fun bubbleLeft(centerX: Float, bubbleWidth: Float): Float = centerX - bubbleWidth / 2f

    /** Bubble width: one item plus a small overhang on each side, never wider than the bar. */
    fun bubbleWidth(totalWidth: Float, padPx: Float, count: Int, extraPx: Float): Float {
        if (count <= 0 || totalWidth <= 0f) return 0f
        val item = itemWidth(totalWidth, padPx, count)
        val raw = item + extraPx
        return if (raw > totalWidth) totalWidth else raw
    }

    /** Accessibility label for a tab. */
    fun tabLabel(label: String, selected: Boolean): String =
        if (selected) "$label, selected tab" else "$label, tab"
}
