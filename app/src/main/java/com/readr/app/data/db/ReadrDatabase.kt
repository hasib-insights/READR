package com.readr.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DocumentEntity::class, BookmarkEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class ReadrDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun bookmarkDao(): BookmarkDao

    companion object {
        /**
         * v1 → v2: documents opened through SAF in place carry their content
         * URI; older rows (private copies) keep a null URI and keep working.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE documents ADD COLUMN contentUri TEXT")
            }
        }
    }
}
