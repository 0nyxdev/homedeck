package com.homedeck.glucose

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [GlucoseEntity::class], version = 1, exportSchema = false)
abstract class HomeDeckDatabase : RoomDatabase() {
    abstract fun glucoseDao(): GlucoseDao

    companion object {
        fun create(context: Context): HomeDeckDatabase =
            Room.databaseBuilder(context, HomeDeckDatabase::class.java, "homedeck.db").build()
    }
}
