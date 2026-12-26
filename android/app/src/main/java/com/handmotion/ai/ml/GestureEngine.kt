package com.handmotion.ai.ml

import com.handmotion.ai.domain.ClassifierConfig
import com.handmotion.ai.domain.FrameFeatures
import com.handmotion.ai.domain.Gesture
import com.handmotion.ai.domain.GestureFeatures
import com.handmotion.ai.domain.GestureSample
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.domain.HandLandmark
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.domain.NormalizedFrame
import com.handmotion.ai.domain.Point2D
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Offline personalised gesture engine.
 *
 * There is no pretrained gesture set. A user records a movement a few times;
 * [FeatureExtractor] turns each repetition into a start-relative, scale-invariant
 * trajectory of the 21 hand landmarks. [DtwClassifier] then recognises new
 * attempts with Dynamic Time Warping against only that user's templates.
 *
 * Accuracy is never inferred from the training templates. [DtwClassifier.evaluate]
 * scores held-out test repetitions only, and returns a null accuracy when none
 * exist so the UI cannot claim a perfect score from training data.
 *
 * The numeric constants below are mirrored by tools/handmotion_classifier_test.py.
 * If you change a constant, change it there too and re-run the harness.
 */
object GestureMath {
    const val RESAMPLE_LENGTH = 24
    const val BAND_FRACTION = 0.30
    const val THRESHOLD_MULTIPLIER = 2.5
    const val THRESHOLD_ADD = 0.08
    const val MIN_THRESHOLD = 0.12
    const val SINGLE_TEMPLATE_THRESHOLD = 1.5
}

object FeatureExtractor {

    private const val WRIST = 0
    private val JOINT_ANGLES = listOf(
        Triple(1, 2, 3),    // thumb MCP
        Triple(5, 6, 7),    // index PIP
        Triple(9, 10, 11),  // middle PIP
        Triple(13, 14, 15), // ring PIP
        Triple(17, 18, 19)  // pinky PIP
    )

