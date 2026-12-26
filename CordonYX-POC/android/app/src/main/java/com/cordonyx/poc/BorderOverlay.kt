package com.cordonyx.poc

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.ceil

/** Draws the coloured frame above all apps on phone A. The frame lies just outside the hidden area. */
class BorderOverlay(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val stroke = ceil(4 * context.resources.displayMetrics.density).toInt()
    private var view: FrameView? = null
    private var wantedX = 0
    private var wantedY = 0
    private var correctionsLeft = 0

    /** Throws if the overlay permission is missing. */
    fun show(screenWidth: Int, screenHeight: Int) {
        val isNew = view == null
        val v = view ?: FrameView(context, stroke)
        val params = createParams(MaskGeometry.promisedBox(screenWidth, screenHeight))
        wantedX = params.x
        wantedY = params.y
        correctionsLeft = 3
        if (isNew) {
            v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> v.post { correctPosition() } }
            windowManager.addView(v, params)
            view = v
        } else {
            windowManager.updateViewLayout(v, params)
            v.post { correctPosition() }
        }
    }

    fun hide() {
        view?.let { windowManager.removeView(it) }
        view = null
    }

    private fun createParams(hidden: Box) = WindowManager.LayoutParams(
        hidden.width + 2 * stroke,
        hidden.height + 2 * stroke,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // Touches pass through; coordinates are those of the whole screen incl. the status bar.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        @SuppressLint("RtlHardcoded")
        gravity = Gravity.TOP or Gravity.LEFT
        x = hidden.left - stroke
        y = hidden.top - stroke
        title = "CordonYX frame"
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Android 12+ blocks touches that pass through an overlay with opacity above 0.8.
        // Without this line the owner could not tap inside the square.
        if (Build.VERSION.SDK_INT >= 31) {
            alpha = context.getSystemService(InputManager::class.java)
                .maximumObscuringOpacityForTouch
        }
    }

    /** Some devices shift overlay windows (status bar, camera cutout). Measure and correct. */
    private fun correctPosition() {
        val v = view ?: return
        if (!v.isAttachedToWindow || correctionsLeft == 0) return
        val actual = IntArray(2)
        v.getLocationOnScreen(actual)
        val dx = wantedX - actual[0]
        val dy = wantedY - actual[1]
        if (dx == 0 && dy == 0) return
        correctionsLeft--
        val params = v.layoutParams as WindowManager.LayoutParams
        params.x += dx
        params.y += dy
        windowManager.updateViewLayout(v, params)
        v.postDelayed({ correctPosition() }, 100)
    }

    private class FrameView(context: Context, private val stroke: Int) : View(context) {
        private val paint = Paint().apply {
            color = Color.rgb(255, 109, 0)
            style = Paint.Style.STROKE
            strokeWidth = stroke.toFloat()
        }

        override fun onDraw(canvas: Canvas) {
            val half = stroke / 2f
            canvas.drawRect(half, half, width - half, height - half, paint)
        }
    }
}
