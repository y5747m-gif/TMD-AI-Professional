package com.handmotion.ai.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Core domain models for HandMotion AI.
 *
 * HandMotion AI ships no predefined gestures. Every gesture is invented by the
 * user, recorded as a sequence of MediaPipe hand landmarks, and recognised by
 * a personalised on-device classifier. These models are pure data so they can
 * be persisted in Room and exported or imported as JSON across app updates.
 */

enum class Handedness { LEFT, RIGHT, UNKNOWN }

fun Handedness.label(): String = when (this) {
    Handedness.LEFT -> "Left hand"
    Handedness.RIGHT -> "Right hand"
    Handedness.UNKNOWN -> "Either hand"
}

/** A single MediaPipe hand landmark, normalised to the image (0..1). */
@Serializable
data class HandLandmark(val x: Float, val y: Float, val z: Float)

/** One captured frame of a hand (21 landmarks). */
@Serializable
data class HandFrame(
    val landmarks: List<HandLandmark>,
    val handedness: Handedness,
    val timestampMs: Long
)

/** A 2-D point used for normalised, start-relative templates. */
@Serializable
data class Point2D(val x: Double, val y: Double)

/**
 * One frame of a translation- and scale-normalised trajectory.
 * Points are relative to the wrist of the first frame and divided by hand size,
 * so the path of the movement is preserved (a swipe left is not a swipe right).
 */
@Serializable
data class NormalizedFrame(val points: List<Point2D>, val handedness: Handedness)

/**
 * Fixed-length per-frame feature vector (see FeatureExtractor).
 * Dimension = 21 wrist distances + 5 joint angles.
 */
@Serializable
data class FrameFeatures(
    val wristDistances: List<Double>,
    val jointAngles: List<Double>
)

/**
 * Sequence-level description of one recorded repetition: how the movement
 * was performed, plus the normalised trajectory used by the classifier.
 */
@Serializable
data class GestureFeatures(
    val durationMs: Long,
    val direction: List<Double>,
    val avgSpeed: Double,
    val frameFeatureMeans: List<Double>,
    val template: List<NormalizedFrame>
)

/** One training or held-out test repetition of a gesture. */
@Serializable
data class GestureSample(
    val id: String,
    val gestureId: String,
    val index: Int,
    val frames: List<HandFrame>,
    val features: GestureFeatures?,
    val usedForTraining: Boolean,
    val isTestSample: Boolean,
    val createdAt: Long
)

/**
 * Personalised classifier for one gesture.
 *
 * [templates] holds one full trajectory per training repetition (never a test
 * repetition). Each trajectory is resampled to [resampledLength] frames.
 * [distanceThreshold] is learned from those training trajectories. It is an
 * acceptance radius, not an accuracy claim.
 */
@Serializable
data class ClassifierConfig(
    val algorithm: String = "DTW_1NN",
    val templates: List<List<NormalizedFrame>> = emptyList(),
    val distanceThreshold: Double = 1.5,
    val featureMeans: List<Double> = emptyList(),
    val resampledLength: Int = 24,
    val mirrorLeft: Boolean = false
)

/**
 * Action assigned to a gesture or to a gesture sequence.
 * Stable [SerialName]s keep saved profiles readable across app updates.
 */
@Serializable
sealed interface ActionConfig {
    @Serializable
    @SerialName("none")
    data object None : ActionConfig

    @Serializable
    @SerialName("launch_app")
    data class LaunchApp(val packageName: String, val label: String) : ActionConfig

    @Serializable
    @SerialName("media_play_pause")
    data object MediaPlayPause : ActionConfig

    @Serializable
    @SerialName("volume")
    data class Volume(val delta: Int) : ActionConfig

    @Serializable
    @SerialName("brightness")
    data class Brightness(val delta: Int) : ActionConfig

    @Serializable
    @SerialName("take_photo")
    data object TakePhoto : ActionConfig

    @Serializable
    @SerialName("navigate")
    data class Navigate(val target: NavigationTarget) : ActionConfig

    @Serializable
    @SerialName("scroll")
    data class Scroll(val direction: ScrollDirection, val amount: Int) : ActionConfig

    @Serializable
    @SerialName("back")
    data object Back : ActionConfig

    @Serializable
    @SerialName("open_settings")
    data class OpenSettings(val panel: SettingsPanel) : ActionConfig

    @Serializable
    @SerialName("accessibility")
    data class Accessibility(val action: AccessibilityActionType) : ActionConfig

    @Serializable
    @SerialName("run_sequence")
    data class RunSequence(val steps: List<ActionConfig>) : ActionConfig
}

fun ActionConfig.label(): String = when (this) {
    ActionConfig.None -> "No action"
    is ActionConfig.LaunchApp -> "Launch $label"
    ActionConfig.MediaPlayPause -> "Play / pause media"
    is ActionConfig.Volume -> if (delta >= 0) "Volume up ($delta)" else "Volume down ($delta)"
    is ActionConfig.Brightness -> if (delta >= 0) "Brightness up ($delta)" else "Brightness down ($delta)"
    ActionConfig.TakePhoto -> "Take photo"
    is ActionConfig.Navigate -> "Go to ${target.pretty()}"
    is ActionConfig.Scroll -> "Scroll ${direction.name.lowercase()} ($amount%)"
    ActionConfig.Back -> "Back"
    is ActionConfig.OpenSettings -> "Open ${panel.pretty()} settings"
    is ActionConfig.Accessibility -> "Accessibility: ${action.pretty()}"
    is ActionConfig.RunSequence -> "Run ${steps.size} actions"
}

enum class NavigationTarget { HOME, RECENTS, QUICK_SETTINGS, NOTIFICATIONS, SPLIT_SCREEN }
enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }
enum class SettingsPanel { WIFI, BLUETOOTH, DISPLAY, SOUND, MAIN, LOCATION }
enum class AccessibilityActionType { HOME, RECENTS, BACK, NOTIFICATIONS, QUICK_SETTINGS, SPLIT_SCREEN }

fun Enum<*>.pretty(): String = name.lowercase().replace('_', ' ')

/** A user-created gesture in the personal library. */
@Serializable
data class Gesture(
    val id: String,
    val name: String,
    val createdAt: Long,
    val enabled: Boolean,
    val confidenceThreshold: Float,
    /** UNKNOWN means either hand. LEFT or RIGHT restricts recognition. */
    val requiredHand: Handedness,
    val repetitionCount: Int,
    val cancellationGestureId: String?,
    val action: ActionConfig,
    val classifier: ClassifierConfig,
    /** Number of training repetitions. Test repetitions are stored separately. */
    val sampleCount: Int,
    val notes: String = ""
)

/** Several user gestures in order, forming one command. */
@Serializable
data class GestureSequence(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val stepGestureIds: List<String>,
    val maxGapMs: Long,
    val recognitionConfidence: Float,
    val requiredHand: Handedness,
    val repetitionCount: Int,
    val cancellationGestureId: String?,
    val action: ActionConfig,
    val createdAt: Long
)

const val PHILOSOPHY =
    "Users don't learn how to control HandMotion AI. HandMotion AI learns how users want to control their phones."