    fun dist(a: HandLandmark, b: HandLandmark): Double {
        val dx = a.x.toDouble() - b.x.toDouble()
        val dy = a.y.toDouble() - b.y.toDouble()
        val dz = a.z.toDouble() - b.z.toDouble()
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    fun handSize(landmarks: List<HandLandmark>): Double {
        if (landmarks.size < 10) return 1e-6
        val wristToMiddleMcp = dist(landmarks[WRIST], landmarks[9])
        return if (wristToMiddleMcp < 1e-6) {
            dist(landmarks[WRIST], landmarks[5]).coerceAtLeast(1e-6)
        } else {
            wristToMiddleMcp
        }
    }

    fun frameFeatures(landmarks: List<HandLandmark>): FrameFeatures {
        val size = handSize(landmarks)
        val wrist = landmarks[WRIST]
        val distances = landmarks.map { dist(wrist, it) / size }
        val angles = JOINT_ANGLES.map { (a, b, c) ->
            angleAt(landmarks[a], landmarks[b], landmarks[c])
        }
        return FrameFeatures(distances, angles)
    }

    fun featureVector(landmarks: List<HandLandmark>): List<Double> {
        val f = frameFeatures(landmarks)
        return f.wristDistances + f.jointAngles
    }

    private fun angleAt(a: HandLandmark, b: HandLandmark, c: HandLandmark): Double {
        val v1x = a.x.toDouble() - b.x.toDouble()
        val v1y = a.y.toDouble() - b.y.toDouble()
        val v2x = c.x.toDouble() - b.x.toDouble()
        val v2y = c.y.toDouble() - b.y.toDouble()
        val denom = hypot(v1x, v1y) * hypot(v2x, v2y)
        if (denom < 1e-9) return 0.0
        return atan2(v1x * v2y - v1y * v2x, v1x * v2x + v1y * v2y)
    }

    /**
     * Trajectory relative to the first frame's wrist, scaled by average hand size.
     * Centering every frame on its own wrist would erase the movement path and
     * make a swipe left indistinguishable from a swipe right.
     *
     * When [mirrorLeft] is true, a left hand is reflected so the same pose can
     * match with either hand. Screen-direction gestures should instead pin a
     * required hand and leave mirroring off.
     */
    fun trajectory(frames: List<HandFrame>, mirrorLeft: Boolean): List<NormalizedFrame> {
        if (frames.isEmpty()) return emptyList()
        val origin = frames.first().landmarks[WRIST]
        val size = frames.map { handSize(it.landmarks) }.average().coerceAtLeast(1e-6)
        return frames.map { frame ->
            val mirror = mirrorLeft && frame.handedness == Handedness.LEFT
            val sign = if (mirror) -1.0 else 1.0
            val points = frame.landmarks.map { p ->
                Point2D(
                    x = sign * (p.x.toDouble() - origin.x.toDouble()) / size,
                    y = (p.y.toDouble() - origin.y.toDouble()) / size
                )
            }
            NormalizedFrame(points, frame.handedness)
        }
    }

    fun resample(frames: List<NormalizedFrame>, target: Int = GestureMath.RESAMPLE_LENGTH): List<NormalizedFrame> {
        if (frames.isEmpty()) return emptyList()
        if (frames.size == 1) {
            return List(target) { frames.first() }
        }
        if (frames.size == target) return frames
        val handed = frames.last().handedness
        return List(target) { i ->
            val t = i * (frames.size - 1) / (target - 1.0)
            val i0 = t.toInt().coerceIn(0, frames.lastIndex)
            val i1 = (i0 + 1).coerceAtMost(frames.lastIndex)
            val frac = t - i0
            val points = frames[i0].points.zip(frames[i1].points).map { (a, b) ->
                Point2D(a.x + (b.x - a.x) * frac, a.y + (b.y - a.y) * frac)
            }
            NormalizedFrame(points, handed)
        }
    }

    fun toVector(frame: NormalizedFrame): DoubleArray =
        DoubleArray(frame.points.size * 2) { i ->
            if (i % 2 == 0) frame.points[i / 2].x else frame.points[i / 2].y
        }

    fun toVectors(frames: List<NormalizedFrame>): List<DoubleArray> = frames.map { toVector(it) }

    fun sequenceFeatures(frames: List<HandFrame>, mirrorLeft: Boolean = false): GestureFeatures {
        require(frames.isNotEmpty()) { "Cannot summarise an empty recording." }
        if (frames.size == 1) {
            return GestureFeatures(
                durationMs = 1,
                direction = listOf(0.0, 0.0),
                avgSpeed = 0.0,
                frameFeatureMeans = featureVector(frames.first().landmarks),
                template = resample(trajectory(frames, mirrorLeft))
            )
        }
        val durationMs = (frames.last().timestampMs - frames.first().timestampMs).coerceAtLeast(1)
        val means = average(frames.map { featureVector(it.landmarks) })
        val first = frames.first().landmarks[WRIST]
        val last = frames.last().landmarks[WRIST]
        val dx = last.x.toDouble() - first.x.toDouble()
        val dy = last.y.toDouble() - first.y.toDouble()
        val dirLen = hypot(dx, dy).coerceAtLeast(1e-6)
        var path = 0.0
        for (i in 1 until frames.size) {
            val a = frames[i - 1].landmarks[WRIST]
            val b = frames[i].landmarks[WRIST]
            path += hypot(b.x.toDouble() - a.x.toDouble(), b.y.toDouble() - a.y.toDouble())
        }
        return GestureFeatures(
            durationMs = durationMs,
            direction = listOf(dx / dirLen, dy / dirLen),
            avgSpeed = path / (durationMs / 1000.0),
            frameFeatureMeans = means,
            template = resample(trajectory(frames, mirrorLeft))
        )
    }

    private fun average(vectors: List<List<Double>>): List<Double> {
        if (vectors.isEmpty()) return emptyList()
        val n = vectors.first().size
        return List(n) { i -> vectors.map { it[i] }.average() }
    }

    fun directionLabel(direction: List<Double>): String {
        if (direction.size < 2) return "unknown"
        val dx = direction[0]
        val dy = direction[1]
        val horizontal = when {
            dx > 0.45 -> "right"
            dx < -0.45 -> "left"
            else -> ""
        }
        val vertical = when {
            dy > 0.45 -> "down"
            dy < -0.45 -> "up"
            else -> ""
        }
        return listOf(vertical, horizontal).filter { it.isNotEmpty() }.joinToString("-").ifBlank { "in place" }
    }
}

object DtwClassifier {

