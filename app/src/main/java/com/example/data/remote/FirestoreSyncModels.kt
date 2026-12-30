package com.example.data.remote

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class FirestoreQuestionProgress(
    @DocumentId val id: String = "",
    val examId: String = "ace",
    val questionNumber: Long = 0L,
    val everFailed: Boolean = false,
    val currentStatus: String = "UNSEEN",
    val manualOverride: String = "NONE",
    val attempts: Long = 0L,
    val correctCount: Long = 0L,
    val clientUpdatedAt: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun effectiveExamId(): String {
        if (examId.isNotBlank()) return examId
        return if (id.contains("__q_")) id.substringBefore("__q_").ifBlank { "ace" } else "ace"
    }

    fun toCreateMap(): Map<String, Any> = mapOf(
        "examId" to effectiveExamId(),
        "questionNumber" to questionNumber.toInt(),
        "everFailed" to everFailed,
        "currentStatus" to currentStatus,
        "manualOverride" to manualOverride,
        "attempts" to attempts.toInt(),
        "correctCount" to correctCount.toInt(),
        "clientUpdatedAt" to clientUpdatedAt,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "everFailed" to everFailed,
        "currentStatus" to currentStatus,
        "manualOverride" to manualOverride,
        "attempts" to attempts.toInt(),
        "correctCount" to correctCount.toInt(),
        "clientUpdatedAt" to clientUpdatedAt,
        "updatedAt" to FieldValue.serverTimestamp(),
    )
}

@Keep
@IgnoreExtraProperties
data class FirestoreTestSession(
    @DocumentId val id: String = "",
    val examId: String = "ace",
    val mode: String = "PRACTICE",
    val poolType: String = "ALL",
    val selectionType: String = "RANDOM",
    val questionNumbers: List<Long> = emptyList(),
    val currentIndex: Long = 0L,
    val answersMap: Map<String, String> = emptyMap(),
    val revealedNumbers: List<Long> = emptyList(),
    val deferredNumbers: List<Long> = emptyList(),
    val displayLanguage: String = "EN",
    val completed: Boolean = false,
    val clientUpdatedAt: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun effectiveExamId(): String = examId.ifBlank { "ace" }

    fun toCreateMap(): Map<String, Any> = mapOf(
        "examId" to effectiveExamId(),
        "mode" to mode,
        "poolType" to poolType,
        "selectionType" to selectionType,
        "questionNumbers" to questionNumbers.map { it.toInt() },
        "currentIndex" to currentIndex.toInt(),
        "answersMap" to answersMap,
        "revealedNumbers" to revealedNumbers.map { it.toInt() },
        "deferredNumbers" to deferredNumbers.map { it.toInt() },
        "displayLanguage" to displayLanguage,
        "completed" to completed,
        "clientUpdatedAt" to clientUpdatedAt,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
    )

    fun toUpdateMap(): Map<String, Any> = mapOf(
        "currentIndex" to currentIndex.toInt(),
        "answersMap" to answersMap,
        "revealedNumbers" to revealedNumbers.map { it.toInt() },
        "deferredNumbers" to deferredNumbers.map { it.toInt() },
        "displayLanguage" to displayLanguage,
        "completed" to completed,
        "clientUpdatedAt" to clientUpdatedAt,
        "updatedAt" to FieldValue.serverTimestamp(),
    )
}

@Keep
@IgnoreExtraProperties
data class FirestoreTranslationReport(
    @DocumentId val id: String = "",
    val examId: String = "ace",
    val questionNumber: Long = 0L,
    val affectedPart: String = "BOTH",
    val userNote: String = "",
    val questionTextEn: String = "",
    val questionTextEs: String = "",
    val optionsSnapshotEn: String = "",
    val optionsSnapshotEs: String = "",
    val status: String = "OPEN",
    val clientUpdatedAt: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun effectiveExamId(): String = examId.ifBlank { "ace" }

    fun toCreateMap(): Map<String, Any> = mapOf(
        "examId" to effectiveExamId(),
        "questionNumber" to questionNumber.toInt(),
        "affectedPart" to affectedPart,
        "userNote" to userNote.take(1000),
        "questionTextEn" to questionTextEn.ifBlank { "-" }.take(4000),
        "questionTextEs" to questionTextEs.ifBlank { "-" }.take(4000),
        "optionsSnapshotEn" to optionsSnapshotEn.take(6000),
        "optionsSnapshotEs" to optionsSnapshotEs.take(6000),
        "status" to status,
        "clientUpdatedAt" to clientUpdatedAt,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
    )

    fun toEditOpenMap(): Map<String, Any> = mapOf(
        "affectedPart" to affectedPart,
        "userNote" to userNote.take(1000),
        "clientUpdatedAt" to clientUpdatedAt,
        "updatedAt" to FieldValue.serverTimestamp(),
    )

    fun toMarkReviewedMap(): Map<String, Any> = mapOf(
        "status" to "REVIEWED",
        "clientUpdatedAt" to clientUpdatedAt,
        "updatedAt" to FieldValue.serverTimestamp(),
    )
}
