package com.handmotion.ai.camera

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.ml.HandTracker
import com.handmotion.ai.util.await
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * CameraX preview + analysis for the Studio and the Testing Lab.
 * Landmark callbacks arrive on the analyzer thread; collectors must be thread-safe.
 */
class CameraSource(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val onFrames: (List<HandFrame>) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val analyzerExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var tracker: HandTracker? = null
    private var provider: ProcessCameraProvider? = null
    private var facing = CameraSelector.DEFAULT_FRONT_CAMERA
    private var started = false

    private val _latest = MutableStateFlow<List<HandFrame>>(emptyList())
    val latest: StateFlow<List<HandFrame>> = _latest

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    private val _facingFront = MutableStateFlow(true)
    val facingFront: StateFlow<Boolean> = _facingFront

    fun start() {
        if (started) return
        started = true
        scope.launch {
            val created = HandTracker(context) { frames ->
                _latest.value = frames
                onFrames(frames)
            }
            tracker = created
            val errorMessage = withContext(Dispatchers.Default) { created.loadBlocking() }
            if (errorMessage != null) {
                _error.value = errorMessage
                _ready.value = false
                return@launch
            }
            bind()
        }
    }

    fun toggleFacing() {
        facing = if (facing == CameraSelector.DEFAULT_FRONT_CAMERA) {
            CameraSelector.DEFAULT_BACK_CAMERA
        } else {
            CameraSelector.DEFAULT_FRONT_CAMERA
        }
        _facingFront.value = facing == CameraSelector.DEFAULT_FRONT_CAMERA
        scope.launch { bind() }
    }

    fun currentJpeg(): ByteArray? = tracker?.latestJpeg

    private suspend fun bind() {
        try {
            val cameraProvider = provider ?: ProcessCameraProvider.getInstance(context).await().also {
                provider = it
            }
            val rotation = previewView.display?.rotation ?: android.view.Surface.ROTATION_0
            val preview = Preview.Builder()
                .setTargetRotation(rotation)
                .build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setTargetRotation(rotation)
                .setTargetResolution(Size(640, 480))
                .build()
            analysis.setAnalyzer(analyzerExecutor) { proxy ->
                try {
                    tracker?.detect(proxy)
                } finally {
                    proxy.close()
                }
            }
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(lifecycleOwner, facing, preview, analysis)
            _ready.value = true
            _error.value = null
        } catch (e: Exception) {
            _error.value = "Camera error: ${e.message ?: e.javaClass.simpleName}"
            _ready.value = false
        }
    }

    fun stop() {
        started = false
        runCatching { provider?.unbindAll() }
        tracker?.close()
        tracker = null
        analyzerExecutor.shutdown()
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
