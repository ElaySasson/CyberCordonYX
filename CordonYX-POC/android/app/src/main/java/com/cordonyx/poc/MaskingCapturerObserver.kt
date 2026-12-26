package com.cordonyx.poc

import android.os.Handler
import android.util.Log
import org.webrtc.CapturerObserver
import org.webrtc.VideoFrame

/**
 * The security gate of the POC.
 *
 * The screen capturer only knows this object, and this object is the only one that knows the WebRTC
 * video source. So there is no code path on which an unmasked frame can reach the encoder.
 * If anything goes wrong with a frame, the frame is dropped (fail closed).
 *
 * All methods except onCapturerStarted() and blackoutFor() run on the capture thread ([handler]).
 */
class MaskingCapturerObserver(
    private val downstream: CapturerObserver,
    private val handler: Handler,
    maxFps: Int,
    private val requestFrame: () -> Unit
) : CapturerObserver {

    private val minFrameGapNs = 1_000_000_000L / maxFps
    private var running = false
    private var waitingFrame: VideoFrame? = null
    private var lastMasked: VideoFrame.I420Buffer? = null
    private var lastSentNs = 0L

    @Volatile private var blackoutUntilNs = 0L

    /** When true the whole picture is black, not only the square. */
    @Volatile var blackoutAlways = false

    /** True while the helper sees a black picture. He must not touch what he cannot see. */
    val isBlackedOut get() = blackoutAlways || System.nanoTime() < blackoutUntilNs

    @Volatile var framesSent = 0L
        private set

    override fun onCapturerStarted(success: Boolean) {
        downstream.onCapturerStarted(success)
        handler.post {
            running = success
            if (success) handler.postDelayed(repeatLastFrame, REPEAT_MS)
        }
    }

    override fun onCapturerStopped() {
        running = false
        handler.removeCallbacks(repeatLastFrame)
        handler.removeCallbacks(sendWaitingFrame)
        handler.removeCallbacks(refresh)
        waitingFrame?.release()
        waitingFrame = null
        lastMasked?.release()
        lastMasked = null
        downstream.onCapturerStopped()
    }

    override fun onFrameCaptured(frame: VideoFrame) {
        if (!running) return
        val waitNs = lastSentNs + minFrameGapNs - System.nanoTime()
        if (waitNs <= 0) {
            maskAndSend(frame)
        } else {
            // Too early: hold the frame a little instead of dropping it. Otherwise the last change
            // on a screen that then stands still would never be sent.
            // While we hold it, the capturer does not deliver another one.
            frame.retain()
            waitingFrame?.release()
            waitingFrame = frame
            handler.removeCallbacks(sendWaitingFrame)
            handler.postDelayed(sendWaitingFrame, waitNs / 1_000_000 + 1)
        }
    }

    private val sendWaitingFrame = Runnable {
        val frame = waitingFrame ?: return@Runnable
        waitingFrame = null
        maskAndSend(frame)
        frame.release()
    }

    private fun maskAndSend(frame: VideoFrame) {
        // Copy the frame from the GPU to memory. This copy is the only thing that is sent.
        val copy: VideoFrame.I420Buffer? = frame.buffer.toI420()
        if (copy == null) {
            Log.w(TAG, "Frame conversion failed, frame dropped")
            return
        }
        try {
            val everything = isBlackedOut
            val box = if (everything) Box(0, 0, copy.width, copy.height)
            else MaskGeometry.paintedBox(copy.width, copy.height)
            FrameMasker.paintBlack(
                Plane(copy.dataY, copy.strideY),
                Plane(copy.dataU, copy.strideU),
                Plane(copy.dataV, copy.strideV),
                box
            )
        } catch (e: RuntimeException) {
            Log.e(TAG, "Masking failed, frame dropped", e)
            copy.release()
            return
        }
        // From here on nobody writes to the buffer any more.
        lastMasked?.release()
        lastMasked = copy
        send(copy)
    }

    private fun send(masked: VideoFrame.I420Buffer) {
        lastSentNs = System.nanoTime()
        masked.retain()
        val out = VideoFrame(masked, 0, lastSentNs)
        downstream.onFrameCaptured(out)
        out.release()
        framesSent++
    }

    /**
     * Android only produces a frame when something on the screen changes. A helper that joins while
     * the screen stands still would see nothing, so the last masked frame is sent again.
     */
    private val repeatLastFrame = object : Runnable {
        override fun run() {
            if (!running) return
            val quietMs = (System.nanoTime() - lastSentNs) / 1_000_000
            if (quietMs >= REPEAT_MS) lastMasked?.let { send(it) }
            handler.postDelayed(this, REPEAT_MS)
        }
    }

    private val refresh = Runnable { if (running) requestFrame() }

    /**
     * Sends completely black frames for a moment. Used when the screen rotates: until the capture
     * has its new size, a stretched frame could show the hidden area outside the square.
     */
    fun blackoutFor(ms: Long) {
        blackoutUntilNs = System.nanoTime() + ms * 1_000_000
        handler.removeCallbacks(refresh)
        handler.postDelayed(refresh, ms + 50)
    }

    private companion object {
        const val TAG = "CordonYX"
        const val REPEAT_MS = 500L
    }
}
