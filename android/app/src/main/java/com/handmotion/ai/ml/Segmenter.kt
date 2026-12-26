package com.handmotion.ai.ml

import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.domain.Handedness
import kotlin.math.hypot

/** Mean landmark motion, in image fractions, used to spot the start and end of a movement. */
fun motionScore(previous: List<com.handmotion.ai.domain.HandLandmark>, current: List<com.handmotion.ai.domain.HandLandmark>): Double {
    val n = minOf(previous.size, current.size)
    if (n == 0) return 0.0
    var sum = 0.0
    for (i in 0 until n) {
        sum += hypot(
            (current[i].x - previous[i].x).toDouble(),
            (current[i].y - previous[i].y).toDouble()
        )
    }
    return sum / n
}

fun dominantHand(frames: List<HandFrame>): Handedness {
    if (frames.isEmpty()) return Handedness.UNKNOWN
    return frames.groupingBy { it.handedness }.eachCount().maxByOrNull { it.value }?.key
        ?: Handedness.UNKNOWN
}

fun pickHand(frames: List<HandFrame>, preferred: Handedness? = null): HandFrame? {
    val valid = frames.filter { it.landmarks.size == 21 }
    if (valid.isEmpty()) return null
    if (preferred != null && preferred != Handedness.UNKNOWN) {
        valid.firstOrNull { it.handedness == preferred }?.let { return it }
    }
    return valid.maxByOrNull { frame ->
        val xs = frame.landmarks.map { it.x }
        val ys = frame.landmarks.map { it.y }
        (xs.max() - xs.min()) * (ys.max() - ys.min())
    }
}

/**
 * Splits a live landmark stream into one movement.
 * A segment starts when the hand moves and ends when it holds still, the
 * movement runs too long, or the hand leaves the frame.
 */
class GestureSegmenter(
    private val minFrames: Int = 5,
    private val startMotion: Double = 0.0035,
    private val stillMotion: Double = 0.0012,
    private val stillMs: Long = 320,
    private val maxDurationMs: Long = 3500
) {
    private val buffer = ArrayList<HandFrame>()
    private var moving = false
    private var stillSince = 0L
    private var previous: HandFrame? = null

    val isActive: Boolean get() = moving

    fun onFrame(frame: HandFrame): List<HandFrame>? {
        if (frame.landmarks.size != 21) return null
        val prev = previous
        previous = frame
        val motion = if (prev == null) 0.0 else motionScore(prev.landmarks, frame.landmarks)
        if (!moving) {
            if (motion >= startMotion) {
                moving = true
                stillSince = 0L
                buffer.clear()
                if (prev != null) buffer.add(prev)
                buffer.add(frame)
            }
            return null
        }
        buffer.add(frame)
        val duration = frame.timestampMs - buffer.first().timestampMs
        if (motion < stillMotion) {
            if (stillSince == 0L) stillSince = frame.timestampMs
            if (frame.timestampMs - stillSince >= stillMs || duration >= maxDurationMs) {
                return finish()
            }
        } else {
            stillSince = 0L
            if (duration >= maxDurationMs) return finish()
        }
        return null
    }

    fun onHandLost(): List<HandFrame>? {
        previous = null
        if (!moving) return null
        return finish()
    }

    fun reset() {
        buffer.clear()
        moving = false
        stillSince = 0L
        previous = null
    }

    private fun finish(): List<HandFrame>? {
        val out = buffer.toList()
        buffer.clear()
        moving = false
        stillSince = 0L
        return if (out.size >= minFrames) out else null
    }
}
