package com.example.data.remote

import android.content.Context
import com.example.R
import com.example.data.local.QuestionProgressEntity
import com.example.data.local.TestSessionEntity
import com.example.data.local.TranslationReportEntity
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

data class ProgressKey(
    val examId: String,
    val questionNumber: Int,
)

data class CloudSnapshotBundle(
    val progressByKey: Map<ProgressKey, FirestoreQuestionProgress>,
    val sessionsById: Map<String, FirestoreTestSession>,
    val reportsById: Map<String, FirestoreTranslationReport>,
)

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val moshi = Moshi.Builder().build()
    private val intListAdapter = moshi.adapter<List<Int>>(
        Types.newParameterizedType(List::class.java, Int::class.javaObjectType)
    )
    private val answersMapAdapter = moshi.adapter<Map<String, String>>(
        Types.newParameterizedType(Map::class.java, String::class.java, String::class.java)
    )

    private fun requireSignedInUserId(): String =
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    suspend fun fetchAllCloudData(expectedUid: String): Result<CloudSnapshotBundle> {
        val basePath = "users/$expectedUid"
        return try {
            val uid = requireSignedInUserId()
            check(uid == expectedUid) { "Signed-in user changed; aborting sync." }

            val progressSnap = db.collection("users").document(uid)
                .collection("question_progress")
                .get()
                .await()
            val sessionsSnap = db.collection("users").document(uid)
                .collection("active_sessions")
                .get()
                .await()
            val reportsSnap = db.collection("users").document(uid)
                .collection("translation_reports")
                .get()
                .await()

            val progressMap = progressSnap.toObjects(
                FirestoreQuestionProgress::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ).associateBy {
                ProgressKey(
                    examId = it.effectiveExamId(),
                    questionNumber = it.questionNumber.toInt(),
                )
            }

            val sessionsMap = sessionsSnap.toObjects(
                FirestoreTestSession::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ).associateBy { it.id }

            val reportsMap = reportsSnap.toObjects(
                FirestoreTranslationReport::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ).associateBy { it.id }

            Result.success(
                CloudSnapshotBundle(
                    progressByKey = progressMap,
                    sessionsById = sessionsMap,
                    reportsById = reportsMap,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, basePath)
            Result.failure(e)
        }
    }

    suspend fun pushQuestionProgress(
        expectedUid: String,
        entity: QuestionProgressEntity,
    ): Result<Unit> {
        val cleanExamId = entity.examId.ifBlank { "ace" }
        val docId = progressDocId(cleanExamId, entity.questionNumber)
        val path = "users/$expectedUid/question_progress/$docId"
        return try {
            val uid = requireSignedInUserId()
            check(uid == expectedUid) { "Signed-in user changed; aborting write." }

            val docRef = db.collection("users").document(uid)
                .collection("question_progress").document(docId)
            val existing = docRef.get().await()
            val remoteUpdatedAt = existing.getLong("clientUpdatedAt") ?: 0L
            if (existing.exists() && remoteUpdatedAt > entity.updatedAt) {
                return Result.success(Unit)
            }

            val model = FirestoreQuestionProgress(
                id = docId,
                examId = cleanExamId,
                questionNumber = entity.questionNumber.toLong(),
                everFailed = entity.everFailed,
                currentStatus = entity.currentStatus,
                manualOverride = entity.manualOverride,
                attempts = entity.attempts.toLong(),
                correctCount = entity.correctCount.toLong(),
                clientUpdatedAt = entity.updatedAt,
            )
            if (existing.exists()) {
                docRef.update(model.toUpdateMap()).await()
            } else {
                docRef.set(model.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun pushTestSession(
        expectedUid: String,
        entity: TestSessionEntity,
    ): Result<Unit> {
        val path = "users/$expectedUid/active_sessions/${entity.sessionId}"
        return try {
            val uid = requireSignedInUserId()
            check(uid == expectedUid) { "Signed-in user changed; aborting write." }

            val questionNums = intListAdapter.fromJson(entity.questionNumbersJson).orEmpty()
            if (questionNums.isEmpty() || questionNums.size > 1500) {
                return Result.success(Unit)
            }
            val answers = answersMapAdapter.fromJson(entity.answersJson).orEmpty()
            val revealed = intListAdapter.fromJson(entity.revealedNumbersJson).orEmpty()
            val deferred = intListAdapter.fromJson(entity.deferredNumbersJson).orEmpty()

            val docRef = db.collection("users").document(uid)
                .collection("active_sessions").document(entity.sessionId)
            val existing = docRef.get().await()
            if (existing.exists()) {
                val remoteCompleted = existing.getBoolean("completed") ?: false
                val remoteUpdatedAt = existing.getLong("clientUpdatedAt") ?: 0L
                if (remoteCompleted || remoteUpdatedAt > entity.updatedAt) {
                    return Result.success(Unit)
                }
            }

            val model = FirestoreTestSession(
                examId = entity.examId.ifBlank { "ace" },
                mode = entity.mode,
                poolType = entity.poolType,
                selectionType = entity.selectionType,
                questionNumbers = questionNums.map { it.toLong() },
                currentIndex = entity.currentIndex.coerceIn(0, questionNums.lastIndex).toLong(),
                answersMap = answers,
                revealedNumbers = revealed.map { it.toLong() },
                deferredNumbers = deferred.map { it.toLong() },
                displayLanguage = entity.displayLanguage,
                completed = entity.completed,
                clientUpdatedAt = entity.updatedAt,
            )
            if (existing.exists()) {
                docRef.update(model.toUpdateMap()).await()
            } else {
                docRef.set(model.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun pushTranslationReport(
        expectedUid: String,
        entity: TranslationReportEntity,
    ): Result<Unit> {
        val path = "users/$expectedUid/translation_reports/${entity.reportId}"
        return try {
            val uid = requireSignedInUserId()
            check(uid == expectedUid) { "Signed-in user changed; aborting write." }

            val docRef = db.collection("users").document(uid)
                .collection("translation_reports").document(entity.reportId)
            val existing = docRef.get().await()
            val model = FirestoreTranslationReport(
                examId = entity.examId.ifBlank { "ace" },
                questionNumber = entity.questionNumber.toLong(),
                affectedPart = entity.affectedPart,
                userNote = entity.userNote,
                questionTextEn = entity.questionTextEn,
                questionTextEs = entity.questionTextEs,
                optionsSnapshotEn = entity.optionsSnapshotEn,
                optionsSnapshotEs = entity.optionsSnapshotEs,
                status = entity.status,
                clientUpdatedAt = entity.updatedAt,
            )
            if (existing.exists()) {
                val remoteStatus = existing.getString("status") ?: "OPEN"
                val remoteUpdatedAt = existing.getLong("clientUpdatedAt") ?: 0L
                if (remoteStatus == "REVIEWED" || remoteUpdatedAt > entity.updatedAt) {
                    return Result.success(Unit)
                }
                if (entity.status == "REVIEWED") {
                    docRef.update(model.toMarkReviewedMap()).await()
                } else {
                    docRef.update(model.toEditOpenMap()).await()
                }
            } else {
                docRef.set(model.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteTranslationReport(
        expectedUid: String,
        reportId: String,
    ): Result<Unit> {
        val path = "users/$expectedUid/translation_reports/$reportId"
        return try {
            val uid = requireSignedInUserId()
            check(uid == expectedUid) { "Signed-in user changed; aborting delete." }
            db.collection("users").document(uid)
                .collection("translation_reports").document(reportId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun encodeIntList(items: List<Int>): String = intListAdapter.toJson(items)
    fun decodeIntList(json: String): List<Int> = intListAdapter.fromJson(json).orEmpty()
    fun encodeAnswersMap(map: Map<String, String>): String = answersMapAdapter.toJson(map)
    fun decodeAnswersMap(json: String): Map<String, String> = answersMapAdapter.fromJson(json).orEmpty()

    companion object {
        fun progressDocId(examId: String, questionNumber: Int): String {
            val clean = examId.ifBlank { "ace" }
            return if (clean == "ace") "q_$questionNumber" else "${clean}__q_$questionNumber"
        }
    }
}
