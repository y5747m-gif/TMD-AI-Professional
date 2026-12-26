package com.handmotion.ai.ui.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import com.handmotion.ai.action.AppInfo
import com.handmotion.ai.domain.AccessibilityActionType
import com.handmotion.ai.domain.ActionConfig
import com.handmotion.ai.domain.NavigationTarget
import com.handmotion.ai.domain.ScrollDirection
import com.handmotion.ai.domain.SettingsPanel
import com.handmotion.ai.domain.label
import com.handmotion.ai.domain.pretty
import com.handmotion.ai.ui.components.ChoiceRow
import com.handmotion.ai.ui.components.SectionLabel
import kotlin.math.roundToInt

/**
 * Assigns a user gesture (or a sequence) to a phone action.
 * There is no gesture catalogue here — only actions the user can attach.
 */
@Composable
fun ActionPicker(
    selected: ActionConfig?,
    apps: List<AppInfo>,
    onSelect: (ActionConfig) -> Unit,
    allowNone: Boolean = true,
    allowActionSequence: Boolean = true,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        SectionLabel("Action")
        if (allowNone) {
            ChoiceRow("No action", selected is ActionConfig.None || selected == null && false, { onSelect(ActionConfig.None) },
                "Use this when the gesture is only a sequence step or a cancellation.")
        }
        ChoiceRow("Play / pause media", selected is ActionConfig.MediaPlayPause, { onSelect(ActionConfig.MediaPlayPause) })
        ChoiceRow("Back", selected is ActionConfig.Back, { onSelect(ActionConfig.Back) })
        ChoiceRow("Take photo", selected is ActionConfig.TakePhoto, { onSelect(ActionConfig.TakePhoto) })

        val volume = selected as? ActionConfig.Volume
        ChoiceRow("Change volume", volume != null, { onSelect(ActionConfig.Volume(volume?.delta ?: 20)) })
        if (volume != null) {
            DeltaSlider("Volume step", volume.delta) { onSelect(ActionConfig.Volume(it)) }
        }

        val brightness = selected as? ActionConfig.Brightness
        ChoiceRow("Adjust brightness", brightness != null, { onSelect(ActionConfig.Brightness(brightness?.delta ?: 30)) })
        if (brightness != null) {
            DeltaSlider("Brightness step", brightness.delta) { onSelect(ActionConfig.Brightness(it)) }
            Text(
                "Brightness needs the “Modify system settings” permission.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
            )
        }

        val launch = selected as? ActionConfig.LaunchApp
        ChoiceRow("Launch an installed app", launch != null, {
            val first = apps.firstOrNull()
            if (first != null) onSelect(ActionConfig.LaunchApp(first.packageName, first.label))
        })
        if (launch != null) {
            AppChooser(apps, launch) { onSelect(it) }
        }

        val navigate = selected as? ActionConfig.Navigate
        ChoiceRow("Navigate the system", navigate != null, { onSelect(ActionConfig.Navigate(NavigationTarget.HOME)) })
        if (navigate != null) {
            NavigationTarget.entries.forEach { target ->
                ChoiceRow(target.pretty(), navigate.target == target, { onSelect(ActionConfig.Navigate(target)) })
            }
            Text(
                "Home, recents, notifications and split screen need the accessibility service.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
            )
        }

        val scroll = selected as? ActionConfig.Scroll
        ChoiceRow("Scroll", scroll != null, { onSelect(ActionConfig.Scroll(ScrollDirection.DOWN, scroll?.amount ?: 40)) })
        if (scroll != null) {
            ScrollDirection.entries.forEach { dir ->
                ChoiceRow(dir.pretty(), scroll.direction == dir, { onSelect(scroll.copy(direction = dir)) })
            }
            Text("Distance ${scroll.amount}%", modifier = Modifier.padding(start = 12.dp))
            Slider(
                value = scroll.amount.toFloat(),
                onValueChange = { onSelect(scroll.copy(amount = it.roundToInt().coerceIn(10, 100))) },
                valueRange = 10f..100f
            )
        }

        val settings = selected as? ActionConfig.OpenSettings
        ChoiceRow("Open settings", settings != null, { onSelect(ActionConfig.OpenSettings(SettingsPanel.MAIN)) })
        if (settings != null) {
            SettingsPanel.entries.forEach { panel ->
                ChoiceRow(panel.pretty(), settings.panel == panel, { onSelect(ActionConfig.OpenSettings(panel)) })
            }
        }

        val access = selected as? ActionConfig.Accessibility
        ChoiceRow(
            "Accessibility action",
            access != null,
            { onSelect(ActionConfig.Accessibility(AccessibilityActionType.HOME)) },
            "Requires HandMotion AI to be enabled in Accessibility settings."
        )
        if (access != null) {
            AccessibilityActionType.entries.forEach { type ->
                ChoiceRow(type.pretty(), access.action == type, { onSelect(ActionConfig.Accessibility(type)) })
            }
        }

        if (allowActionSequence) {
            val sequence = selected as? ActionConfig.RunSequence
            ChoiceRow(
                "Run an action sequence",
                sequence != null,
                { onSelect(ActionConfig.RunSequence(sequence?.steps ?: listOf(ActionConfig.Back))) },
                "Several actions, in order, from one gesture."
            )
            if (sequence != null) {
                ActionSequenceEditor(sequence, apps) { onSelect(it) }
            }
        }
    }
}

@Composable
private fun DeltaSlider(label: String, delta: Int, onChange: (Int) -> Unit) {
    Text("$label: $delta", modifier = Modifier.padding(start = 12.dp))
    Slider(
        value = delta.toFloat(),
        onValueChange = { onChange(it.roundToInt().coerceIn(-100, 100)) },
        valueRange = -100f..100f
    )
}

@Composable
private fun AppChooser(apps: List<AppInfo>, selected: ActionConfig.LaunchApp, onSelect: (ActionConfig.LaunchApp) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)) {
        Text(if (selected.label.isBlank()) "Choose app" else selected.label)
    }
    if (apps.isEmpty()) {
        Text("No launchable apps were visible. Check the launcher query in the manifest.", modifier = Modifier.padding(12.dp))
    }
    if (open) {
        val filtered = apps.filter {
            query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
        }
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
            title = { Text("Launch app") },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, label = { Text("Search") }, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                        items(filtered, key = { it.packageName }) { app ->
                            ChoiceRow(app.label, app.packageName == selected.packageName, {
                                onSelect(ActionConfig.LaunchApp(app.packageName, app.label))
                                open = false
                            }, app.packageName)
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun ActionSequenceEditor(
    sequence: ActionConfig.RunSequence,
    apps: List<AppInfo>,
    onChange: (ActionConfig.RunSequence) -> Unit
) {
    var adding by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<ActionConfig>(ActionConfig.Back) }
    Column(Modifier.padding(start = 12.dp, bottom = 8.dp)) {
        sequence.steps.forEachIndexed { index, step ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. ${step.label()}", modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    onChange(sequence.copy(steps = sequence.steps.filterIndexed { i, _ -> i != index }))
                }) { Text("Remove") }
            }
        }
        OutlinedButton(onClick = { adding = true }) { Text("Add action step") }
    }
    if (adding) {
        AlertDialog(
            onDismissRequest = { adding = false },
            confirmButton = {
                TextButton(onClick = {
                    onChange(sequence.copy(steps = sequence.steps + draft))
                    adding = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
            title = { Text("Action step") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    ActionPicker(
                        selected = draft,
                        apps = apps,
                        onSelect = { draft = it },
                        allowNone = false,
                        allowActionSequence = false
                    )
                }
            }
        )
    }
}
