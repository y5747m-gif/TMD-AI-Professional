package com.handmotion.ai.ml

import com.handmotion.ai.domain.Gesture
import com.handmotion.ai.domain.GestureSample
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.domain.HandLandmark
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.domain.ActionConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
/**
 * JVM checks for the personal classifier. These mirror the scenarios in
 * tools/handmotion_classifier_test.py and must not treat training repetitions
 * as an accuracy measurement.
 */
class DtwClassifierTest {

    @Test
    fun identicalTrajectoryHasNearZeroDistance() {
        val frames = sequence(swipe(0.36, 0.0), frames = 24, noise = 0.0, scale = 0.35, originX = 0.4, originY = 0.5, seed = 1)
        val vectors = FeatureExtractor.toVectors(FeatureExtractor.resample(FeatureExtractor.trajectory(frames, false)))
        val distance = DtwClassifier.dtw(vectors, vectors)
        assertTrue("distance=$distance", distance < 1e-6)
    }

    @Test
    fun samePathIgnoresStartScaleAndLength() {
        val a = sequence(swipe(0.36, 0.0), frames = 28, noise = 0.0, scale = 0.30, originX = 0.25, originY = 0.35, seed = 2)
        val b = sequence(swipe(0.36, 0.0), frames = 20, noise = 0.0, scale = 0.48, originX = 0.70, originY = 0.72, seed = 3)
        val distance = DtwClassifier.dtw(
            FeatureExtractor.toVectors(FeatureExtractor.resample(FeatureExtractor.trajectory(a, false))),
            FeatureExtractor.toVectors(FeatureExtractor.resample(FeatureExtractor.trajectory(b, false)))
        )
        assertTrue("distance=$distance", distance < 0.05)
    }

    @Test
    fun accuracyIsNullWithoutHeldOutSamples() {
        val training = List(3) { index ->
            sample("g", index, sequence(swipe(0.3, 0.0), frames = 18, noise = 0.002, scale = 0.34, originX = 0.3, originY = 0.4, seed = 10 + index), test = false)
        }
        val gesture = gestureOf("g", training)
        val eval = DtwClassifier.evaluate("g", training, listOf(gesture))
        assertNull(eval.accuracy)
        assertEquals(0, eval.trials)
    }

    @Test
    fun heldOutOppositeSwipeIsNotCalledTheSameGesture() {
        val rightTrain = List(4) { index ->
            sample("right", index, sequence(swipe(0.36, 0.0), frames = 22, noise = 0.003, scale = 0.33, originX = 0.3 + index * 0.02, originY = 0.45, seed = 20 + index), test = false)
        }
        val leftTrain = List(4) { index ->
            sample("left", index, sequence(swipe(-0.36, 0.0), frames = 22, noise = 0.003, scale = 0.33, originX = 0.55, originY = 0.4, seed = 40 + index), test = false)
        }
        val right = gestureOf("right", rightTrain)
        val left = gestureOf("left", leftTrain)
        val heldOut = sample(
            "right",
            9,
            sequence(swipe(0.36, 0.0), frames = 26, noise = 0.004, scale = 0.40, originX = 0.62, originY = 0.7, seed = 99),
            test = true
        )
        val eval = DtwClassifier.evaluate("right", rightTrain + heldOut, listOf(right, left))
        assertEquals(1, eval.trials)
        assertEquals(1, eval.correct)
        assertEquals(0, eval.falseDetections)
        assertTrue(eval.accuracy != null && eval.accuracy!! > 0.0)
    }

    private fun gestureOf(id: String, training: List<GestureSample>): Gesture {
        val classifier = DtwClassifier.train(training, mirrorLeft = false)
        return Gesture(
            id = id,
            name = id,
            createdAt = 0L,
            enabled = true,
            confidenceThreshold = 0.2f,
            requiredHand = Handedness.RIGHT,
            repetitionCount = 1,
            cancellationGestureId = null,
            action = ActionConfig.None,
            classifier = classifier,
            sampleCount = training.size
        )
    }

    private fun sample(gestureId: String, index: Int, frames: List<HandFrame>, test: Boolean) = GestureSample(
        id = "$gestureId-$index-$test",
        gestureId = gestureId,
        index = index,
        frames = frames,
        features = null,
        usedForTraining = !test,
        isTestSample = test,
        createdAt = 0L
    )
}

private val REST = listOf(
    0.00 to 0.00,
    0.22 to -0.10, 0.32 to -0.22, 0.40 to -0.34, 0.46 to -0.46,
    0.16 to -0.32, 0.16 to -0.52, 0.16 to -0.68, 0.16 to -0.84,
    0.04 to -0.36, 0.04 to -0.58, 0.04 to -0.76, 0.04 to -0.94,
    -0.08 to -0.34, -0.08 to -0.54, -0.08 to -0.68, -0.08 to -0.82,
    -0.18 to -0.28, -0.18 to -0.46, -0.18 to -0.58, -0.18 to -0.68
)

private fun swipe(dx: Double, dy: Double): (Double) -> List<Pair<Double, Double>> = { t ->
    REST.map { (x, y) -> (x + dx * t) to (y + dy * t) }
}

private fun sequence(
    pose: (Double) -> List<Pair<Double, Double>>,
    frames: Int,
    noise: Double,
    scale: Double,
    originX: Double,
    originY: Double,
    seed: Int
): List<HandFrame> {
    val rng = java.util.Random(seed.toLong())
    return List(frames) { i ->
        val t = if (frames == 1) 0.0 else i / (frames - 1.0)
        val points = pose(t).map { (x, y) ->
            HandLandmark(
                x = (originX + scale * x + rng.nextGaussian() * noise).toFloat(),
                y = (originY + scale * y + rng.nextGaussian() * noise).toFloat(),
                z = (rng.nextGaussian() * noise * 0.25).toFloat()
            )
        }
        HandFrame(points, Handedness.RIGHT, timestampMs = i * 33L)
    }
}

