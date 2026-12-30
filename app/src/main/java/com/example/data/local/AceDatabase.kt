package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        QuestionProgressEntity::class,
        TestSessionEntity::class,
        TranslationReportEntity::class,
        CustomExamEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AceDatabase : RoomDatabase() {
    abstract fun appDao(): AppDao

    companion object {
        @Volatile
        private var instance: AceDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS question_progress_new (
                        examId TEXT NOT NULL DEFAULT 'ace',
                        questionNumber INTEGER NOT NULL,
                        everFailed INTEGER NOT NULL,
                        currentStatus TEXT NOT NULL,
                        manualOverride TEXT NOT NULL,
                        attempts INTEGER NOT NULL,
                        correctCount INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(examId, questionNumber)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO question_progress_new (
                        examId, questionNumber, everFailed, currentStatus, manualOverride, attempts, correctCount, updatedAt
                    )
                    SELECT 'ace', questionNumber, everFailed, currentStatus, manualOverride, attempts, correctCount, updatedAt
                    FROM question_progress
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE question_progress")
                db.execSQL("ALTER TABLE question_progress_new RENAME TO question_progress")

                db.execSQL("ALTER TABLE test_sessions ADD COLUMN examId TEXT NOT NULL DEFAULT 'ace'")
                db.execSQL("ALTER TABLE translation_reports ADD COLUMN examId TEXT NOT NULL DEFAULT 'ace'")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS custom_exams (
                        examId TEXT NOT NULL PRIMARY KEY,
                        shortCode TEXT NOT NULL,
                        title TEXT NOT NULL,
                        provider TEXT NOT NULL,
                        description TEXT NOT NULL,
                        primaryLanguage TEXT NOT NULL,
                        secondaryLanguage TEXT,
                        hasEsTranslation INTEGER NOT NULL,
                        hasCommentsFile INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS question_progress_v3 (
                        userId TEXT NOT NULL DEFAULT 'guest',
                        examId TEXT NOT NULL DEFAULT 'ace',
                        questionNumber INTEGER NOT NULL,
                        everFailed INTEGER NOT NULL,
                        currentStatus TEXT NOT NULL,
                        manualOverride TEXT NOT NULL,
                        attempts INTEGER NOT NULL,
                        correctCount INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(userId, examId, questionNumber)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO question_progress_v3 (
                        userId, examId, questionNumber, everFailed, currentStatus, manualOverride, attempts, correctCount, updatedAt
                    )
                    SELECT 'guest', examId, questionNumber, everFailed, currentStatus, manualOverride, attempts, correctCount, updatedAt
                    FROM question_progress
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE question_progress")
                db.execSQL("ALTER TABLE question_progress_v3 RENAME TO question_progress")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS test_sessions_v3 (
                        userId TEXT NOT NULL DEFAULT 'guest',
                        sessionId TEXT NOT NULL,
                        examId TEXT NOT NULL DEFAULT 'ace',
                        mode TEXT NOT NULL,
                        poolType TEXT NOT NULL,
                        selectionType TEXT NOT NULL,
                        questionNumbersJson TEXT NOT NULL,
                        currentIndex INTEGER NOT NULL,
                        answersJson TEXT NOT NULL,
                        revealedNumbersJson TEXT NOT NULL,
                        displayLanguage TEXT NOT NULL,
                        completed INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(userId, sessionId)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO test_sessions_v3 (
                        userId, sessionId, examId, mode, poolType, selectionType, questionNumbersJson, currentIndex, answersJson, revealedNumbersJson, displayLanguage, completed, createdAt, updatedAt
                    )
                    SELECT 'guest', sessionId, examId, mode, poolType, selectionType, questionNumbersJson, currentIndex, answersJson, revealedNumbersJson, displayLanguage, completed, createdAt, updatedAt
                    FROM test_sessions
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE test_sessions")
                db.execSQL("ALTER TABLE test_sessions_v3 RENAME TO test_sessions")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS translation_reports_v3 (
                        userId TEXT NOT NULL DEFAULT 'guest',
                        reportId TEXT NOT NULL,
                        examId TEXT NOT NULL DEFAULT 'ace',
                        questionNumber INTEGER NOT NULL,
                        affectedPart TEXT NOT NULL,
                        userNote TEXT NOT NULL,
                        questionTextEn TEXT NOT NULL,
                        questionTextEs TEXT NOT NULL,
                        optionsSnapshotEn TEXT NOT NULL,
                        optionsSnapshotEs TEXT NOT NULL,
                        status TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(userId, reportId)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO translation_reports_v3 (
                        userId, reportId, examId, questionNumber, affectedPart, userNote, questionTextEn, questionTextEs, optionsSnapshotEn, optionsSnapshotEs, status, createdAt, updatedAt
                    )
                    SELECT 'guest', reportId, examId, questionNumber, affectedPart, userNote, questionTextEn, questionTextEs, optionsSnapshotEn, optionsSnapshotEs, status, createdAt, updatedAt
                    FROM translation_reports
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE translation_reports")
                db.execSQL("ALTER TABLE translation_reports_v3 RENAME TO translation_reports")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE test_sessions ADD COLUMN deferredNumbersJson TEXT NOT NULL DEFAULT '[]'"
                )
            }
        }

        fun getInstance(context: Context): AceDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AceDatabase::class.java,
                    "ace_exam_local.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
    }
}
