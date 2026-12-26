package com.cordonyx.poc

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small shared state between the service and the main screen, plus an event log for the tests. */
object ShareState {
    private val main = Handler(Looper.getMainLooper())
    private val lines = ArrayDeque<String>()

    /** Code of the running session, or null when not sharing. Main thread only. */
    var code: String? = null
        set(value) {
            field = value
            onChange?.invoke()
        }

    /** The owner's switch. Off by default and after every session. Main thread only. */
    var controlAllowed = false
        private set

    fun setControlAllowed(value: Boolean) {
        if (controlAllowed == value) return
        controlAllowed = value
        log(if (value) "Owner allowed remote control" else "Remote control is off")
        onControlChange?.invoke()
        onChange?.invoke()
    }

    var onChange: (() -> Unit)? = null
    var onControlChange: (() -> Unit)? = null

    /** May be called from any thread. Also visible in Logcat with the tag CordonYX. */
    fun log(message: String) {
        Log.i("CordonYX", message)
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        main.post {
            lines.addFirst("$time $message")
            while (lines.size > 100) lines.removeLast()
            onChange?.invoke()
        }
    }

    fun logText(): String = lines.joinToString("\n")
}