    data class Match(
        val accepted: Boolean,
        val gestureId: String?,
        val nearestGestureId: String?,
        val confidence: Float,
        val distance: Double,
        val threshold: Double,
        val latencyMs: Long
    )

    data class SampleVerdict(
        val sampleId: String,
        val detectedId: String?,
        val nearestId: String?,
        val confidence: Float,
        val distance: Double,
        val latencyMs: Long,
        val success: Boolean,
        val falseDetection: Boolean
    )

    /**
     * [accuracy] is null when there are no held-out test repetitions.
     * Callers must not treat that as 0% or as 100%.
     */
    data class EvalResult(
        val accuracy: Double?,
        val correct: Int,
        val falseDetections: Int,
        val missed: Int,
        val avgLatencyMs: Double,
        val trials: Int,
        val verdicts: List<SampleVerdict>
    )

    fun frameDistance(a: DoubleArray, b: DoubleArray): Double {
        val n = min(a.size, b.size)
        var sum = 0.0
        for (i in 0 until n) {
            val d = a[i] - b[i]
            sum += d * d
        }
        return sqrt(sum)
    }

    /**
     * Sakoe-Chiba banded DTW. The returned distance is the path cost divided
     * by (n + m), so longer recordings are not penalised just for length.
     * Sequences should already be resampled to the same length.
     */
    fun dtw(a: List<DoubleArray>, b: List<DoubleArray>): Double {
        val n = a.size
        val m = b.size
        if (n == 0 || m == 0) return Double.POSITIVE_INFINITY
        val band = max(1, (max(n, m) * GestureMath.BAND_FRACTION).toInt())
        val inf = Double.POSITIVE_INFINITY
        val dp = Array(n + 1) { DoubleArray(m + 1) { inf } }
        dp[0][0] = 0.0
        for (i in 1..n) {
            val jStart = max(1, i - band)
            val jEnd = min(m, i + band)
            for (j in jStart..jEnd) {
                val cost = frameDistance(a[i - 1], b[j - 1])
                dp[i][j] = cost + minOf(dp[i - 1][j], dp[i - 1][j - 1], dp[i][j - 1])
            }
        }
        val total = dp[n][m]
        if (!total.isFinite()) return inf
        return total / (n + m)
    }

    fun learnThreshold(templates: List<List<DoubleArray>>): Double {
        if (templates.size < 2) return GestureMath.SINGLE_TEMPLATE_THRESHOLD
        val nearest = ArrayList<Double>(templates.size)
        for (i in templates.indices) {
            var best = Double.POSITIVE_INFINITY
            for (j in templates.indices) {
                if (i == j) continue
                best = min(best, dtw(templates[i], templates[j]))
            }
            if (best.isFinite()) nearest.add(best)
        }
        if (nearest.isEmpty()) return GestureMath.SINGLE_TEMPLATE_THRESHOLD
        val mean = nearest.average()
        return max(
            mean * GestureMath.THRESHOLD_MULTIPLIER,
            mean + GestureMath.THRESHOLD_ADD
        ).coerceAtLeast(GestureMath.MIN_THRESHOLD)
    }

    fun train(samples: List<GestureSample>, mirrorLeft: Boolean): ClassifierConfig {
        val training = samples.filter { it.usedForTraining && !it.isTestSample && it.frames.size >= 2 }
        val trajectories = training.map {
            FeatureExtractor.resample(FeatureExtractor.trajectory(it.frames, mirrorLeft))
        }
        val vectors = trajectories.map { FeatureExtractor.toVectors(it) }
        val means = if (training.isEmpty()) {
            emptyList()
        } else {
            val vecs = training.map { sample ->
                sample.features?.frameFeatureMeans
                    ?: FeatureExtractor.sequenceFeatures(sample.frames, mirrorLeft).frameFeatureMeans
            }
            List(vecs.first().size) { i -> vecs.map { it[i] }.average() }
        }
        return ClassifierConfig(
            templates = trajectories,
            distanceThreshold = learnThreshold(vectors),
            featureMeans = means,
            resampledLength = GestureMath.RESAMPLE_LENGTH,
            mirrorLeft = mirrorLeft
        )
    }

