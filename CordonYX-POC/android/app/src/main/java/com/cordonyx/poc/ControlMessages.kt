package com.cordonyx.poc

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The messages on the "control" data channel between the two phones. */
object ControlMessages {
    // B -> A
    fun gesture(stroke: Stroke, videoWidth: Int, videoHeight: Int): JSONObject {
        val points = JSONArray()
        stroke.xy.forEach { points.put(it.toDouble()) }
        return JSONObject().put("type", "gesture").put("ms", stroke.durationMs)
            .put("w", videoWidth).put("h", videoHeight).put("points", points)
    }

    fun key(name: String): JSONObject = JSONObject().put("type", "key").put("key", name)

    // A -> B
    fun state(allowed: Boolean): JSONObject = JSONObject().put("type", "state").put("allowed", allowed)

    fun result(text: String): JSONObject = JSONObject().put("type", "result").put("result", text)

    /** Never trust the other side: returns null for anything that is not a proper stroke. */
    fun readStroke(message: JSONObject): Stroke? = try {
        val points = message.getJSONArray("points")
        if (points.length() > 2 * ControlPolicy.MAX_POINTS) null
        else Stroke(
            FloatArray(points.length()) { points.getDouble(it).toFloat() },
            message.getLong("ms")
        )
    } catch (e: JSONException) {
        null
    }
}
