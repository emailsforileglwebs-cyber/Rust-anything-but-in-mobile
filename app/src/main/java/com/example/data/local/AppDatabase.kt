package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities =
    [
      ProjectEntity::class,
      FileEntryEntity::class,
      TransformRunEntity::class,
      BuildRunEntity::class,
      DiagnosticEntity::class,
    ],
  version = 1,
  exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun projectDao(): ProjectDao

  abstract fun fileEntryDao(): FileEntryDao

  abstract fun transformRunDao(): TransformRunDao

  abstract fun buildRunDao(): BuildRunDao

  abstract fun diagnosticDao(): DiagnosticDao

  companion object {
    @Volatile private var instance: AppDatabase? = null

    fun getInstance(context: Context): AppDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "rust_anything_db",
              )
              .fallbackToDestructiveMigration(dropAllTables = true)
              .build()
              .also { instance = it }
        }
    }
  }
}
