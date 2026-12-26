package com.handmotion.ai.data

import com.handmotion.ai.domain.ActionConfig
import com.handmotion.ai.domain.Gesture
import com.handmotion.ai.domain.GestureSample
import com.handmotion.ai.domain.GestureSequence
import com.handmotion.ai.domain.Handedness
import com.handmotion.ai.util.JsonUtil
import com.handmotion.ai.util.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class GestureExport(
    val schemaVersion: Int = 1,
    val gesture: Gesture,
    val samples: List<GestureSample>
)

@Serializable
data class LibraryExport(
    val schemaVersion: Int = 1,
    val app: String = "HandMotion AI",
    val gestures: List<GestureExport>,
    val sequences: List<GestureSequence>
)

class GestureRepository(private val db: AppDatabase) {

    suspend fun saveGesture(gesture: Gesture, samples: List<GestureSample>) = withContext(Dispatchers.IO) {
        db.gestureDao().insert(gesture.toEntity())
        db.sampleDao().deleteByGesture(gesture.id)
        samples.forEach { db.sampleDao().insert(it.toEntity()) }
    }

    suspend fun updateGesture(gesture: Gesture) = withContext(Dispatchers.IO) {
        db.gestureDao().update(gesture.toEntity())
    }

    suspend fun insertSample(sample: GestureSample) = withContext(Dispatchers.IO) {
        db.sampleDao().insert(sample.toEntity())
    }

    suspend fun deleteGesture(id: String) = withContext(Dispatchers.IO) {
        db.gestureDao().deleteById(id)
        db.sampleDao().deleteByGesture(id)
    }

    suspend fun duplicateGesture(id: String): Gesture? = withContext(Dispatchers.IO) {
        val existing = db.gestureDao().getById(id)?.toDomain() ?: return@withContext null
        val copyId = newId()
        val copy = existing.copy(
            id = copyId,
            name = "${existing.name} (copy)",
            createdAt = System.currentTimeMillis(),
            enabled = false
        )
        db.gestureDao().insert(copy.toEntity())
        db.sampleDao().getByGesture(id).forEach { sample ->
            db.sampleDao().insert(
                sample.toDomain().copy(id = newId(), gestureId = copyId).toEntity()
            )
        }
        copy
    }

    suspend fun getGesture(id: String): Gesture? = withContext(Dispatchers.IO) {
        db.gestureDao().getById(id)?.toDomain()
    }

    suspend fun getAllGestures(): List<Gesture> = withContext(Dispatchers.IO) {
        db.gestureDao().getAll().map { it.toDomain() }
    }

    suspend fun getEnabledGestures(): List<Gesture> = withContext(Dispatchers.IO) {
        db.gestureDao().getEnabled().map { it.toDomain() }
    }

    suspend fun getSamples(gestureId: String): List<GestureSample> = withContext(Dispatchers.IO) {
        db.sampleDao().getByGesture(gestureId).map { it.toDomain() }
    }

    suspend fun getTrainingSamples(gestureId: String): List<GestureSample> = withContext(Dispatchers.IO) {
        db.sampleDao().getTrainingByGesture(gestureId).map { it.toDomain() }
    }

    suspend fun getTestSamples(gestureId: String): List<GestureSample> = withContext(Dispatchers.IO) {
        db.sampleDao().getTestByGesture(gestureId).map { it.toDomain() }
    }

    suspend fun countTestSamples(gestureId: String): Int = withContext(Dispatchers.IO) {
        db.sampleDao().countTest(gestureId)
    }

    suspend fun countTrainingSamples(gestureId: String): Int = withContext(Dispatchers.IO) {
        db.sampleDao().countTraining(gestureId)
    }

    suspend fun saveSequence(sequence: GestureSequence) = withContext(Dispatchers.IO) {
        db.sequenceDao().insert(sequence.toEntity())
    }

    suspend fun getAllSequences(): List<GestureSequence> = withContext(Dispatchers.IO) {
        db.sequenceDao().getAll().map { it.toDomain() }
    }

    suspend fun deleteSequence(id: String) = withContext(Dispatchers.IO) {
        db.sequenceDao().deleteById(id)
    }

    suspend fun exportGesture(id: String): String? = withContext(Dispatchers.IO) {
        val gesture = db.gestureDao().getById(id)?.toDomain() ?: return@withContext null
        val samples = db.sampleDao().getByGesture(id).map { it.toDomain() }
        JsonUtil.encode(GestureExport(gesture = gesture.copy(sampleCount = samples.count { it.usedForTraining }), samples = samples))
    }

    suspend fun importGesture(json: String): Gesture = withContext(Dispatchers.IO) {
        val exp = JsonUtil.decode<GestureExport>(json)
        require(exp.schemaVersion <= 1) { "This export is from a newer HandMotion AI." }
        val (samples, gesture) = remapGesture(exp, emptyMap())
        db.gestureDao().insert(gesture.toEntity())
        samples.forEach { db.sampleDao().insert(it.toEntity()) }
        gesture
    }

    suspend fun exportLibrary(): String = withContext(Dispatchers.IO) {
        val exports = db.gestureDao().getAll().map { entity ->
            val samples = db.sampleDao().getByGesture(entity.id).map { it.toDomain() }
            GestureExport(gesture = entity.toDomain().copy(sampleCount = samples.count { it.usedForTraining }), samples = samples)
        }
        val sequences = db.sequenceDao().getAll().map { it.toDomain() }
        JsonUtil.encode(LibraryExport(gestures = exports, sequences = sequences))
    }

