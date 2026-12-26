package com.cordonyx.poc

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

/**
 * Phone A: performs touches on behalf of the helper.
 * Android only allows this to an accessibility service that the owner turned on in the settings.
 * It cannot read the screen content (canRetrieveWindowContent is false).
 * This class makes no decisions: ScreenShareService checks everything before calling it.
 */
class RemoteControlService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        ShareState.log("Accessibility service is on")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        ShareState.setControlAllowed(false)
        ShareState.log("Accessibility service is off")
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    /** The size is that of the real screen. Returns false if Android refused the touch. */
    fun perform(stroke: Stroke, width: Int, height: Int): Boolean {
        // Stay on the screen: the coordinate 1.0 would be one pixel too far.
        fun px(i: Int) = (stroke.x(i) * width).coerceAtMost(width - 1f)
        fun py(i: Int) = (stroke.y(i) * height).coerceAtMost(height - 1f)
        val path = Path()
        path.moveTo(px(0), py(0))
        for (i in 1 until stroke.size) path.lineTo(px(i), py(i))
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, stroke.durationMs))
            .build()
        return dispatchGesture(description, null, null)
    }

    companion object {
        /** Null while the owner has not turned the service on. Main thread only. */
        var instance: RemoteControlService? = null
            private set
    }
}
