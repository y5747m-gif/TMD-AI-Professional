package com.handmotion.ai.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.handmotion.ai.domain.HandFrame
import com.handmotion.ai.domain.HandLandmark
import com.handmotion.ai.domain.Handedness
import java.io.ByteArrayOutputStream

/**
 * On-device MediaPipe hand landmarker.
 *
 * The model file hand_landmarker.task is bundled in assets (see scripts/fetch_models.sh).
 * Nothing is sent off the device. VIDEO mode runs one synchronous detectForVideo()
 * per camera frame, which keeps the image buffer's lifetime obvious.
 *
 * Landmark order: 0 wrist, 1-4 thumb, 5-8 index, 9-12 middle, 13-16 ring, 17-20 pinky.
 */
class HandTracker(
    private val context: Context,
    private val onResult: (List<HandFrame>) -> Unit
) {
    private var landmarker: HandLandmarker? = null
    private var lastTs = 0L
    private var frameCounter = 0

    @Volatile var latestJpeg: ByteArray? = null
        private set

    /** @return null on success, otherwise a message suitable for the UI. */
    fun loadBlocking(): String? {
        return try {
            context.assets.open(MODEL_ASSET).use { /* existence check */ }
            val base = BaseOptions.builder().setModelAssetPath(MODEL_ASSET).build()
            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .build()
            landmarker = HandLandmarker.createFromOptions(context, options)
            null
        } catch (e: Exception) {
            "Hand model failed to load. Run scripts/fetch_models.sh and rebuild. (${e.javaClass.simpleName})"
        }
    }

    /**
     * Detects hands in one camera frame. Always invokes [onResult], with an
     * empty list when no hand is visible, so callers can end a gesture segment.
     * The caller closes [imageProxy] after this returns.
     */
    fun detect(imageProxy: ImageProxy) {
        val frames = try {
            val raw = imageProxyToBitmap(imageProxy)
            val upright = rotateBitmap(raw, imageProxy.imageInfo.rotationDegrees)
            if (upright !== raw) raw.recycle()
            maybeStoreJpeg(upright)
            val mpImage = BitmapImageBuilder(upright).build()
            lastTs = maxOf(lastTs + 1, SystemClock.uptimeMillis())
            val now = SystemClock.elapsedRealtime()
            val parsed = try {
                val result = landmarker?.detectForVideo(mpImage, lastTs)
                val landmarks = result?.landmarks().orEmpty()
                val handed = result?.handednesses().orEmpty()
                landmarks.mapIndexed { index, lm ->
                    val name = handed.getOrNull(index)?.firstOrNull()?.categoryName()
                    HandFrame(
                        landmarks = lm.map { HandLandmark(it.x(), it.y(), it.z()) },
                        handedness = when (name) {
                            "Left" -> Handedness.LEFT
                            "Right" -> Handedness.RIGHT
                            else -> Handedness.UNKNOWN
                        },
                        timestampMs = now
                    )
                }
            } finally {
                mpImage.close()
                if (!upright.isRecycled) upright.recycle()
            }
            parsed
        } catch (_: Exception) {
            emptyList()
        }
        onResult(frames)
    }

    private fun maybeStoreJpeg(bitmap: Bitmap) {
        if (frameCounter++ % 8 != 0) return
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
        latestJpeg = stream.toByteArray()
    }

    fun close() {
        landmarker?.close()
        landmarker = null
    }

    companion object {
        const val MODEL_ASSET = "hand_landmarker.task"

        val SKELETON_CONNECTIONS = listOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 4,
            0 to 5, 5 to 6, 6 to 7, 7 to 8,
            5 to 9, 9 to 10, 10 to 11, 11 to 12,
            9 to 13, 13 to 14, 14 to 15, 15 to 16,
            13 to 17, 17 to 18, 18 to 19, 19 to 20,
            0 to 17
        )

        fun isModelPresent(context: Context): Boolean = try {
            context.assets.open(MODEL_ASSET).use { true }
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * CameraX RGBA_8888 frames match [Bitmap.copyPixelsFromBuffer] byte order.
 * Rows are packed here when the plane has stride padding, without reinterpreting channels.
 */
internal fun imageProxyToBitmap(image: ImageProxy): Bitmap {
    val plane = image.planes[0]
    val buffer = plane.buffer
    val pixelStride = plane.pixelStride.coerceAtLeast(1)
    val rowStride = plane.rowStride
    val width = image.width
    val height = image.height
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    buffer.rewind()
    if (pixelStride == 4 && rowStride == width * 4) {
        bitmap.copyPixelsFromBuffer(buffer)
        return bitmap
    }
    val packed = java.nio.ByteBuffer.allocate(width * height * 4)
    val row = ByteArray(rowStride.coerceAtLeast(1))
    for (y in 0 until height) {
        val length = minOf(rowStride, buffer.remaining())
        if (length <= 0) break
        buffer.get(row, 0, length)
        var x = 0
        var i = 0
        while (x < width && i + 3 < length) {
            packed.put(row[i])
            packed.put(row[i + 1])
            packed.put(row[i + 2])
            packed.put(row[i + 3])
            i += pixelStride
            x++
        }
        while (x < width) {
            packed.put(0); packed.put(0); packed.put(0); packed.put(255.toByte())
            x++
        }
    }
    packed.rewind()
    bitmap.copyPixelsFromBuffer(packed)
    return bitmap
}

internal fun rotateBitmap(src: Bitmap, degrees: Int): Bitmap {
    val normalized = ((degrees % 360) + 360) % 360
    if (normalized == 0) return src
    val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
    return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
}
