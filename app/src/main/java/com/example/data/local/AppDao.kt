package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {

    @Query("SELECT * FROM question_progress WHERE userId = :userId")
    fun observeAllProgress(userId: String): Flow<List<QuestionProgressEntity>>

    @Query("SELECT * FROM question_progress WHERE userId = :userId AND examId = :examId")
    fun observeProgressByExam(userId: String, examId: String): Flow<List<QuestionProgressEntity>>

    @Query("SELECT * FROM question_progress WHERE userId = :userId")
    suspend fun getAllProgressOnce(userId: String): List<QuestionProgressEntity>

    @Query("SELECT * FROM question_progress WHERE userId = :userId AND examId = :examId AND questionNumber = :questionNumber LIMIT 1")
    suspend fun getProgressForQuestion(userId: String, examId: String, questionNumber: Int): QuestionProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(entity: QuestionProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgressList(entities: List<QuestionProgressEntity>)

    @Query("DELETE FROM question_progress WHERE userId = :userId AND examId = :examId")
    suspend fun deleteProgressByExam(userId: String, examId: String)

    @Query("DELETE FROM question_progress WHERE examId = :examId")
    suspend fun deleteAllUsersProgressByExam(examId: String)

    @Query("SELECT * FROM test_sessions WHERE userId = :userId AND completed = 0 ORDER BY updatedAt DESC")
    fun observeAllIncompleteSessions(userId: String): Flow<List<TestSessionEntity>>

    @Query("SELECT * FROM test_sessions WHERE userId = :userId AND examId = :examId AND completed = 0 ORDER BY updatedAt DESC LIMIT 1")
    fun observeActiveSessionForExam(userId: String, examId: String): Flow<TestSessionEntity?>

    @Query("SELECT * FROM test_sessions WHERE userId = :userId AND completed = 0 ORDER BY updatedAt DESC LIMIT 1")
    fun observeActiveSession(userId: String): Flow<TestSessionEntity?>

    @Query("SELECT * FROM test_sessions WHERE userId = :userId ORDER BY updatedAt DESC")
    suspend fun getAllSessionsOnce(userId: String): List<TestSessionEntity>

    @Query("SELECT * FROM test_sessions WHERE userId = :userId AND sessionId = :sessionId LIMIT 1")
    fun observeSessionById(userId: String, sessionId: String): Flow<TestSessionEntity?>

    @Query("SELECT * FROM test_sessions WHERE userId = :userId AND sessionId = :sessionId LIMIT 1")
    suspend fun getSessionByIdOnce(userId: String, sessionId: String): TestSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: TestSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSessions(sessions: List<TestSessionEntity>)

    @Query("UPDATE test_sessions SET completed = 1, updatedAt = :updatedAt WHERE userId = :userId AND examId = :examId AND completed = 0 AND sessionId != :keepSessionId")
    suspend fun closeOtherIncompleteSessions(userId: String, examId: String, keepSessionId: String, updatedAt: Long)

    @Query("UPDATE test_sessions SET examId = :toExamId WHERE examId = :fromExamId")
    suspend fun reassignSessionsExamId(fromExamId: String, toExamId: String)

    @Query("SELECT * FROM translation_reports WHERE userId = :userId ORDER BY createdAt DESC")
    fun observeAllTranslationReports(userId: String): Flow<List<TranslationReportEntity>>

    @Query("SELECT * FROM translation_reports WHERE userId = :userId AND examId = :examId ORDER BY createdAt DESC")
    fun observeTranslationReportsByExam(userId: String, examId: String): Flow<List<TranslationReportEntity>>

    @Query("SELECT * FROM translation_reports WHERE userId = :userId ORDER BY createdAt DESC")
    suspend fun getAllTranslationReportsOnce(userId: String): List<TranslationReportEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTranslationReport(report: TranslationReportEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTranslationReports(reports: List<TranslationReportEntity>)

    @Query("DELETE FROM translation_reports WHERE userId = :userId AND reportId = :reportId")
    suspend fun deleteTranslationReport(userId: String, reportId: String)

    @Query("UPDATE translation_reports SET examId = :toExamId WHERE examId = :fromExamId")
    suspend fun reassignReportsExamId(fromExamId: String, toExamId: String)

    @Query("SELECT * FROM custom_exams ORDER BY createdAt DESC")
    fun observeCustomExams(): Flow<List<CustomExamEntity>>

    @Query("SELECT * FROM custom_exams ORDER BY createdAt DESC")
    suspend fun getCustomExamsOnce(): List<CustomExamEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomExam(exam: CustomExamEntity)

    @Query("DELETE FROM custom_exams WHERE examId = :examId")
    suspend fun deleteCustomExam(examId: String)

    @Query("SELECT * FROM question_progress WHERE examId = :examId")
    suspend fun getProgressForExamAcrossUsersOnce(examId: String): List<QuestionProgressEntity>

    @Query("UPDATE question_progress SET userId = :toUserId WHERE userId = :fromUserId")
    suspend fun reassignProgressUserId(fromUserId: String, toUserId: String)

    @Query("UPDATE test_sessions SET userId = :toUserId WHERE userId = :fromUserId")
    suspend fun reassignSessionsUserId(fromUserId: String, toUserId: String)

    @Query("UPDATE translation_reports SET userId = :toUserId WHERE userId = :fromUserId")
    suspend fun reassignReportsUserId(fromUserId: String, toUserId: String)

    @Transaction
    suspend fun adoptGuestDataIntoProfile(targetUserId: String) {
        if (targetUserId == "guest") return
        val existingTarget = getAllProgressOnce(targetUserId).isNotEmpty() ||
            getAllSessionsOnce(targetUserId).isNotEmpty() ||
            getAllTranslationReportsOnce(targetUserId).isNotEmpty()
        if (existingTarget) return
        reassignProgressUserId("guest", targetUserId)
        reassignSessionsUserId("guest", targetUserId)
        reassignReportsUserId("guest", targetUserId)
    }

    @Transaction
    suspend fun migrateExamIdAcrossUsers(fromExamId: String, toExamId: String) {
        if (fromExamId == toExamId) return
        val oldProgress = getProgressForExamAcrossUsersOnce(fromExamId)
        if (oldProgress.isNotEmpty()) {
            val existingTargetByKey = getProgressForExamAcrossUsersOnce(toExamId)
                .associateBy { it.userId to it.questionNumber }
            val merged = oldProgress.mapNotNull { rec ->
                val existing = existingTargetByKey[rec.userId to rec.questionNumber]
                if (existing == null || rec.updatedAt >= existing.updatedAt) {
                    rec.copy(examId = toExamId)
                } else {
                    null
                }
            }
            if (merged.isNotEmpty()) {
                upsertProgressList(merged)
            }
            deleteAllUsersProgressByExam(fromExamId)
        }
        reassignSessionsExamId(fromExamId, toExamId)
        reassignReportsExamId(fromExamId, toExamId)
    }
}
