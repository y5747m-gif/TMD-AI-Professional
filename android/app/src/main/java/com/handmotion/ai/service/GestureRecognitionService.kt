package com.handmotion.ai.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.handmotion.ai.HandMotionApp
import com.handmotion.ai.R
import com.handmotion.ai.action.CapturedFrame
import com.handmotion.ai.domain.ActionConfig
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.ml.GestureSegmenter
import com.handmotion.ai.ml.HandTracker
import com.handmotion.ai.ml.RecognitionSession
import com.handmotion.ai.ml.pickHand
import com.handmotion.ai.ui.MainActivity
import com.handmotion.ai.util.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Foreground camera service that recognises the user's own gestures and runs
 * the actions they assigned. It loads templates from the on-device database.
 * No network is used.
 */
class GestureRecognitionService : LifecycleService() {

    private val container by lazy { (application as HandMotionApp).container }
    private val session = RecognitionSession()
    private val segmenter = GestureSegmenter()
    private val executor = Executors.newSingleThreadExecutor()
    private var tracker: HandTracker? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var libraryJob: Job? = null
    private var cameraStarted = false
    private var lockedHand: Handedness? = null
    private var lastSeen = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        enterForeground(getString(R.string.service_notification_text))
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            enterForeground("Camera permission is required.")
            stopSelf()
            return START_NOT_STICKY
        }
        container.prefs.listening = true
        RecognitionBus.listening.value = true
        startLibraryLoop()
        startCamera()
        return START_STICKY
    }

    override fun onDestroy() {
        libraryJob?.cancel()
        cameraProvider?.unbindAll()
        tracker?.close()
        executor.shutdown()
        segmenter.reset()
        container.prefs.listening = false
        RecognitionBus.listening.value = false
        super.onDestroy()
    }

    private fun startLibraryLoop() {
        if (libraryJob != null) return
        libraryJob = lifecycleScope.launch {
            while (isActive) {
                val gestures = container.repository.getEnabledGestures()
                val sequences = container.repository.getAllSequences().filter { it.enabled }
                session.update(gestures, sequences)
                delay(1500)
            }
        }
    }

    private fun startCamera() {
        if (cameraStarted) return
        cameraStarted = true
        lifecycleScope.launch {
            val created = HandTracker(this@GestureRecognitionService) { frames -> onFrames(frames) }
            tracker = created
            val error = withContext(Dispatchers.Default) { created.loadBlocking() }
            if (error != null) {
                enterForeground(error)
                return@launch
            }
            try {
                val provider = ProcessCameraProvider.getInstance(this@GestureRecognitionService).await()
                cameraProvider = provider
                val selector = if (container.prefs.useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetResolution(Size(640, 480))
                    .build()
                analysis.setAnalyzer(executor) { proxy ->
                    try {
                        tracker?.detect(proxy)
                        CapturedFrame.jpeg = tracker?.latestJpeg
                    } finally {
                        proxy.close()
                    }
                }
                provider.unbindAll()
                provider.bindToLifecycle(this@GestureRecognitionService, selector, analysis)
                enterForeground(getString(R.string.service_notification_text))
            } catch (e: Exception) {
                enterForeground("Camera unavailable: ${e.message ?: "error"}")
            }
        }
    }

    private fun onFrames(frames: List<HandFrame>) {
        val now = android.os.SystemClock.elapsedRealtime()
        val preferred = if (segmenter.isActive) lockedHand else null
        val hand = pickHand(frames, preferred)
        if (hand == null) {
            if (lastSeen != 0L && now - lastSeen > 400) {
                segmenter.onHandLost()?.let { handleSegment(it) }
                lockedHand = null
            }
            return
        }
        lastSeen = now
        if (!segmenter.isActive) lockedHand = hand.handedness
        if (lockedHand != null && lockedHand != Handedness.UNKNOWN && hand.handedness != lockedHand) return
        segmenter.onFrame(hand)?.let {
            lockedHand = null
            handleSegment(it)
        }
    }

    private fun handleSegment(frames: List<HandFrame>) {
        lifecycleScope.launch {
            val decision = session.onSegment(frames)
            val text = decision.sequenceNote ?: decision.label
            container.prefs.lastRecognition = text
            RecognitionBus.publish(decision)
            enterForeground(text)
            val action = decision.action
            if (action != null && action !is ActionConfig.None) {
                withContext(Dispatchers.Main) { container.actions.execute(action) }
            }
        }
    }

    private fun enterForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, GestureRecognitionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, HandMotionApp.RECOGNITION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.handmotion.ai.STOP_RECOGNITION"
        private const val NOTIF_ID = 42
    }
}

object RecognitionBus {
    private val _events = MutableSharedFlow<RecognitionSession.Decision>(extraBufferCapacity = 32)
    val events = _events.asSharedFlow()
    val listening = MutableStateFlow(false)
    val lastLabel = MutableStateFlow("")

    fun publish(decision: RecognitionSession.Decision) {
        lastLabel.value = decision.sequenceNote ?: decision.label
        _events.tryEmit(decision)
    }
}
