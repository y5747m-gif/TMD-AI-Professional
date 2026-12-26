package com.handmotion.ai.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update

/**
 * Personal gesture library.
 *
 * The database file is handmotion.db. Backup rules include it so user-created
 * gestures and their assigned actions survive restarts, device transfer, and
 * compatible app updates. Schema changes must ship with a Room migration —
 * never a destructive fallback — or those profiles would be wiped.
 */

@Entity(tableName = "gestures")
data class GestureEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val enabled: Boolean,
    val confidenceThreshold: Float,
    val requiredHand: String,
    val repetitionCount: Int,
    val cancellationGestureId: String?,
    val actionJson: String,
    val classifierJson: String,
    val sampleCount: Int,
    val notes: String
)

@Entity(
    tableName = "gesture_samples",
    indices = [Index("gestureId"), Index("isTestSample")]
)
data class GestureSampleEntity(
    @PrimaryKey val id: String,
    val gestureId: String,
    val sampleIndex: Int,
    val framesJson: String,
    val featuresJson: String?,
    val usedForTraining: Boolean,
    val isTestSample: Boolean,
    val createdAt: Long
)

@Entity(tableName = "sequences")
data class SequenceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val enabled: Boolean,
    val stepGestureIdsJson: String,
    val maxGapMs: Long,
    val recognitionConfidence: Float,
    val requiredHand: String,
    val repetitionCount: Int,
    val cancellationGestureId: String?,
    val actionJson: String,
    val createdAt: Long
)

@Dao
interface GestureDao {
    @Query("SELECT * FROM gestures ORDER BY createdAt DESC")
    suspend fun getAll(): List<GestureEntity>

    @Query("SELECT * FROM gestures WHERE enabled = 1 ORDER BY createdAt DESC")
    suspend fun getEnabled(): List<GestureEntity>

    @Query("SELECT * FROM gestures WHERE id = :id")
    suspend fun getById(id: String): GestureEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(gesture: GestureEntity)

    @Update
    suspend fun update(gesture: GestureEntity)

    @Delete
    suspend fun delete(gesture: GestureEntity)

    @Query("DELETE FROM gestures WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SampleDao {
    @Query("SELECT * FROM gesture_samples WHERE gestureId = :gestureId ORDER BY sampleIndex ASC")
    suspend fun getByGesture(gestureId: String): List<GestureSampleEntity>

    @Query("SELECT * FROM gesture_samples WHERE gestureId = :gestureId AND isTestSample = 0")
    suspend fun getTrainingByGesture(gestureId: String): List<GestureSampleEntity>

    @Query("SELECT * FROM gesture_samples WHERE gestureId = :gestureId AND isTestSample = 1")
    suspend fun getTestByGesture(gestureId: String): List<GestureSampleEntity>

    @Query("SELECT COUNT(*) FROM gesture_samples WHERE gestureId = :gestureId AND isTestSample = 1")
    suspend fun countTest(gestureId: String): Int

    @Query("SELECT COUNT(*) FROM gesture_samples WHERE gestureId = :gestureId AND isTestSample = 0")
    suspend fun countTraining(gestureId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(sample: GestureSampleEntity)

    @Query("DELETE FROM gesture_samples WHERE gestureId = :gestureId")
    suspend fun deleteByGesture(gestureId: String)

    @Query("DELETE FROM gesture_samples WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SequenceDao {
    @Query("SELECT * FROM sequences ORDER BY createdAt DESC")
    suspend fun getAll(): List<SequenceEntity>

    @Query("SELECT * FROM sequences WHERE id = :id")
    suspend fun getById(id: String): SequenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(sequence: SequenceEntity)

    @Update
    suspend fun update(sequence: SequenceEntity)

    @Delete
    suspend fun delete(sequence: SequenceEntity)

    @Query("DELETE FROM sequences WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [GestureEntity::class, GestureSampleEntity::class, SequenceEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun gestureDao(): GestureDao
    abstract fun sampleDao(): SampleDao
    abstract fun sequenceDao(): SequenceDao

    companion object {
        const val DB_NAME = "handmotion.db"
    }
}
