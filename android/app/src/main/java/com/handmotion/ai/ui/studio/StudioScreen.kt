package com.handmotion.ai.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.domain.label
import com.handmotion.ai.ui.actions.ActionPicker
import com.handmotion.ai.ui.components.CameraPermissionGate
import com.handmotion.ai.ui.components.HandCameraPreview
import com.handmotion.ai.ui.components.InfoBanner
import com.handmotion.ai.ui.components.PhilosophyCard
import com.handmotion.ai.ui.components.SectionLabel
import com.handmotion.ai.ui.theme.Amber
import com.handmotion.ai.ui.theme.Mint
import kotlin.math.roundToInt

@Composable
fun StudioScreen(onOpenLibrary: () -> Unit, onOpenLab: () -> Unit) {
    val vm: StudioViewModel = viewModel()
    val ui by vm.ui.collectAsStateWithLifecycle()
    BackHandler(enabled = ui.step != StudioStep.INTRO && ui.step != StudioStep.SAVED) { vm.back() }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Gesture Studio", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Invent a movement. HandMotion AI learns it from you.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        ui.message?.let {
            Text(it, color = Amber, modifier = Modifier.padding(bottom = 8.dp))
        }
        Box(Modifier.weight(1f)) {
            when (ui.step) {
                StudioStep.INTRO -> Intro(onCreate = vm::startCreate, onLibrary = onOpenLibrary)
                StudioStep.RECORD -> RecordStep(ui, vm)
                StudioStep.REVIEW -> ReviewStep(ui, vm)
                StudioStep.PREVIEW -> PreviewStep(ui, vm)
                StudioStep.ASSIGN -> AssignStep(ui, vm)
                StudioStep.SAVED -> SavedStep(ui, onOpenLab, onOpenLibrary, vm::reset)
            }
        }
    }
}

@Composable
private fun Intro(onCreate: () -> Unit, onLibrary: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PhilosophyCard()
        InfoBanner("There is no built-in gesture set. A movement does nothing until you record it and assign an action.")
        Button(onClick = onCreate, modifier = Modifier.fillMaxWidth()) { Text("Create New Gesture") }
        OutlinedButton(onClick = onLibrary, modifier = Modifier.fillMaxWidth()) { Text("Open my gestures") }
    }
}

