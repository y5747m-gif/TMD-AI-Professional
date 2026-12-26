package com.handmotion.ai.ml

import com.handmotion.ai.domain.ActionConfig
import com.handmotion.ai.domain.Gesture
import com.handmotion.ai.domain.GestureSequence
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.domain.Handedness

/**
 * Turns raw classifications into commands.
 *
 * A single user gesture fires only after it has been seen [Gesture.repetitionCount]
 * times. A sequence (G1 → G2 → G3) advances only when the order, gap, hand and
 * confidence all match, and a configured cancellation gesture clears it.
 * While a sequence is already in progress, the step does not also fire that
 * gesture's own action.
 */
class RecognitionSession {
    @Volatile private var gestures: List<Gesture> = emptyList()
    @Volatile private var sequences: List<GestureSequence> = emptyList()

    private val repeats = HashMap<String, RepeatState>()
    private val progress = HashMap<String, SeqState>()
    private var cooldownUntil = 0L

    private data class RepeatState(var count: Int, var lastAt: Long)
    private data class SeqState(var index: Int, var lastAt: Long, var cycles: Int)

    data class Decision(
        val match: DtwClassifier.Match,
        val action: ActionConfig?,
        val label: String,
        val cancelled: Boolean,
        val sequenceNote: String?
    )

    fun update(gestures: List<Gesture>, sequences: List<GestureSequence>) {
        this.gestures = gestures
        this.sequences = sequences
    }

    fun onSegment(frames: List<HandFrame>, now: Long = System.currentTimeMillis()): Decision {
        val match = DtwClassifier.classify(frames, gestures)
        if (!match.accepted || match.gestureId == null) {
            return Decision(match, null, "Not recognized", false, sequenceNote())
        }
        val gesture = gestures.firstOrNull { it.id == match.gestureId }
            ?: return Decision(match, null, "Not recognized", false, sequenceNote())
        val hand = dominantHand(frames)

        if (cancelIfNeeded(gesture.id)) {
            return Decision(match, null, "Cancelled", true, null)
        }
        if (now < cooldownUntil) {
            return Decision(match, null, "Cooling down", false, sequenceNote())
        }

        val wasInProgress = sequenceInProgress()
        val sequenceAction = advanceSequences(gesture.id, match.confidence, hand, now)
        if (sequenceAction != null) {
            cooldownUntil = now + 800
            return Decision(match, sequenceAction.action, sequenceAction.label, false, null)
        }
        // A step that is continuing an already-started sequence must not also
        // fire that gesture's own action. Starting a sequence (first step) may.
        if (wasInProgress && sequenceInProgress()) {
            return Decision(match, null, gesture.name, false, sequenceNote())
        }

        val single = advanceSingle(gesture, now)
        if (single != null) {
            cooldownUntil = now + 700
        }
        return Decision(
            match = match,
            action = single,
            label = if (single != null) gesture.name else pendingRepeatLabel(gesture),
            cancelled = false,
            sequenceNote = null
        )
    }

    private data class Fired(val action: ActionConfig, val label: String)

    private fun cancelIfNeeded(gestureId: String): Boolean {
        var cancelled = false
        val iterator = progress.entries.iterator()
        while (iterator.hasNext()) {
            val (id, state) = iterator.next()
            val seq = sequences.firstOrNull { it.id == id } ?: continue
            if (state.index > 0 && seq.cancellationGestureId == gestureId) {
                iterator.remove()
                cancelled = true
            }
        }
        return cancelled
    }

    private fun sequenceInProgress(): Boolean = progress.values.any { it.index > 0 }

    private fun advanceSequences(
        gestureId: String,
        confidence: Float,
        hand: Handedness,
        now: Long
    ): Fired? {
        var fired: Fired? = null
        for (seq in sequences) {
            if (!seq.enabled || seq.stepGestureIds.size < 2) continue
            if (seq.requiredHand != Handedness.UNKNOWN && hand != Handedness.UNKNOWN && seq.requiredHand != hand) {
                continue
            }
            if (confidence < seq.recognitionConfidence) continue
            val state = progress[seq.id]
            val inProgress = state != null && state.index > 0
            if (!inProgress) {
                if (gestureId == seq.stepGestureIds.first()) {
                    progress[seq.id] = SeqState(index = 1, lastAt = now, cycles = state?.cycles ?: 0)
                }
                continue
            }
            val gapOk = now - state!!.lastAt <= seq.maxGapMs
            val expected = seq.stepGestureIds[state.index]
            if (!gapOk || gestureId != expected) {
                if (gestureId == seq.stepGestureIds.first()) {
                    progress[seq.id] = SeqState(1, now, 0)
                } else {
                    progress.remove(seq.id)
                }
                continue
            }
            val next = state.index + 1
            if (next < seq.stepGestureIds.size) {
                progress[seq.id] = SeqState(next, now, state.cycles)
                continue
            }
            val cycles = state.cycles + 1
            if (cycles >= seq.repetitionCount.coerceAtLeast(1)) {
                progress.remove(seq.id)
                if (fired == null) fired = Fired(seq.action, seq.name)
            } else {
                progress[seq.id] = SeqState(0, now, cycles)
            }
        }
        return fired
    }

    private fun advanceSingle(gesture: Gesture, now: Long): ActionConfig? {
        if (gesture.action is ActionConfig.None) return null
        val needed = gesture.repetitionCount.coerceAtLeast(1)
        if (needed == 1) return gesture.action
        val windowMs = 2500L
        val previous = repeats[gesture.id]
        val count = if (previous == null || now - previous.lastAt > windowMs) 1 else previous.count + 1
        if (count >= needed) {
            repeats.remove(gesture.id)
            return gesture.action
        }
        repeats[gesture.id] = RepeatState(count, now)
        return null
    }

    private fun pendingRepeatLabel(gesture: Gesture): String {
        val count = repeats[gesture.id]?.count ?: 0
        val needed = gesture.repetitionCount.coerceAtLeast(1)
        return if (needed > 1 && count > 0) "${gesture.name} $count/$needed" else gesture.name
    }

    fun sequenceNote(): String? {
        val active = progress.entries.firstOrNull { it.value.index > 0 } ?: return null
        val seq = sequences.firstOrNull { it.id == active.key } ?: return null
        return "${seq.name}: step ${active.value.index + 1} of ${seq.stepGestureIds.size}"
    }

    fun reset() {
        repeats.clear()
        progress.clear()
        cooldownUntil = 0L
    }
}
