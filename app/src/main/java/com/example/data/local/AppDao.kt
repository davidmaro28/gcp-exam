package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {

    @Query("SELECT * FROM question_progress")
    fun observeAllProgress(): Flow<List<QuestionProgressEntity>>

    @Query("SELECT * FROM question_progress WHERE examId = :examId")
    fun observeProgressByExam(examId: String): Flow<List<QuestionProgressEntity>>

    @Query("SELECT * FROM question_progress")
    suspend fun getAllProgressOnce(): List<QuestionProgressEntity>

    @Query("SELECT * FROM question_progress WHERE examId = :examId AND questionNumber = :questionNumber LIMIT 1")
    suspend fun getProgressForQuestion(examId: String, questionNumber: Int): QuestionProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(entity: QuestionProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgressList(entities: List<QuestionProgressEntity>)

    @Query("SELECT * FROM test_sessions WHERE completed = 0 ORDER BY updatedAt DESC")
    fun observeAllIncompleteSessions(): Flow<List<TestSessionEntity>>

    @Query("SELECT * FROM test_sessions WHERE examId = :examId AND completed = 0 ORDER BY updatedAt DESC LIMIT 1")
    fun observeActiveSessionForExam(examId: String): Flow<TestSessionEntity?>

    @Query("SELECT * FROM test_sessions WHERE completed = 0 ORDER BY updatedAt DESC LIMIT 1")
    fun observeActiveSession(): Flow<TestSessionEntity?>

    @Query("SELECT * FROM test_sessions ORDER BY updatedAt DESC")
    suspend fun getAllSessionsOnce(): List<TestSessionEntity>

    @Query("SELECT * FROM test_sessions WHERE sessionId = :sessionId LIMIT 1")
    fun observeSessionById(sessionId: String): Flow<TestSessionEntity?>

    @Query("SELECT * FROM test_sessions WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getSessionByIdOnce(sessionId: String): TestSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: TestSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSessions(sessions: List<TestSessionEntity>)

    @Query("UPDATE test_sessions SET completed = 1, updatedAt = :updatedAt WHERE examId = :examId AND completed = 0 AND sessionId != :keepSessionId")
    suspend fun closeOtherIncompleteSessions(examId: String, keepSessionId: String, updatedAt: Long)

    @Query("SELECT * FROM translation_reports ORDER BY createdAt DESC")
    fun observeAllTranslationReports(): Flow<List<TranslationReportEntity>>

    @Query("SELECT * FROM translation_reports WHERE examId = :examId ORDER BY createdAt DESC")
    fun observeTranslationReportsByExam(examId: String): Flow<List<TranslationReportEntity>>

    @Query("SELECT * FROM translation_reports ORDER BY createdAt DESC")
    suspend fun getAllTranslationReportsOnce(): List<TranslationReportEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTranslationReport(report: TranslationReportEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTranslationReports(reports: List<TranslationReportEntity>)

    @Query("DELETE FROM translation_reports WHERE reportId = :reportId")
    suspend fun deleteTranslationReport(reportId: String)

    @Query("SELECT * FROM custom_exams ORDER BY createdAt DESC")
    fun observeCustomExams(): Flow<List<CustomExamEntity>>

    @Query("SELECT * FROM custom_exams ORDER BY createdAt DESC")
    suspend fun getCustomExamsOnce(): List<CustomExamEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomExam(exam: CustomExamEntity)

    @Query("DELETE FROM custom_exams WHERE examId = :examId")
    suspend fun deleteCustomExam(examId: String)
}
