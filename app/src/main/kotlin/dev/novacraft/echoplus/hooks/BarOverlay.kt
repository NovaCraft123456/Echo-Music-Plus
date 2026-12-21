package dev.novacraft.echoplus.hooks

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import dev.novacraft.echoplus.core.ModuleSettings
import dev.novacraft.echoplus.data.GestureAction
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.PI

/**
 * Apple Music style long-press bubble menu for the floating bar.
 *
 * This is a touch overlay, not a change to Echo Music. The module watches touches on the
 * activity, and when one finger stays still inside the bottom bar strip long enough it
 * (1) sends a cancel to Echo so the bar's own gesture stops, and (2) adds its own view on top
 * of the window to draw the bubbles. Echo's bar keeps its exact look and code.
 *
 * Trade-off: the menu is drawn by the module, so it cannot use Echo's bar widgets. Its colours
 * and sizes are ours. The bar itself is untouched.
 */
class BarOverlay(
    private val settingsProvider: () -> ModuleSettings,
    private val dispatch: (GestureAction) -> Boolean,
) {
    private val main = Handler(Looper.getMainLooper())
    private var view: BubbleArcView? = null
    private var open = false
    private var tracking = false
    private var downX = 0f
    private var downY = 0f
    private var generation = 0
    private var timeout: Runnable? = null

    private val zoneDp = 220f
    private val slopDp = 18f

    /** Called from the Activity.dispatchTouchEvent hook. Returns true to consume the event. */
    fun onTouch(activity: Activity, event: MotionEvent): Boolean {
        val settings = settingsProvider()
        if (!settings.bubblesEnabled) return false
        if (activity.isFinishing) return false
        val density = activity.resources.displayMetrics.density

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.pointerCount != 1) {
                    cancelTimer()
                    return false
                }
                downX = event.x
                downY = event.y
                val height = activity.window?.decorView?.height ?: 0
                val inZone = height > 0 && downY > height - zoneDp * density && downY > 0f
                tracking = inZone
                if (!inZone) return false
                val gen = ++generation
                main.postDelayed(
                    {
                        if (gen == generation && tracking && !open) {
                            open(activity, downX, downY)
                        }
                    },
                    settings.bubbleHoldMs.toLong(),
                )
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (open) {
                    view?.moveTo(event.x, event.y)
                    return true
                }
                if (tracking && hypot(event.x - downX, event.y - downY) > slopDp * density) {
                    tracking = false
                    generation++
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                if (open) {
                    view?.release(event.x, event.y)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_CANCEL -> {
                if (open) {
                    close()
                    return true
                }
                tracking = false
                generation++
                return false
            }
        }
        return false
    }

    private fun open(activity: Activity, x: Float, y: Float) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        open = true
        tracking = false
        // Stop Echo's own long-press gesture before it fires. Echo never sees our events after this.
        sendCancel(activity, x, y)
        val settings = settingsProvider()
        val arc =
            BubbleArcView(activity).apply {
                actions = settings.bubbleActions
                sizeScale = settings.bubbleStrength
                haptic = settings.bubbleHaptic
                listener =
                    object : BubbleArcView.Listener {
                        override fun onAction(action: GestureAction) {
                            close()
                            runCatching { dispatch(action) }
                        }

                        override fun onDismiss() {
                            close()
                        }
                    }
            }
        decor.addView(
            arc,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        arc.show(x, y)
        view = arc
        runCatching {
            decor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        timeout?.let { main.removeCallbacks(it) }
        val stop = Runnable { close() }
        timeout = stop
        main.postDelayed(stop, 9000)
    }

    private fun close() {
        open = false
        generation++
        cancelTimer()
        val arc = view
        view = null
        arc?.dismissAnimated()
    }

    private fun cancelTimer() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
    }

    private fun sendCancel(activity: Activity, x: Float, y: Float) {
        runCatching {
            val now = android.os.SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, x, y, 0)
            activity.window?.decorView?.dispatchTouchEvent(cancel)
            cancel.recycle()
        }
    }
}

/** Draws the bubble arc. No layout XML, no resources from Echo. */
class BubbleArcView(context: Context) : View(context) {

    interface Listener {
        fun onAction(action: GestureAction)

        fun onDismiss()
    }

    var actions: List<GestureAction> = emptyList()
    var listener: Listener? = null
    var sizeScale: Float = 1f
    var haptic: Boolean = true

