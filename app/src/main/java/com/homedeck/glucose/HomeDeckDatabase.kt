package com.homedeck.glucose

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration policy: every schema change bumps [version] and ships an explicit [Migration].
 * No fallbackToDestructiveMigration: a missing migration crashes loudly rather than wiping history.
 */
@Database(entities = [GlucoseEntity::class], version = 2, exportSchema = false)
abstract class HomeDeckDatabase : RoomDatabase() {
    abstract fun glucoseDao(): GlucoseDao

    companion object {
        /**
         * v1 -> v2: adds source, connectionId, receivedAt and changes the key to (timestamp, source).
         * SQLite cannot change a primary key in place, so the table is rebuilt. Existing rows are real data.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS glucose_v2 (" +
                        "timestamp INTEGER NOT NULL, mgdl REAL NOT NULL, trend TEXT, " +
                        "source TEXT NOT NULL, connectionId TEXT, receivedAt INTEGER, " +
                        "PRIMARY KEY(timestamp, source))"
                )
                db.execSQL(
                    "INSERT INTO glucose_v2 (timestamp, mgdl, trend, source) " +
                        "SELECT timestamp, mgdl, trend, '${ReadingSource.LIBRE_LINK_UP.name}' FROM glucose"
                )
                db.execSQL("DROP TABLE glucose")
                db.execSQL("ALTER TABLE glucose_v2 RENAME TO glucose")
            }
        }

        fun create(context: Context): HomeDeckDatabase =
            Room.databaseBuilder(context, HomeDeckDatabase::class.java, "homedeck.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
