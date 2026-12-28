package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(
    tableName = "question_progress",
    primaryKeys = ["examId", "questionNumber"],
)
data class QuestionProgressEntity(
    val examId: String = "ace",
    val questionNumber: Int,
    val everFailed: Boolean,
    val currentStatus: String,
    val manualOverride: String,
    val attempts: Int,
    val correctCount: Int,
    val updatedAt: Long,
)

@Entity(tableName = "test_sessions")
data class TestSessionEntity(
    @PrimaryKey val sessionId: String,
    val examId: String = "ace",
    val mode: String,
    val poolType: String,
    val selectionType: String,
    val questionNumbersJson: String,
    val currentIndex: Int,
    val answersJson: String,
    val revealedNumbersJson: String,
    val displayLanguage: String,
    val completed: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "translation_reports")
data class TranslationReportEntity(
    @PrimaryKey val reportId: String,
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
