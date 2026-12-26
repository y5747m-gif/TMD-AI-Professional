package com.handmotion.ai.ui.library

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.LaunchedEffect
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
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.domain.label
import com.handmotion.ai.ml.DtwClassifier
import com.handmotion.ai.ui.actions.ActionPicker
import com.handmotion.ai.ui.components.ChoiceRow
import com.handmotion.ai.ui.components.InfoBanner
import com.handmotion.ai.ui.components.formatWhen
import com.handmotion.ai.ui.theme.Amber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class GestureRow(val gesture: Gesture, val testCount: Int)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as HandMotionApp).container.repository
    private val executor = (app as HandMotionApp).container.actions
    private val _rows = MutableStateFlow<List<GestureRow>>(emptyList())
    val rows = _rows.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _apps = MutableStateFlow<List<AppInfo>>(emptyList())
    val apps = _apps.asStateFlow()
    private val events = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val fileRequests = events.asSharedFlow()
    var pendingText: String? = null
        private set

    init {
        refresh()
        viewModelScope.launch { _apps.value = runCatching { executor.listInstalledApps() }.getOrDefault(emptyList()) }
    }

    fun refresh() {
        viewModelScope.launch {
            val gestures = repo.getAllGestures()
            _rows.value = gestures.map { g -> GestureRow(g, repo.countTestSamples(g.id)) }
        }
    }

    fun setEnabled(gesture: Gesture, enabled: Boolean) {
        viewModelScope.launch {
            repo.updateGesture(gesture.copy(enabled = enabled))
            refresh()
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            repo.deleteGesture(id)
            refresh()
        }
    }

    fun duplicate(id: String) {
        viewModelScope.launch {
            repo.duplicateGesture(id)
            refresh()
            _message.value = "Copy saved, disabled until you turn it on."
        }
    }

    fun saveEdit(original: Gesture, edited: Gesture) {
        viewModelScope.launch {
            val updated = if (original.requiredHand != edited.requiredHand) {
                val samples = repo.getSamples(edited.id)
                val training = samples.filter { it.usedForTraining && !it.isTestSample }
                val classifier = if (training.size >= 2) {
                    DtwClassifier.train(training, edited.requiredHand == Handedness.UNKNOWN)
                } else {
                    edited.classifier
                }
                edited.copy(classifier = classifier, sampleCount = training.size)
            } else {
                edited
            }
            repo.updateGesture(updated)
            refresh()
            _message.value = "Saved. Test samples were not folded into training."
        }
    }

    fun exportOne(id: String) {
        viewModelScope.launch {
            pendingText = repo.exportGesture(id)
            if (pendingText == null) _message.value = "Could not export that gesture."
            else events.emit("handmotion-gesture.json")
        }
    }

    fun exportAll() {
        viewModelScope.launch {
            pendingText = repo.exportLibrary()
            events.emit("handmotion-library.json")
        }
    }

    fun writePending(uri: Uri) {
        val text = pendingText ?: return
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            app.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            pendingText = null
            withContext(Dispatchers.Main) { _message.value = "Export written." }
        }
    }

    fun importFrom(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }
            if (text.isBlank()) {
                _message.value = "That file was empty."
                return@launch
            }
            try {
                repo.importAny(text)
                refresh()
                _message.value = "Import saved as new gestures, so existing ones were not overwritten."
            } catch (e: Exception) {
                _message.value = "Import failed: ${e.message ?: "unreadable file"}"
            }
        }
    }
}

@Composable
fun LibraryScreen() {
    val vm: LibraryViewModel = viewModel()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Gesture?>(null) }
    var deleting by remember { mutableStateOf<Gesture?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.writePending(uri)
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFrom(uri)
    }
    LaunchedEffect(Unit) {
        vm.fileRequests.collect { name -> saveLauncher.launch(name) }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("My gestures", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Your recordings, classifier, and assigned actions. Nothing here was predefined.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        message?.let { Text(it, color = Amber, modifier = Modifier.padding(top = 6.dp)) }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import") }
            OutlinedButton(onClick = vm::exportAll, enabled = rows.isNotEmpty()) { Text("Export all") }
        }
        if (rows.isEmpty()) {
            InfoBanner("You have not created any gestures yet. Record the first one in the Studio.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(rows, key = { it.gesture.id }) { row ->
                    GestureCard(
                        row = row,
                        onEnabled = { vm.setEnabled(row.gesture, it) },
                        onEdit = { editing = row.gesture },
                        onDuplicate = { vm.duplicate(row.gesture.id) },
                        onExport = { vm.exportOne(row.gesture.id) },
                        onDelete = { deleting = row.gesture }
                    )
                }
            }
        }
    }

    editing?.let { gesture ->
        EditGestureDialog(
            gesture = gesture,
            apps = apps,
            onDismiss = { editing = null },
            onSave = {
                vm.saveEdit(gesture, it)
                editing = null
            }
        )
    }
    deleting?.let { gesture ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${gesture.name}?") },
            text = { Text("The recording, classifier, and assigned action are removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(gesture.id)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun GestureCard(
    row: GestureRow,
    onEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val g = row.gesture
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(g.name, style = MaterialTheme.typography.titleMedium)
                    Text(g.action.label(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = g.enabled, onCheckedChange = onEnabled)
            }
            Text(
                "${g.sampleCount} training · ${row.testCount} held-out tests · confidence ${(g.confidenceThreshold * 100).roundToInt()}% · ${g.requiredHand.label()}",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(formatWhen(g.createdAt), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Row {
                TextButton(onClick = onEdit) { Text("Edit") }
                TextButton(onClick = onDuplicate) { Text("Duplicate") }
                TextButton(onClick = onExport) { Text("Export") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun EditGestureDialog(
    gesture: Gesture,
    apps: List<AppInfo>,
    onDismiss: () -> Unit,
    onSave: (Gesture) -> Unit
) {
    var name by remember { mutableStateOf(gesture.name) }
    var notes by remember { mutableStateOf(gesture.notes) }
    var confidence by remember { mutableStateOf(gesture.confidenceThreshold) }
    var hand by remember { mutableStateOf(gesture.requiredHand) }
    var reps by remember { mutableStateOf(gesture.repetitionCount) }
    var action by remember { mutableStateOf(gesture.action) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    gesture.copy(
                        name = name.trim().ifBlank { gesture.name },
                        notes = notes,
                        confidenceThreshold = confidence,
                        requiredHand = hand,
                        repetitionCount = reps,
                        action = action
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Edit ${gesture.name}") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                Text("Confidence ${(confidence * 100).roundToInt()}%", modifier = Modifier.padding(top = 8.dp))
                Slider(confidence, { confidence = it }, valueRange = 0f..0.85f)
                Text("Repetitions before firing: $reps")
                Slider(reps.toFloat(), { reps = it.roundToInt().coerceIn(1, 4) }, valueRange = 1f..4f, steps = 2)
                Handedness.entries.forEach { option ->
                    ChoiceRow(option.label(), hand == option, { hand = option })
                }
                if (hand != gesture.requiredHand) {
                    InfoBanner("Changing the hand retrains normalization from the saved training repetitions. Held-out tests stay held out.")
                }
                ActionPicker(action, apps, { action = it })
            }
        }
    )
}
