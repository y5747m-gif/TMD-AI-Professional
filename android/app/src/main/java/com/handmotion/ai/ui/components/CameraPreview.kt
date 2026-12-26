package com.handmotion.ai.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.handmotion.ai.camera.CameraSource
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.ml.HandTracker
import com.handmotion.ai.ml.pickHand
import com.handmotion.ai.service.GestureRecognitionService
import com.handmotion.ai.ui.theme.Cyan
import kotlinx.coroutines.delay

/**
 * Live camera with a hand skeleton drawn over the preview.
 * Stops background listening first so the two camera clients do not fight.
 */
@Composable
fun CameraPermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (!granted) {
        Column(Modifier.padding(20.dp)) {
            Text(
                "The camera is how HandMotion AI learns a gesture. Frames are processed on this phone and are not uploaded.",
                style = MaterialTheme.typography.bodyLarge
            )
            Button(
                onClick = { launcher.launch(Manifest.permission.CAMERA) },
                modifier = Modifier.padding(top = 16.dp)
            ) { Text("Allow camera") }
        }
    } else {
        content()
    }
}

@Composable
fun HandCameraPreview(
    modifier: Modifier = Modifier,
    onFrames: (List<HandFrame>) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val callback by rememberUpdatedState(onFrames)
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val source = remember(lifecycleOwner, previewView) {
        CameraSource(
            context = context.applicationContext,
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            onFrames = { callback(it) }
        )
    }
    LaunchedEffect(source) {
        context.stopService(Intent(context, GestureRecognitionService::class.java))
        delay(350)
        source.start()
    }
    DisposableEffect(source) {
        onDispose { source.stop() }
    }
    val latest by source.latest.collectAsStateWithLifecycle()
    val error by source.error.collectAsStateWithLifecycle()
    val ready by source.ready.collectAsStateWithLifecycle()
    val facingFront by source.facingFront.collectAsStateWithLifecycle()

    Box(modifier) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val hand = pickHand(latest) ?: return@Canvas
            drawSkeleton(hand, mirror = facingFront)
        }
        IconButton(
            onClick = { source.toggleFacing() },
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
        ) {
            Icon(Icons.Filled.Cached, contentDescription = "Switch camera", tint = Color.White)
        }
        val banner = error ?: if (!ready) "Starting camera…" else null
        if (banner != null) {
            Text(
                banner,
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSkeleton(frame: HandFrame, mirror: Boolean) {
    if (frame.landmarks.size < 21) return
    fun point(index: Int): Offset {
        val lm = frame.landmarks[index]
        val x = if (mirror) 1f - lm.x else lm.x
        return Offset(x * size.width, lm.y * size.height)
    }
    val stroke = 3.dp.toPx()
    for ((a, b) in HandTracker.SKELETON_CONNECTIONS) {
        drawLine(Cyan, point(a), point(b), strokeWidth = stroke, cap = StrokeCap.Round)
    }
    for (i in 0 until 21) {
        drawCircle(Color.White, radius = 4.dp.toPx(), center = point(i))
    }
}
