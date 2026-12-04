package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [AnalysisRunEntity::class, FrameResultEntity::class, ExportRecordEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AnalysisDatabase : RoomDatabase() {
    abstract fun analysisDao(): AnalysisDao

    companion object {
        @Volatile
        private var INSTANCE: AnalysisDatabase? = null

        fun getInstance(context: Context): AnalysisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AnalysisDatabase::class.java,
                    "video_pixel_diff.db"
                ).fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
