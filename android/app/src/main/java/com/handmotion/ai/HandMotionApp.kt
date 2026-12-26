package com.handmotion.ai

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.room.Room
import androidx.room.RoomDatabase
import com.handmotion.ai.action.ActionExecutor
import com.handmotion.ai.data.AppDatabase
import com.handmotion.ai.data.GestureRepository
import com.handmotion.ai.data.Prefs

class HandMotionApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        createRecognitionChannel()
    }

    private fun createRecognitionChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            RECOGNITION_CHANNEL_ID,
            getString(R.string.service_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.service_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val RECOGNITION_CHANNEL_ID = "handmotion_recognition"
    }
}

class AppContainer(app: Application) {
    val prefs = Prefs(app)
    val database: AppDatabase by lazy {
        Room.databaseBuilder(app, AppDatabase::class.java, AppDatabase.DB_NAME)
            // No destructive migration. A future schema change must add a Migration
            // so existing gesture profiles and assigned actions are kept.
            // TRUNCATE keeps the database in one file so backup/transfer is complete.
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
    }
    val repository: GestureRepository by lazy { GestureRepository(database) }
    val actions = ActionExecutor(app)
}
