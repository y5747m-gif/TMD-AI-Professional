package com.handmotion.ai.action

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.handmotion.ai.domain.AccessibilityActionType
import com.handmotion.ai.domain.ActionConfig
import com.handmotion.ai.domain.NavigationTarget
import com.handmotion.ai.domain.ScrollDirection
import com.handmotion.ai.domain.SettingsPanel
import java.io.File

/**
 * Executes the action a user assigned to one of their own gestures.
 * Recognition itself never leaves the device; these are local system actions.
 */
class ActionExecutor(private val context: Context) {

    fun listInstalledApps(): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        return pm.queryIntentActivities(intent, 0)
            .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun execute(action: ActionConfig) {
        try {
            when (action) {
                ActionConfig.None -> Unit
                is ActionConfig.LaunchApp -> launchApp(action.packageName)
                ActionConfig.MediaPlayPause -> toggleMedia()
                is ActionConfig.Volume -> changeVolume(action.delta)
                is ActionConfig.Brightness -> changeBrightness(action.delta)
                ActionConfig.TakePhoto -> takePhoto()
                is ActionConfig.Navigate -> navigate(action.target)
                is ActionConfig.Scroll -> scroll(action.direction, action.amount)
                ActionConfig.Back -> if (!HandMotionAccessibilityService.back()) hintAccessibility()
                is ActionConfig.OpenSettings -> openSettings(action.panel)
                is ActionConfig.Accessibility -> accessibility(action.action)
                is ActionConfig.RunSequence -> action.steps.forEach { execute(it) }
            }
        } catch (e: Exception) {
            toast("Action failed: ${e.message ?: "unknown error"}")
        }
    }

    private fun launchApp(packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            toast("App not installed: $packageName")
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private fun toggleMedia() {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        audio.dispatchMediaKeyEvent(down)
        audio.dispatchMediaKeyEvent(up)
    }

    private fun changeVolume(delta: Int) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val direction = if (delta >= 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        val steps = (kotlin.math.abs(delta) / 15).coerceIn(1, 6)
        repeat(steps) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun changeBrightness(delta: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(context)) {
            toast("Allow HandMotion AI to modify system settings for brightness.")
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = android.net.Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            return
        }
        val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val next = (current + delta).coerceIn(1, 255)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
    }

    private fun takePhoto() {
        val jpeg = CapturedFrame.jpeg
        if (jpeg != null && jpeg.isNotEmpty()) {
            saveJpeg(jpeg)
            return
        }
        val dir = File(context.getExternalFilesDir(null), "HandMotion/Photos").apply { mkdirs() }
        val file = File(dir, "hm_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            context.startActivity(intent)
        } else {
            toast("No camera app available, and background capture has no frame yet.")
        }
    }

    private fun saveJpeg(jpeg: ByteArray) {
        try {
            val name = "handmotion_${System.currentTimeMillis()}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HandMotion")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(jpeg) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                toast("Photo saved to Pictures/HandMotion")
                return
            }
        } catch (_: Exception) {
            // Fall through to app-specific storage.
        }
        val dir = File(context.getExternalFilesDir(null), "HandMotion/Photos").apply { mkdirs() }
        val file = File(dir, "hm_${System.currentTimeMillis()}.jpg")
        file.writeBytes(jpeg)
        toast("Photo saved in app storage")
    }

    private fun navigate(target: NavigationTarget) {
        val ok = when (target) {
            NavigationTarget.HOME -> HandMotionAccessibilityService.home()
            NavigationTarget.RECENTS -> HandMotionAccessibilityService.recents()
            NavigationTarget.QUICK_SETTINGS -> HandMotionAccessibilityService.quickSettings()
            NavigationTarget.NOTIFICATIONS -> HandMotionAccessibilityService.notifications()
            NavigationTarget.SPLIT_SCREEN -> HandMotionAccessibilityService.splitScreen()
        }
        if (!ok) hintAccessibility()
    }

    private fun scroll(direction: ScrollDirection, amount: Int) {
        if (!HandMotionAccessibilityService.swipe(direction, amount)) hintAccessibility()
    }

    private fun accessibility(type: AccessibilityActionType) {
        val ok = when (type) {
            AccessibilityActionType.HOME -> HandMotionAccessibilityService.home()
            AccessibilityActionType.RECENTS -> HandMotionAccessibilityService.recents()
            AccessibilityActionType.BACK -> HandMotionAccessibilityService.back()
            AccessibilityActionType.NOTIFICATIONS -> HandMotionAccessibilityService.notifications()
            AccessibilityActionType.QUICK_SETTINGS -> HandMotionAccessibilityService.quickSettings()
            AccessibilityActionType.SPLIT_SCREEN -> HandMotionAccessibilityService.splitScreen()
        }
        if (!ok) hintAccessibility()
    }

    private fun openSettings(panel: SettingsPanel) {
        val action = when (panel) {
            SettingsPanel.WIFI -> Settings.ACTION_WIFI_SETTINGS
            SettingsPanel.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SettingsPanel.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
            SettingsPanel.SOUND -> Settings.ACTION_SOUND_SETTINGS
            SettingsPanel.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            SettingsPanel.MAIN -> Settings.ACTION_SETTINGS
        }
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun hintAccessibility() {
        toast("Enable HandMotion AI under Accessibility settings to run this action.")
    }

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}

data class AppInfo(val packageName: String, val label: String)

/** Latest camera JPEG captured by the recogniser, so "take photo" works while listening. */
object CapturedFrame {
    @Volatile var jpeg: ByteArray? = null
}
