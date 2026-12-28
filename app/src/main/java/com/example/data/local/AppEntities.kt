package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "question_progress")
data class QuestionProgressEntity(
    @PrimaryKey val questionNumber: Int,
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