@Composable
private fun RecordStep(ui: StudioUi, vm: StudioViewModel) {
    Column(Modifier.fillMaxSize()) {
        CameraPermissionGate {
            HandCameraPreview(
                modifier = Modifier.fillMaxWidth().weight(1f),
                onFrames = vm::onCameraFrames
            )
        }
        Text(
            if (ui.recording) "Recording · ${ui.frameCount} frames" else "Repetitions ${ui.samples.size}/5",
            modifier = Modifier.padding(top = 8.dp)
        )
        if (ui.recording) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            Button(
                onClick = vm::toggleRecording,
                enabled = ui.recording || ui.samples.size < 5,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (ui.recording) "Stop recording" else "Start recording")
            }
            OutlinedButton(
                onClick = vm::openReview,
                enabled = ui.samples.size >= 3 && !ui.recording,
                modifier = Modifier.weight(1f)
            ) { Text("Review") }
        }
        ui.samples.takeLast(2).forEach { sample ->
            val feat = sample.features
            Text(
                "Take ${sample.index + 1}: ${feat?.readable() ?: "${sample.frames.size} frames"}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun ReviewStep(ui: StudioUi, vm: StudioViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = ui.name,
            onValueChange = vm::setName,
            label = { Text("Gesture name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        SectionLabel("Required hand")
        Handedness.entries.forEach { hand ->
            com.handmotion.ai.ui.components.ChoiceRow(
                hand.label(),
                ui.requiredHand == hand,
                { vm.setHand(hand) },
                if (hand == Handedness.UNKNOWN) "Left hand is mirrored so the same pose matches. For a screen direction, pick one hand." else null
            )
        }
        Text("Confidence floor ${(ui.confidence * 100).roundToInt()}%")
        Slider(ui.confidence, { vm.setConfidence(it) }, valueRange = 0f..0.85f)
        Text("Repeat before firing: ${ui.repetitionCount}")
        Slider(
            ui.repetitionCount.toFloat(),
            { vm.setRepetitions(it.roundToInt()) },
            valueRange = 1f..4f,
            steps = 2
        )
        if (ui.samples.size >= 4) {
            InfoBanner("The last repetition will be held out as a test sample. It will not be used to train, and it is not treated as proof of a perfect score.")
        } else {
            InfoBanner("With 3 repetitions, all of them train the gesture. Accuracy is not claimed until you record a held-out test in the Testing Lab.")
        }
        ui.samples.forEach { sample ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Take ${sample.index + 1} · ${sample.features?.readable() ?: "recorded"}", modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.deleteSample(sample.id) }) { Text("Delete") }
            }
        }
        Button(onClick = vm::train, modifier = Modifier.fillMaxWidth()) { Text("Analyze and train") }
        OutlinedButton(onClick = vm::back, modifier = Modifier.fillMaxWidth()) { Text("Record another") }
    }
}

@Composable
private fun PreviewStep(ui: StudioUi, vm: StudioViewModel) {
    Column(Modifier.fillMaxSize()) {
        val eval = ui.heldOutEval
        val evalText = if (eval == null || eval.trials == 0) {
            "Held-out accuracy: not measured. Training repetitions are not scored."
        } else {
            "Held-out tests: ${eval.correct}/${eval.trials} recognized · ${eval.falseDetections} false · ${eval.missed} missed. This is not a guarantee."
        }
        InfoBanner(evalText)
        Text(
            "Preview ${ui.previewHits}/${ui.previewAttempts} matched “${ui.name}”",
            modifier = Modifier.padding(vertical = 6.dp)
        )
        val preview = ui.preview
        Text(
            when {
                preview == null -> "Perform the movement. The skeleton is live."
                preview.gestureId == ui.draft?.id -> "Detected: ${ui.name} · confidence ${"%.2f".format(preview.confidence)} · ${preview.latencyMs} ms"
                preview.gestureId != null -> "Detected a different gesture · ${preview.latencyMs} ms"
                else -> "Not recognized (nearest distance ${"%.2f".format(preview.distance)} / threshold ${"%.2f".format(preview.threshold)})"
            },
            color = if (preview?.gestureId == ui.draft?.id) Mint else MaterialTheme.colorScheme.onSurface
        )
        CameraPermissionGate {
            HandCameraPreview(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp), vm::onCameraFrames)
        }
        Button(onClick = vm::openAssign, modifier = Modifier.fillMaxWidth()) { Text("Assign an action") }
    }
}

@Composable
private fun AssignStep(ui: StudioUi, vm: StudioViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Connect “${ui.name}” to something you want the phone to do.", modifier = Modifier.padding(bottom = 8.dp))
        ActionPicker(ui.action, ui.apps, vm::setAction)
        Button(
            onClick = vm::save,
            enabled = ui.action != null && !ui.saving,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
        ) { Text(if (ui.saving) "Saving…" else "Save gesture") }
    }
}

@Composable
private fun SavedStep(ui: StudioUi, onLab: () -> Unit, onLibrary: () -> Unit, onAnother: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Saved", color = Mint, style = MaterialTheme.typography.titleLarge)
        Text("${ui.name} is in your library with ${ui.draft?.sampleCount ?: 0} training repetitions.")
        Text("Action: ${ui.action?.label() ?: "None"}")
        InfoBanner("It stays in the on-device database across restarts. Compatible updates keep the same database.")
        Button(onClick = onLab, modifier = Modifier.fillMaxWidth()) { Text("Test it in the Lab") }
        OutlinedButton(onClick = onLibrary, modifier = Modifier.fillMaxWidth()) { Text("Open library") }
        TextButton(onClick = onAnother) { Text("Create another gesture") }
    }
}
