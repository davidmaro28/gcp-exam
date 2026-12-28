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
    version = 2,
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

        fun getInstance(context: Context): AceDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AceDatabase::class.java,
                    "ace_exam_local.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
    }
}
