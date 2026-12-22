package dev.novacraft.echoplus.hooks

import android.app.Activity
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoPlusLog
import dev.novacraft.echoplus.gestures.BarRect
import dev.novacraft.echoplus.gestures.NavBarGeometry

/**
 * Number of equal horizontal tap slots used only to decide whether two taps landed on the same
 * part of Echo's bottom bar. Gesture actions do not depend on which tab is under the finger.
 */
private const val NAV_SLOTS = 5

/**
 * Touch-zone gesture recognizer for Echo Music 1.4.12's own bottom navigation bar.
 *
 * Why not a navigation hook: the release APK R8-renames Compose Navigation, and Echo's tab clicks
 * use popBackStack / savedStateHandle rather than navigate(). The bottom bar is a Compose-only
 * floating pill whose bounds are known from the v1.4.12 source (see [NavBarGeometry]).
 *
 * Design:
 * - Hooks `Activity.dispatchTouchEvent` once; only acts when the activity is Echo's MainActivity.
 * - Inert unless master switch and tab gestures are both on (re-evaluated on every event, so the
 *   1 s settings poll turns it on/off without restarting Echo).
 * - Only single-pointer taps wholly inside the bottom bar strip are counted. The first tap always
 *   passes through. A repeated tap on the same slot within 340 ms runs the configured action and
 *   is consumed only if the action really executed; otherwise Echo receives the tap as usual.
 * - A cancelled/consumed repeat sends a synthetic ACTION_CANCEL to Echo so Compose does not keep a
 *   pressed state.
 * - Multi-window, PiP, unfocused windows and touches outside the strip are left untouched.
 */
internal fun HookManager.installGestureHook() {
    if (gestureHookInstalled) return
    try {
        val method =
            runCatching {
                    Activity::class.java.getDeclaredMethod(
                        "dispatchTouchEvent",
                        MotionEvent::class.java,
                    )
                }
                .getOrNull()
        if (method == null) {
            gestureHookStatus = "skipped: Activity.dispatchTouchEvent not found"
            classStatus["Gesture hook"] = gestureHookStatus
            EchoPlusLog.w("Gesture hook $gestureHookStatus")
            return
        }
        module.hook(method).intercept { chain ->
            val event = chain.getArg(0) as? MotionEvent
            val activity = chain.thisObject as? Activity
            if (event != null && activity != null && isEchoMainActivity(activity) && gestureEnabled()) {
                val consume =
                    try {
                        handleEchoTouch(activity, event)
                    } catch (t: Throwable) {
                        gestureRecognizer.reset()
                        EchoPlusLog.e("Gesture hook event failed; touch passed through", t)
                        false
                    }
                if (consume) true else chain.proceed()
            } else {
                if (activity != null && isEchoMainActivity(activity)) gestureRecognizer.reset()
                chain.proceed()
            }
        }
        gestureHookInstalled = true
        gestureHookStatus =
            "installed on Activity.dispatchTouchEvent (${Compat.ECHO_MAIN_ACTIVITY} only; gestures gated by settings)"
        classStatus["Gesture hook"] = gestureHookStatus
        EchoPlusLog.i("Gesture hook: $gestureHookStatus")
    } catch (t: Throwable) {
        gestureHookStatus = "failed: ${t.javaClass.simpleName}: ${t.message}"
        classStatus["Gesture hook"] = gestureHookStatus
        hookErrors.add("Gesture hook: ${EchoPlusLog.throwableText(t)}")
        EchoPlusLog.w("Gesture hook failed; Echo stays unchanged", t)
    }
}

private fun HookManager.gestureEnabled(): Boolean {
    val current = settings
    return current.masterEnabled && current.gesturesEnabled
}

private fun isEchoMainActivity(activity: Activity): Boolean {
    var cls: Class<*>? = activity.javaClass
    var depth = 0
    while (cls != null && depth < 12) {
        if (cls.name == Compat.ECHO_MAIN_ACTIVITY) return true
        cls = cls.superclass
        depth++
    }
    return false
}

/**
 * Inspects one touch event of Echo's activity. Returns true only when the event was a repeated
 * navbar tap whose action ran; every other event must continue to Echo's normal dispatch.
 */
private fun HookManager.handleEchoTouch(activity: Activity, event: MotionEvent): Boolean {
    val current = settings
    val action = event.actionMasked
    val decor = activity.window?.decorView
    val windowUsable =
        decor != null &&
            decor.width > 0 &&
            decor.height > 0 &&
            !activity.isFinishing &&
            !activity.isDestroyed &&
            activity.hasWindowFocus() &&
            !activity.isInMultiWindowMode &&
            !activity.isInPictureInPictureMode
    if (!windowUsable) {
        gestureRecognizer.onCancel()
        return false
    }
    val bar: BarRect? =
        NavBarGeometry.barRect(
            decor!!.width.toFloat(),
            decor.height.toFloat(),
            activity.resources.displayMetrics.density,
            navInsetPx(decor),
        )
    when (action) {
        MotionEvent.ACTION_DOWN -> {
            val slop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
            val inBar = bar != null && bar.contains(event.x, event.y)
            gestureRecognizer.onDown(event.x, event.y, event.eventTime, slop, inBar)
            return false
        }
        MotionEvent.ACTION_MOVE -> {
            gestureRecognizer.onMove(event.x, event.y, event.pointerCount)
            return false
        }
        MotionEvent.ACTION_POINTER_DOWN -> {
            gestureRecognizer.onMultiTouch()
            return false
        }
        MotionEvent.ACTION_CANCEL -> {
            gestureRecognizer.onCancel()
            return false
        }
        MotionEvent.ACTION_UP -> {
            val decision =
                gestureRecognizer.onUp(
                    event.x,
                    event.y,
                    event.eventTime,
                    bar,
                    NAV_SLOTS,
                    current.gestureDouble,
                    current.gestureTriple,
                )
            if (decision.tapSequence >= 1) {
                gestureLastEvent =
                    "tap x${decision.tapSequence} slot=${decision.slot} t=${event.eventTime} (${decision.note})"
            }
            val act = decision.action
            if (!decision.consume || act == null) return false
            val ran = runAction(act)
            gestureLastResult =
                "x${decision.tapSequence} ${act.id}: ${if (ran) "ran" else "unavailable; tap passed through"}"
            if (!ran) return false
            cancelPressed(activity, event)
            return true
        }
        else -> return false
    }
}

/** Bottom system navigation inset of the activity window, in pixels. */
private fun navInsetPx(decor: View): Float {
    val insets = decor.rootWindowInsets ?: return 0f
    return if (Build.VERSION.SDK_INT >= 30) {
        insets.getInsets(WindowInsets.Type.navigationBars()).bottom.toFloat()
    } else {
        @Suppress("DEPRECATION")
        insets.systemWindowInsetBottom.toFloat()
    }
}

/**
 * Sends ACTION_CANCEL for the gesture Echo already received DOWN for, so a consumed repeated tap
 * does not leave a pressed tab behind. The synthetic event re-enters the hook and takes the normal
 * ACTION_CANCEL / proceed path.
 */
private fun HookManager.cancelPressed(activity: Activity, event: MotionEvent) {
    runCatching {
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            activity.dispatchTouchEvent(cancel)
            cancel.recycle()
        }
        .onFailure { EchoPlusLog.w("Gesture cancel dispatch failed", it) }
}