    fun classify(liveFrames: List<HandFrame>, gestures: List<Gesture>): Match {
        val started = System.currentTimeMillis()
        if (liveFrames.size < 2) {
            return Match(false, null, null, 0f, Double.POSITIVE_INFINITY, 0.0, 0)
        }
        val hand = dominantHand(liveFrames)
        var best: Gesture? = null
        var bestDist = Double.POSITIVE_INFINITY
        for (gesture in gestures) {
            if (!gesture.enabled || gesture.classifier.templates.isEmpty()) continue
            if (gesture.requiredHand != Handedness.UNKNOWN &&
                hand != Handedness.UNKNOWN &&
                gesture.requiredHand != hand
            ) {
                continue
            }
            val live = FeatureExtractor.toVectors(
                FeatureExtractor.resample(
                    FeatureExtractor.trajectory(liveFrames, gesture.classifier.mirrorLeft),
                    gesture.classifier.resampledLength
                )
            )
            for (template in gesture.classifier.templates) {
                val tmpl = FeatureExtractor.toVectors(template)
                val distance = dtw(live, tmpl)
                if (distance < bestDist) {
                    bestDist = distance
                    best = gesture
                }
            }
        }
        val latency = System.currentTimeMillis() - started
        if (best == null) {
            return Match(false, null, null, 0f, bestDist, 0.0, latency)
        }
        val threshold = best.classifier.distanceThreshold.takeIf { it > 0 } ?: GestureMath.SINGLE_TEMPLATE_THRESHOLD
        val confidence = (1.0 - bestDist / threshold).coerceIn(0.0, 1.0).toFloat()
        val accepted = bestDist.isFinite() &&
            bestDist <= threshold &&
            confidence >= best.confidenceThreshold
        return Match(
            accepted = accepted,
            gestureId = if (accepted) best.id else null,
            nearestGestureId = best.id,
            confidence = confidence,
            distance = bestDist,
            threshold = threshold,
            latencyMs = latency
        )
    }

    /**
     * Scores [samples] that are marked [GestureSample.isTestSample].
     * Training repetitions are ignored even if they are passed in.
     */
    fun evaluate(
        expectedGestureId: String,
        samples: List<GestureSample>,
        gestures: List<Gesture>
    ): EvalResult {
        val heldOut = samples.filter { it.isTestSample && it.frames.size >= 2 }
        if (heldOut.isEmpty()) {
            return EvalResult(
                accuracy = null,
                correct = 0,
                falseDetections = 0,
                missed = 0,
                avgLatencyMs = 0.0,
                trials = 0,
                verdicts = emptyList()
            )
        }
        val verdicts = heldOut.map { sample ->
            val match = classify(sample.frames, gestures)
            val success = match.accepted && match.gestureId == expectedGestureId
            val falseDetection = match.accepted && match.gestureId != null && match.gestureId != expectedGestureId
            SampleVerdict(
                sampleId = sample.id,
                detectedId = match.gestureId,
                nearestId = match.nearestGestureId,
                confidence = match.confidence,
                distance = match.distance,
                latencyMs = match.latencyMs,
                success = success,
                falseDetection = falseDetection
            )
        }
        val correct = verdicts.count { it.success }
        val falseDetections = verdicts.count { it.falseDetection }
        val missed = verdicts.size - correct - falseDetections
        return EvalResult(
            accuracy = correct.toDouble() / verdicts.size,
            correct = correct,
            falseDetections = falseDetections,
            missed = missed,
            avgLatencyMs = verdicts.map { it.latencyMs.toDouble() }.average(),
            trials = verdicts.size,
            verdicts = verdicts
        )
    }
}
