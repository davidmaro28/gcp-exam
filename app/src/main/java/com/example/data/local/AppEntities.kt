package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(
    tableName = "question_progress",
    primaryKeys = ["userId", "examId", "questionNumber"],
)
data class QuestionProgressEntity(
    val userId: String = "guest",
    val examId: String = "ace",
    val questionNumber: Int,
    val everFailed: Boolean,
    val currentStatus: String,
    val manualOverride: String,
    val attempts: Int,
    val correctCount: Int,
    val updatedAt: Long,
)

@Entity(
    tableName = "test_sessions",
    primaryKeys = ["userId", "sessionId"],
)
data class TestSessionEntity(
    val userId: String = "guest",
    val sessionId: String,
    val examId: String = "ace",
    val mode: String,
    val poolType: String,
    val selectionType: String,
    val questionNumbersJson: String,
    val currentIndex: Int,
    val answersJson: String,
    val revealedNumbersJson: String,
    val deferredNumbersJson: String = "[]",
    val displayLanguage: String,
    val completed: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "translation_reports",
    primaryKeys = ["userId", "reportId"],
)
data class TranslationReportEntity(
    val userId: String = "guest",
    val reportId: String,
    val examId: String = "ace",
    val questionNumber: Int,
    val affectedPart: String,
    val userNote: String,
    val questionTextEn: String,
    val questionTextEs: String,
    val optionsSnapshotEn: String,
    val optionsSnapshotEs: String,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "custom_exams")
data class CustomExamEntity(
    @PrimaryKey val examId: String,
    val shortCode: String,
    val title: String,
    val provider: String,
    val description: String,
    val primaryLanguage: String,
    val secondaryLanguage: String?,
    val hasEsTranslation: Boolean,
    val hasCommentsFile: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)