    private val density = resources.displayMetrics.density
    private var selected = -1
    private var anchorX = 0f
    private var anchorY = 0f
    private var progress = 0f
    private val centers = ArrayList<PointF>()
    private var radius = 26f * density * sizeScale
    private var animator: ValueAnimator? = null
    private var closing = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F2121218") }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#5AF2F4F7")
    }
    private val selectedRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        color = Color.parseColor("#FF7CE0D3")
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF2F4F7")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 21f * density
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF2F4F7")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 13f * density
    }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B3F2F4F7")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textSize = 12f * density
    }
    private val scrim = Paint().apply { color = Color.BLACK }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F2121218") }
    private val pillRect = RectF()

    fun show(x: Float, y: Float) {
        anchorX = x
        anchorY = y
        isClickable = false
        layoutBubbles(width, height)
        animator?.cancel()
        animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 170
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutBubbles(w, h)
    }

    private fun layoutBubbles(w: Int, h: Int) {
        if (w == 0 || h == 0 || actions.isEmpty()) return
        radius = 25f * density * sizeScale
        val spacing = min(radius * 2.6f, (w - 4 * radius) / max(actions.size - 1, 1))
        val centerX = anchorX.coerceIn(radius + 8f * density, w - radius - 8f * density)
        val baseY = (anchorY - 96f * density).coerceAtLeast(120f * density)
        val arcRise = 30f * density
        centers.clear()
        val n = actions.size
        for (i in 0 until n) {
            val t = if (n == 1) 0.5f else i / (n - 1).toFloat()
            val cx = centerX + (i - (n - 1) / 2f) * spacing
            val cy = baseY - arcRise * sin(PI * t).toFloat()
            centers.add(PointF(cx.coerceIn(radius + 6f * density, w - radius - 6f * density), cy))
        }
    }

    fun moveTo(x: Float, y: Float) {
        if (centers.isEmpty()) return
        var best = -1
        var bestDist = Float.MAX_VALUE
        centers.forEachIndexed { index, p ->
            val d = hypot(x - p.x, y - p.y)
            if (d < bestDist) {
                bestDist = d
                best = index
            }
        }
        val limit = radius * 1.9f
        val next = if (bestDist <= limit) best else -1
        if (next != selected) {
            selected = next
            if (haptic && next >= 0) {
                runCatching { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
            }
            invalidate()
        }
    }

    fun release(x: Float, y: Float) {
        moveTo(x, y)
        val action = actions.getOrNull(selected)
        if (action == null) dismissAnimated() else listener?.onAction(action)
    }

    fun dismissAnimated() {
        if (closing) return
        closing = true
        animator?.cancel()
        animator =
            ValueAnimator.ofFloat(progress, 0f).apply {
                duration = 130
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            (parent as? ViewGroup)?.removeView(this@BubbleArcView)
                        }
                    },
                )
                start()
            }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = false

    override fun onDraw(canvas: Canvas) {
        scrim.alpha = (140 * progress).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
        if (actions.isEmpty() || centers.size != actions.size) return
        val p = progress.coerceIn(0f, 1f)

        // Label pill above the arc.
        val text = actions.getOrNull(selected)?.label ?: "Swipe to choose"
        val textWidth = label.measureText(text)
        val top = centers.maxOf { it.y } - radius - 54f * density
        pillRect.set(
            (anchorX - textWidth / 2 - 14f * density).coerceAtLeast(8f * density),
            top,
            (anchorX + textWidth / 2 + 14f * density).coerceAtMost(width - 8f * density),
            top + 28f * density,
        )
        canvas.drawRoundRect(pillRect, 14f * density, 14f * density, pill)
        canvas.drawText(text, pillRect.centerX(), pillRect.centerY() + label.textSize / 3f, label)
        canvas.drawText(
            "Hold the bar, then swipe to a bubble",
            width / 2f,
            pillRect.top - 12f * density,
            hint,
        )

        actions.forEachIndexed { i, action ->
            val c = centers[i]
            val grow = if (i == selected) 1.18f else 1f
            val r = radius * grow * (0.75f + 0.25f * p)
            canvas.drawCircle(c.x, c.y, r, fill)
            canvas.drawCircle(c.x, c.y, r, if (i == selected) selectedRing else ring)
            glyph.alpha = (255 * p).toInt()
            canvas.drawText(GestureAction.indicator(action), c.x, c.y + glyph.textSize / 3f, glyph)
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
