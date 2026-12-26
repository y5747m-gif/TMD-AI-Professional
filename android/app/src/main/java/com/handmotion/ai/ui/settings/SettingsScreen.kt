package com.handmotion.ai.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.handmotion.ai.BuildConfig
import com.handmotion.ai.HandMotionApp
import com.handmotion.ai.action.HandMotionAccessibilityService
import com.handmotion.ai.ml.HandTracker
import com.handmotion.ai.service.GestureRecognitionService
import com.handmotion.ai.service.RecognitionBus
import com.handmotion.ai.ui.components.InfoBanner
import com.handmotion.ai.ui.components.PhilosophyCard

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as HandMotionApp
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var canWrite by remember { mutableStateOf(Settings.System.canWrite(context)) }
    var accessibility by remember { mutableStateOf(HandMotionAccessibilityService.isEnabled()) }
    var frontCamera by remember { mutableStateOf(app.container.prefs.useFrontCamera) }
    val model = HandTracker.isModelPresent(context)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                notificationsGranted = Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                canWrite = Settings.System.canWrite(context)
                accessibility = HandMotionAccessibilityService.isEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val listening by RecognitionBus.listening.collectAsStateWithLifecycle()
    val last by RecognitionBus.lastLabel.collectAsStateWithLifecycle()
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening(context)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        PhilosophyCard()
        InfoBanner(
            "Gesture profiles live in handmotion.db on this phone. Android backup and device transfer include that database, so assigned actions survive restarts and compatible updates. Recognition does not use the network."
        )
        SettingRow("Listen in the background", listening || app.container.prefs.listening) { enabled ->
            if (!enabled) {
                context.stopService(Intent(context, GestureRecognitionService::class.java))
            } else if (!cameraGranted) {
                cameraLauncher.launch(Manifest.permission.CAMERA)
            } else if (!notificationsGranted) {
                if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                startListening(context)
            } else {
                startListening(context)
            }
        }
        Text(
            "Last recognition: ${last.ifBlank { app.container.prefs.lastRecognition.ifBlank { "—" } }}",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SettingRow("Use the front camera while listening", frontCamera) {
            frontCamera = it
            app.container.prefs.useFrontCamera = it
        }
        StatusLine("Hand landmark model", if (model) "Bundled" else "Missing — run scripts/fetch_models.sh and rebuild")
        StatusLine("Camera", if (cameraGranted) "Allowed" else "Not allowed")
        if (!cameraGranted) {
            OutlinedButton(onClick = { cameraLauncher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
        }
        StatusLine("Notifications", if (notificationsGranted) "Allowed" else "Not allowed")
        StatusLine("Accessibility service", if (accessibility) "On" else "Off")
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, modifier = Modifier.fillMaxWidth()) { Text("Open accessibility settings") }
        StatusLine("Modify system settings", if (canWrite) "Allowed" else "Needed for brightness")
        OutlinedButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }, modifier = Modifier.fillMaxWidth()) { Text("Allow brightness changes") }
        Text(
            "System actions such as Back, Home, and Scroll run only after you enable the accessibility service. Opening an app or changing volume does not require it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "HandMotion AI ${BuildConfig.VERSION_NAME} · offline DTW recogniser · no predefined gestures",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun startListening(context: android.content.Context) {
    androidx.core.content.ContextCompat.startForegroundService(
        context,
        Intent(context, GestureRecognitionService::class.java)
    )
}
