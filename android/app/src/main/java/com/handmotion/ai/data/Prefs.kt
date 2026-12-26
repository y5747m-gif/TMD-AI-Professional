package com.handmotion.ai.data

import android.content.Context

/** Small preferences that must survive restarts. Gesture data itself lives in Room. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("handmotion_prefs", Context.MODE_PRIVATE)

    var listening: Boolean
        get() = sp.getBoolean(KEY_LISTENING, false)
        set(value) = sp.edit().putBoolean(KEY_LISTENING, value).apply()

    var useFrontCamera: Boolean
        get() = sp.getBoolean(KEY_FRONT, true)
        set(value) = sp.edit().putBoolean(KEY_FRONT, value).apply()

    var lastRecognition: String
        get() = sp.getString(KEY_LAST, "").orEmpty()
        set(value) = sp.edit().putString(KEY_LAST, value).apply()

    companion object {
        private const val KEY_LISTENING = "listening"
        private const val KEY_FRONT = "front_camera"
        private const val KEY_LAST = "last_recognition"
    }
}
