package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        QuestionProgressEntity::class,
        TestSessionEntity::class,
        TranslationReportEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AceDatabase : RoomDatabase() {
    abstract fun appDao(): AppDao

    companion object {
        @Volatile
        private var instance: AceDatabase? = null

        fun getInstance(context: Context): AceDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AceDatabase::class.java,
                    "ace_exam_local.db",
                ).build().also { instance = it }
            }
    }
}
