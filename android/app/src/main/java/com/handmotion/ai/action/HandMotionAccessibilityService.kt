package com.handmotion.ai.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import com.handmotion.ai.domain.ScrollDirection

/**
 * Accessibility bridge for actions the user assigned to their own gestures.
 * HandMotion AI does not inject input until the user enables this service.
 */
class HandMotionAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var instance: HandMotionAccessibilityService? = null

        fun isEnabled(): Boolean = instance != null

        fun home(): Boolean = global(GLOBAL_ACTION_HOME)
        fun recents(): Boolean = global(GLOBAL_ACTION_RECENTS)
        fun quickSettings(): Boolean = global(GLOBAL_ACTION_QUICK_SETTINGS)
        fun notifications(): Boolean = global(GLOBAL_ACTION_NOTIFICATIONS)
        fun back(): Boolean = global(GLOBAL_ACTION_BACK)
        fun splitScreen(): Boolean = global(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)

        private fun global(action: Int): Boolean {
            val svc = instance ?: return false
            return runCatching { svc.performGlobalAction(action) }.getOrDefault(false)
        }

        /** Swipe to scroll. [amount] is 10..100 and controls how far the swipe travels. */
        fun swipe(direction: ScrollDirection, amount: Int): Boolean {
            val svc = instance ?: return false
            return runCatching {
                val metrics = svc.resources.displayMetrics
                val w = metrics.widthPixels.toFloat()
                val h = metrics.heightPixels.toFloat()
                val frac = amount.coerceIn(10, 100) / 100f
                val stroke = when (direction) {
                    ScrollDirection.UP -> floatArrayOf(w / 2f, h * 0.78f, w / 2f, h * (0.78f - 0.5f * frac))
                    ScrollDirection.DOWN -> floatArrayOf(w / 2f, h * 0.22f, w / 2f, h * (0.22f + 0.5f * frac))
                    ScrollDirection.LEFT -> floatArrayOf(w * 0.78f, h / 2f, w * (0.78f - 0.5f * frac), h / 2f)
                    ScrollDirection.RIGHT -> floatArrayOf(w * 0.22f, h / 2f, w * (0.22f + 0.5f * frac), h / 2f)
                }
                val path = Path().apply {
                    moveTo(stroke[0], stroke[1])
                    lineTo(stroke[2], stroke[3])
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 180))
                    .build()
                svc.dispatchGesture(gesture, null, null)
            }.getOrDefault(false)
        }
    }
}