    suspend fun importAny(json: String) = withContext(Dispatchers.IO) {
        val element = JsonUtil.json.parseToJsonElement(json)
        val obj = element as? kotlinx.serialization.json.JsonObject
            ?: throw IllegalArgumentException("Expected a JSON object.")
        if (obj.containsKey("gestures")) importLibrary(json) else importGesture(json)
    }

    suspend fun importLibrary(json: String) = withContext(Dispatchers.IO) {
        val lib = JsonUtil.decode<LibraryExport>(json)
        require(lib.schemaVersion <= 1) { "This library is from a newer HandMotion AI." }
        val idMap = lib.gestures.associate { it.gesture.id to newId() }
        lib.gestures.forEach { exp ->
            val (samples, gesture) = remapGesture(exp, idMap)
            db.gestureDao().insert(gesture.toEntity())
            samples.forEach { db.sampleDao().insert(it.toEntity()) }
        }
        lib.sequences.forEach { seq ->
            val remapped = seq.copy(
                id = newId(),
                createdAt = System.currentTimeMillis(),
                stepGestureIds = seq.stepGestureIds.map { idMap[it] ?: it },
                cancellationGestureId = seq.cancellationGestureId?.let { idMap[it] ?: it }
            )
            db.sequenceDao().insert(remapped.toEntity())
        }
    }

    private suspend fun remapGesture(
        exp: GestureExport,
        idMap: Map<String, String>
    ): Pair<List<GestureSample>, Gesture> {
        val newGestureId = idMap[exp.gesture.id] ?: newId()
        val samples = exp.samples.map { sample ->
            sample.copy(id = newId(), gestureId = newGestureId)
        }
        val gesture = exp.gesture.copy(
            id = newGestureId,
            createdAt = System.currentTimeMillis(),
            cancellationGestureId = exp.gesture.cancellationGestureId?.let { idMap[it] ?: it },
            sampleCount = samples.count { it.usedForTraining && !it.isTestSample }
        )
        return samples to gesture
    }

    private fun Gesture.toEntity(): GestureEntity = GestureEntity(
        id = id,
        name = name,
        createdAt = createdAt,
        enabled = enabled,
        confidenceThreshold = confidenceThreshold,
        requiredHand = requiredHand.name,
        repetitionCount = repetitionCount,
        cancellationGestureId = cancellationGestureId,
        actionJson = JsonUtil.encode(action),
        classifierJson = JsonUtil.encode(classifier),
        sampleCount = sampleCount,
        notes = notes
    )

    private fun GestureEntity.toDomain(): Gesture = Gesture(
        id = id,
        name = name,
        createdAt = createdAt,
        enabled = enabled,
        confidenceThreshold = confidenceThreshold,
        requiredHand = runCatching { Handedness.valueOf(requiredHand) }.getOrDefault(Handedness.UNKNOWN),
        repetitionCount = repetitionCount,
        cancellationGestureId = cancellationGestureId,
        action = runCatching { JsonUtil.decode<ActionConfig>(actionJson) }.getOrDefault(ActionConfig.None),
        classifier = JsonUtil.decode(classifierJson),
        sampleCount = sampleCount,
        notes = notes
    )

    private fun GestureSample.toEntity(): GestureSampleEntity = GestureSampleEntity(
        id = id,
        gestureId = gestureId,
        sampleIndex = index,
        framesJson = JsonUtil.encode(frames),
        featuresJson = features?.let { JsonUtil.encode(it) },
        usedForTraining = usedForTraining,
        isTestSample = isTestSample,
        createdAt = createdAt
    )

    private fun GestureSampleEntity.toDomain(): GestureSample = GestureSample(
        id = id,
        gestureId = gestureId,
        index = sampleIndex,
        frames = JsonUtil.decode(framesJson),
        features = featuresJson?.let { JsonUtil.decode(it) },
        usedForTraining = usedForTraining,
        isTestSample = isTestSample,
        createdAt = createdAt
    )

    private fun GestureSequence.toEntity(): SequenceEntity = SequenceEntity(
        id = id,
        name = name,
        enabled = enabled,
        stepGestureIdsJson = JsonUtil.encode(stepGestureIds),
        maxGapMs = maxGapMs,
        recognitionConfidence = recognitionConfidence,
        requiredHand = requiredHand.name,
        repetitionCount = repetitionCount,
        cancellationGestureId = cancellationGestureId,
        actionJson = JsonUtil.encode(action),
        createdAt = createdAt
    )

    private fun SequenceEntity.toDomain(): GestureSequence = GestureSequence(
        id = id,
        name = name,
        enabled = enabled,
        stepGestureIds = JsonUtil.decode(stepGestureIdsJson),
        maxGapMs = maxGapMs,
        recognitionConfidence = recognitionConfidence,
        requiredHand = runCatching { Handedness.valueOf(requiredHand) }.getOrDefault(Handedness.UNKNOWN),
        repetitionCount = repetitionCount,
        cancellationGestureId = cancellationGestureId,
        action = runCatching { JsonUtil.decode<ActionConfig>(actionJson) }.getOrDefault(ActionConfig.None),
        createdAt = createdAt
    )
}
