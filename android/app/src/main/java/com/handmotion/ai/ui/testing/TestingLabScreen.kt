package com.handmotion.ai.ui.testing

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.handmotion.ai.HandMotionApp
import com.handmotion.ai.domain.Gesture
import com.handmotion.ai.domain.GestureSample
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.ml.DtwClassifier
import com.handmotion.ai.ml.FeatureExtractor
import com.handmotion.ai.ml.GestureSegmenter
import com.handmotion.ai.ml.pickHand
import com.handmotion.ai.ui.components.CameraPermissionGate
import com.handmotion.ai.ui.components.HandCameraPreview
import com.handmotion.ai.ui.components.InfoBanner
import com.handmotion.ai.ui.components.Metric
import com.handmotion.ai.util.newId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LabUi(
    val gestures: List<Gesture> = emptyList(),
    val selectedId: String? = null,
    val eval: DtwClassifier.EvalResult? = null,
    val last: DtwClassifier.Match? = null,
    val lastSegment: List<HandFrame>? = null,
    val sessionAttempts: Int = 0,
    val sessionHits: Int = 0,
    val sessionFalse: Int = 0,
    val sessionMiss: Int = 0,
    val message: String? = null
)

class TestingLabViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as HandMotionApp).container.repository
    private val segmenter = GestureSegmenter()
    private val _ui = MutableStateFlow(LabUi())
    val ui = _ui.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val gestures = repo.getAllGestures()
            val selected = _ui.value.selectedId ?: gestures.firstOrNull()?.id
            _ui.value = _ui.value.copy(gestures = gestures, selectedId = selected)
            if (selected != null) loadEval(selected, gestures)
        }
    }

    fun select(id: String) {
        segmenter.reset()
        _ui.value = _ui.value.copy(
            selectedId = id,
            last = null,
            lastSegment = null,
            sessionAttempts = 0,
            sessionHits = 0,
            sessionFalse = 0,
            sessionMiss = 0,
            message = null
        )
        viewModelScope.launch { loadEval(id, _ui.value.gestures) }
    }

    private suspend fun loadEval(id: String, gestures: List<Gesture>) {
        val samples = repo.getSamples(id)
        val enabled = gestures.map { if (it.id == id) it.copy(enabled = true) else it }.filter { it.enabled || it.id == id }
        val eval = DtwClassifier.evaluate(id, samples, enabled)
        _ui.value = _ui.value.copy(eval = eval)
    }

    fun onCameraFrames(frames: List<HandFrame>) {
        val selected = _ui.value.selectedId ?: return
        if (frames.isEmpty()) {
            segmenter.onHandLost()?.let { onSegment(it, selected) }
            return
        }
        val hand = pickHand(frames) ?: return
        segmenter.onFrame(hand)?.let { onSegment(it, selected) }
    }

    private fun onSegment(segment: List<HandFrame>, expectedId: String) {
        viewModelScope.launch {
            val gestures = repo.getEnabledGestures().let { enabled ->
                val selected = repo.getGesture(expectedId)
                if (selected != null && enabled.none { it.id == expectedId }) enabled + selected.copy(enabled = true) else enabled
            }
            val match = DtwClassifier.classify(segment, gestures)
            val hit = match.gestureId == expectedId
            val falseDet = match.accepted && match.gestureId != null && match.gestureId != expectedId
            val miss = !hit && !falseDet
            _ui.value = _ui.value.copy(
                last = match,
                lastSegment = segment,
                sessionAttempts = _ui.value.sessionAttempts + 1,
                sessionHits = _ui.value.sessionHits + if (hit) 1 else 0,
                sessionFalse = _ui.value.sessionFalse + if (falseDet) 1 else 0,
                sessionMiss = _ui.value.sessionMiss + if (miss) 1 else 0
            )
        }
    }

    fun saveLastAsTest() {
        val state = _ui.value
        val segment = state.lastSegment ?: return
        val id = state.selectedId ?: return
        viewModelScope.launch {
            val gesture = repo.getGesture(id) ?: return@launch
            val existing = repo.getSamples(id)
            val sample = GestureSample(
                id = newId(),
                gestureId = id,
                index = existing.size,
                frames = segment,
                features = FeatureExtractor.sequenceFeatures(segment, gesture.classifier.mirrorLeft),
                usedForTraining = false,
                isTestSample = true,
                createdAt = System.currentTimeMillis()
            )
            repo.insertSample(sample)
            loadEval(id, repo.getAllGestures().also { all -> _ui.value = _ui.value.copy(gestures = all) })
            _ui.value = _ui.value.copy(message = "Saved as a held-out test only. The classifier was not retrained, and this is not scored as training accuracy.")
        }
    }
}

@Composable
fun TestingLabScreen() {
    val vm: TestingLabViewModel = viewModel()
    val ui by vm.ui.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    val selected = ui.gestures.firstOrNull { it.id == ui.selectedId }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Testing Lab", style = MaterialTheme.typography.headlineMedium)
        InfoBanner(
            "Accuracy is counted only on held-out test repetitions. A gesture is never called 100% accurate from the samples that trained it.",
            Modifier.padding(vertical = 8.dp)
        )
        if (ui.gestures.isEmpty()) {
            Text("Record a gesture in the Studio first.")
            return@Column
        }
        OutlinedButton(onClick = { picking = true }) {
            Text(selected?.name ?: "Choose gesture")
        }
        val eval = ui.eval
        Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Saved held-out tests", style = MaterialTheme.typography.titleMedium)
                if (eval == null || eval.trials == 0) {
                    Text("Not measured yet. Record a test repetition below. Training samples are excluded on purpose.")
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Metric("Recognized", "${eval.correct}/${eval.trials}")
                        Metric("False detections", eval.falseDetections.toString())
                        Metric("Missed", eval.missed.toString())
                        Metric("Latency", "${eval.avgLatencyMs.roundToInt()} ms")
                    }
                    Text(
                        "This describes ${eval.trials} held-out test${if (eval.trials == 1) "" else "s"}, not the training set, and it is not a promise about the next attempt.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        val last = ui.last
        Text(
            buildString {
                append("Expected: ${selected?.name ?: "—"}\n")
                append(
                    when {
                        last == null -> "Detected: —"
                        last.gestureId != null -> "Detected: ${ui.gestures.firstOrNull { it.id == last.gestureId }?.name ?: last.gestureId} · ${"%.2f".format(last.confidence)} · ${last.latencyMs} ms"
                        else -> "Detected: not recognized · nearest ${ui.gestures.firstOrNull { it.id == last.nearestGestureId }?.name ?: "—"} · ${last.latencyMs} ms"
                    }
                )
            },
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text("This session: ${ui.sessionHits} success · ${ui.sessionFalse} false · ${ui.sessionMiss} miss · ${ui.sessionAttempts} attempts")
        ui.message?.let { Text(it, modifier = Modifier.padding(vertical = 4.dp)) }
        CameraPermissionGate {
            HandCameraPreview(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp), vm::onCameraFrames)
        }
        Button(
            onClick = vm::saveLastAsTest,
            enabled = ui.lastSegment != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save this attempt as a held-out test") }
        Text(
            "Actions are not executed in the Lab.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
    }

    if (picking) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
            title = { Text("Expected gesture") },
            text = {
                Column {
                    ui.gestures.forEach { gesture ->
                        TextButton(onClick = { vm.select(gesture.id); picking = false }) {
                            Text(gesture.name + if (gesture.enabled) "" else " (disabled)")
                        }
                    }
                }
            }
        )
    }
}

private fun Double.roundToInt(): Int = kotlin.math.round(this).toInt()
