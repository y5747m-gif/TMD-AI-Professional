package com.handmotion.ai.ui.studio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.handmotion.ai.HandMotionApp
import com.handmotion.ai.action.AppInfo
import com.handmotion.ai.domain.ActionConfig
import com.handmotion.ai.domain.ClassifierConfig
import com.handmotion.ai.domain.Gesture
import com.handmotion.ai.domain.GestureFeatures
import com.handmotion.ai.domain.GestureSample
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.ml.DtwClassifier
import com.handmotion.ai.ml.FeatureExtractor
import com.handmotion.ai.ml.GestureSegmenter
import com.handmotion.ai.ml.pickHand
import com.handmotion.ai.util.newId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class StudioStep { INTRO, RECORD, REVIEW, PREVIEW, ASSIGN, SAVED }

data class StudioUi(
    val step: StudioStep = StudioStep.INTRO,
    val name: String = "",
    val samples: List<GestureSample> = emptyList(),
    val recording: Boolean = false,
    val frameCount: Int = 0,
    val requiredHand: Handedness = Handedness.UNKNOWN,
    val confidence: Float = 0.20f,
    val repetitionCount: Int = 1,
    val notes: String = "",
    val draft: Gesture? = null,
    val heldOutEval: DtwClassifier.EvalResult? = null,
    val preview: DtwClassifier.Match? = null,
    val previewAttempts: Int = 0,
    val previewHits: Int = 0,
    val action: ActionConfig? = null,
    val apps: List<AppInfo> = emptyList(),
    val message: String? = null,
    val saving: Boolean = false
)

class StudioViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as HandMotionApp).container.repository
    private val actions = (app as HandMotionApp).container.actions
    private val draftId = newId()
    private val lock = Any()
    private val buffer = ArrayList<HandFrame>()
    private var recording = false
    private var lockedHand: Handedness? = null
    private val segmenter = GestureSegmenter()

    private val _ui = MutableStateFlow(StudioUi())
    val ui: StateFlow<StudioUi> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            val apps = runCatching { actions.listInstalledApps() }.getOrDefault(emptyList())
            _ui.update { it.copy(apps = apps) }
        }
    }

    fun startCreate() {
        _ui.update { it.copy(step = StudioStep.RECORD, message = null) }
    }

    fun onCameraFrames(frames: List<HandFrame>) {
        val preferred = synchronized(lock) { if (recording) lockedHand else null }
        val hand = pickHand(frames, preferred)
        if (hand == null) {
            if (_ui.value.step == StudioStep.PREVIEW) {
                segmenter.onHandLost()?.let { classifyPreview(it) }
            }
            return
        }
        val shouldRecord = synchronized(lock) {
            if (!recording) return@synchronized false
            if (lockedHand == null) lockedHand = hand.handedness
            hand.handedness == lockedHand || lockedHand == Handedness.UNKNOWN
        }
        if (shouldRecord) {
            synchronized(lock) {
                buffer.add(hand)
                _ui.update { it.copy(frameCount = buffer.size) }
            }
        }
        if (_ui.value.step == StudioStep.PREVIEW) {
            segmenter.onFrame(hand)?.let { classifyPreview(it) }
        }
    }

    fun toggleRecording() {
        if (!recording) {
            synchronized(lock) {
                buffer.clear()
                lockedHand = null
                recording = true
            }
            _ui.update { it.copy(recording = true, frameCount = 0, message = null) }
            return
        }
        val frames = synchronized(lock) {
            recording = false
            lockedHand = null
            buffer.toList().also { buffer.clear() }
        }
        _ui.update { it.copy(recording = false, frameCount = frames.size) }
        if (frames.size < 5) {
            _ui.update { it.copy(message = "That take was too short. Keep your hand in frame and move, then stop.") }
            return
        }
        if (_ui.value.samples.size >= 5) {
            _ui.update { it.copy(message = "Five repetitions is the studio maximum. Review them, or delete one.") }
            return
        }
        val features = FeatureExtractor.sequenceFeatures(frames, mirrorLeft = _ui.value.requiredHand == Handedness.UNKNOWN)
        val sample = GestureSample(
            id = newId(),
            gestureId = draftId,
            index = _ui.value.samples.size,
            frames = frames,
            features = features,
            usedForTraining = true,
            isTestSample = false,
            createdAt = System.currentTimeMillis()
        )
        _ui.update { it.copy(samples = it.samples + sample, message = null) }
    }

    fun deleteSample(id: String) {
        _ui.update { state ->
            state.copy(samples = state.samples.filter { it.id != id }.mapIndexed { i, s -> s.copy(index = i) })
        }
    }

    fun setName(name: String) = _ui.update { it.copy(name = name) }
    fun setHand(hand: Handedness) = _ui.update { it.copy(requiredHand = hand) }
    fun setConfidence(value: Float) = _ui.update { it.copy(confidence = value) }
    fun setRepetitions(count: Int) = _ui.update { it.copy(repetitionCount = count.coerceIn(1, 4)) }
    fun setNotes(notes: String) = _ui.update { it.copy(notes = notes) }
    fun setAction(action: ActionConfig) = _ui.update { it.copy(action = action) }

    fun openReview() {
        if (_ui.value.samples.size < 3) {
            _ui.update { it.copy(message = "Record the movement at least 3 times before training.") }
            return
        }
        _ui.update { it.copy(step = StudioStep.REVIEW, message = null) }
    }

    fun train() {
        val state = _ui.value
        val name = state.name.trim().ifBlank { "My gesture" }
        if (state.samples.size < 3) {
            _ui.update { it.copy(message = "Record at least 3 repetitions.") }
            return
        }
        val prepared = prepareSamples(state.samples)
        val training = prepared.filter { it.usedForTraining && !it.isTestSample }
        if (training.size < 2) {
            _ui.update { it.copy(message = "Keep at least 2 repetitions for training.") }
            return
        }
        val mirror = state.requiredHand == Handedness.UNKNOWN
        val classifier = DtwClassifier.train(training, mirror)
        val draft = Gesture(
            id = draftId,
            name = name,
            createdAt = System.currentTimeMillis(),
            enabled = true,
            confidenceThreshold = state.confidence,
            requiredHand = state.requiredHand,
            repetitionCount = state.repetitionCount,
            cancellationGestureId = null,
            action = state.action ?: ActionConfig.None,
            classifier = classifier,
            sampleCount = training.size,
            notes = state.notes
        )
        viewModelScope.launch {
            val library = repo.getEnabledGestures().filter { it.id != draft.id }
            val eval = DtwClassifier.evaluate(draft.id, prepared, listOf(draft) + library)
            segmenter.reset()
            _ui.update {
                it.copy(
                    name = name,
                    samples = prepared,
                    draft = draft,
                    heldOutEval = eval,
                    step = StudioStep.PREVIEW,
                    preview = null,
                    previewAttempts = 0,
                    previewHits = 0,
                    message = null
                )
            }
        }
    }

    private fun classifyPreview(segment: List<HandFrame>) {
        val draft = _ui.value.draft ?: return
        viewModelScope.launch {
            val library = repo.getEnabledGestures().filter { it.id != draft.id }
            val match = DtwClassifier.classify(segment, listOf(draft) + library)
            _ui.update {
                it.copy(
                    preview = match,
                    previewAttempts = it.previewAttempts + 1,
                    previewHits = it.previewHits + if (match.gestureId == draft.id) 1 else 0
                )
            }
        }
    }

    fun openAssign() = _ui.update { it.copy(step = StudioStep.ASSIGN) }

    fun save() {
        val state = _ui.value
        val draft = state.draft ?: return
        val action = state.action
        if (action == null) {
            _ui.update { it.copy(message = "Choose an action, or explicitly pick “No action”.") }
            return
        }
        val gesture = draft.copy(
            name = state.name.trim().ifBlank { draft.name },
            action = action,
            confidenceThreshold = state.confidence,
            repetitionCount = state.repetitionCount,
            notes = state.notes,
            enabled = true
        )
        _ui.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            repo.saveGesture(gesture, state.samples)
            _ui.update { it.copy(saving = false, draft = gesture, step = StudioStep.SAVED) }
        }
    }

    fun back() {
        _ui.update {
            when (it.step) {
                StudioStep.RECORD -> it.copy(step = StudioStep.INTRO, recording = false)
                StudioStep.REVIEW -> it.copy(step = StudioStep.RECORD)
                StudioStep.PREVIEW -> it.copy(step = StudioStep.REVIEW)
                StudioStep.ASSIGN -> it.copy(step = StudioStep.PREVIEW)
                else -> it
            }
        }
        if (_ui.value.step != StudioStep.RECORD) {
            synchronized(lock) { recording = false }
        }
    }

    fun reset() {
        synchronized(lock) {
            recording = false
            buffer.clear()
            lockedHand = null
        }
        segmenter.reset()
        _ui.value = StudioUi(apps = _ui.value.apps)
    }

    /**
     * With 4 or 5 repetitions the last one is held out. It is not used to train,
     * so the preview accuracy is not a training-set score. With exactly 3, all
     * three train and accuracy stays unmeasured until the Testing Lab.
     */
    private fun prepareSamples(raw: List<GestureSample>): List<GestureSample> {
        val holdOut = raw.size >= 4
        return raw.mapIndexed { index, sample ->
            val test = holdOut && index == raw.lastIndex
            sample.copy(
                index = index,
                isTestSample = test,
                usedForTraining = !test,
                features = sample.features ?: FeatureExtractor.sequenceFeatures(sample.frames)
            )
        }
    }
}

fun GestureFeatures.readable(): String {
    val direction = FeatureExtractor.directionLabel(direction)
    return "$durationMs ms · $direction · ${"%.2f".format(avgSpeed)} /s"
}

fun ClassifierConfig.readableThreshold(): String = "%.2f".format(distanceThreshold)
