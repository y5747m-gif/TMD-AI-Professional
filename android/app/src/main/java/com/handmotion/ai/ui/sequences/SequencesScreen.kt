package com.handmotion.ai.ui.sequences

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.handmotion.ai.HandMotionApp
import com.handmotion.ai.action.AppInfo
import com.handmotion.ai.domain.ActionConfig
import com.handmotion.ai.domain.Gesture
import com.handmotion.ai.domain.GestureSequence
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.domain.label
import com.handmotion.ai.ui.actions.ActionPicker
import com.handmotion.ai.ui.components.ChoiceRow
import com.handmotion.ai.ui.components.InfoBanner
import com.handmotion.ai.ui.components.SectionLabel
import com.handmotion.ai.util.newId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class SequencesViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as HandMotionApp).container.repository
    private val executor = (app as HandMotionApp).container.actions
    private val _sequences = MutableStateFlow<List<GestureSequence>>(emptyList())
    val sequences = _sequences.asStateFlow()
    private val _gestures = MutableStateFlow<List<Gesture>>(emptyList())
    val gestures = _gestures.asStateFlow()
    private val _apps = MutableStateFlow<List<AppInfo>>(emptyList())
    val apps = _apps.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _sequences.value = repo.getAllSequences()
            _gestures.value = repo.getAllGestures()
            _apps.value = runCatching { executor.listInstalledApps() }.getOrDefault(emptyList())
        }
    }

    fun save(sequence: GestureSequence) {
        viewModelScope.launch {
            repo.saveSequence(sequence)
            refresh()
            _message.value = "Sequence saved. It runs only after every step is recognized in order."
        }
    }

    fun setEnabled(sequence: GestureSequence, enabled: Boolean) {
        viewModelScope.launch {
            repo.saveSequence(sequence.copy(enabled = enabled))
            refresh()
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            repo.deleteSequence(id)
            refresh()
        }
    }
}

@Composable
fun SequencesScreen() {
    val vm: SequencesViewModel = viewModel()
    val sequences by vm.sequences.collectAsStateWithLifecycle()
    val gestures by vm.gestures.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<GestureSequence?>(null) }
    var creating by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Sequences", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Gesture 1 → Gesture 2 → Gesture 3 → action. Each step is one you recorded.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        message?.let { Text(it, modifier = Modifier.padding(top = 6.dp)) }
        Button(
            onClick = { creating = true },
            enabled = gestures.size >= 2,
            modifier = Modifier.padding(vertical = 8.dp)
        ) { Text("New sequence") }
        if (gestures.size < 2) {
            InfoBanner("Record at least two gestures in the Studio before a sequence can mean anything.")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(sequences, key = { it.id }) { seq ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(seq.name, style = MaterialTheme.typography.titleMedium)
                                Text(seq.stepGestureIds.joinToString(" → ") { id ->
                                    gestures.firstOrNull { it.id == id }?.name ?: "missing"
                                })
                                Text(seq.action.label(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "Gap ${seq.maxGapMs} ms · ${seq.requiredHand.label()} · confidence ${(seq.recognitionConfidence * 100).roundToInt()}% · repeat ${seq.repetitionCount}",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            Switch(seq.enabled, { vm.setEnabled(seq, it) })
                        }
                        Row {
                            TextButton(onClick = { editing = seq }) { Text("Edit") }
                            TextButton(onClick = { vm.delete(seq.id) }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }
    if (creating || editing != null) {
        SequenceEditor(
            initial = editing,
            gestures = gestures,
            apps = apps,
            onDismiss = { creating = false; editing = null },
            onSave = {
                vm.save(it)
                creating = false
                editing = null
            }
        )
    }
}

@Composable
private fun SequenceEditor(
    initial: GestureSequence?,
    gestures: List<Gesture>,
    apps: List<AppInfo>,
    onDismiss: () -> Unit,
    onSave: (GestureSequence) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var steps by remember { mutableStateOf(initial?.stepGestureIds ?: emptyList()) }
    var gap by remember { mutableStateOf((initial?.maxGapMs ?: 1200L).toFloat()) }
    var confidence by remember { mutableStateOf(initial?.recognitionConfidence ?: 0.35f) }
    var hand by remember { mutableStateOf(initial?.requiredHand ?: Handedness.UNKNOWN) }
    var reps by remember { mutableStateOf(initial?.repetitionCount ?: 1) }
    var cancelId by remember { mutableStateOf(initial?.cancellationGestureId) }
    var action by remember { mutableStateOf<ActionConfig?>(initial?.action) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                if (name.isBlank()) { error = "Name the sequence."; return@TextButton }
                if (steps.size < 2) { error = "Add at least two gestures, in order."; return@TextButton }
                if (action == null || action is ActionConfig.None) { error = "Choose the action that runs when the sequence completes."; return@TextButton }
                onSave(
                    GestureSequence(
                        id = initial?.id ?: newId(),
                        name = name.trim(),
                        enabled = initial?.enabled ?: true,
                        stepGestureIds = steps,
                        maxGapMs = gap.roundToInt().toLong(),
                        recognitionConfidence = confidence,
                        requiredHand = hand,
                        repetitionCount = reps,
                        cancellationGestureId = cancelId,
                        action = action ?: ActionConfig.None,
                        createdAt = initial?.createdAt ?: System.currentTimeMillis()
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text(if (initial == null) "New sequence" else "Edit sequence") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                SectionLabel("Order", Modifier.padding(top = 8.dp))
                steps.forEachIndexed { index, id ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${index + 1}. ${gestures.firstOrNull { it.id == id }?.name ?: id}", modifier = Modifier.weight(1f))
                        TextButton(onClick = { if (index > 0) steps = steps.swap(index, index - 1) }) { Text("Up") }
                        TextButton(onClick = { if (index < steps.lastIndex) steps = steps.swap(index, index + 1) }) { Text("Down") }
                        TextButton(onClick = { steps = steps.filterIndexed { i, _ -> i != index } }) { Text("Remove") }
                    }
                }
                gestures.forEach { gesture ->
                    OutlinedButton(
                        onClick = { if (steps.size < 6) steps = steps + gesture.id },
                        modifier = Modifier.padding(top = 4.dp)
                    ) { Text("Add ${gesture.name}") }
                }
                Text("Max gap between gestures: ${gap.roundToInt()} ms", modifier = Modifier.padding(top = 8.dp))
                Slider(gap, { gap = it }, valueRange = 300f..3000f)
                Text("Recognition confidence ${(confidence * 100).roundToInt()}%")
                Slider(confidence, { confidence = it }, valueRange = 0f..0.9f)
                Text("Full sequence must repeat: $reps")
                Slider(reps.toFloat(), { reps = it.roundToInt().coerceIn(1, 3) }, valueRange = 1f..3f, steps = 1)
                SectionLabel("Required hand")
                Handedness.entries.forEach { option ->
                    ChoiceRow(option.label(), hand == option, { hand = option })
                }
                SectionLabel("Cancellation gesture")
                ChoiceRow("None", cancelId == null, { cancelId = null })
                gestures.forEach { gesture ->
                    ChoiceRow(gesture.name, cancelId == gesture.id, { cancelId = gesture.id })
                }
                ActionPicker(action, apps, { action = it }, allowNone = false)
            }
        }
    )
}

private fun List<String>.swap(i: Int, j: Int): List<String> {
    val copy = toMutableList()
    val tmp = copy[i]
    copy[i] = copy[j]
    copy[j] = tmp
    return copy
}
