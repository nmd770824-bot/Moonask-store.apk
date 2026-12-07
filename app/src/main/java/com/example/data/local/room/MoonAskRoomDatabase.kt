package com.example.data.local.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DownloadHistoryEntity::class,
        InstalledAppCacheEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MoonAskRoomDatabase : RoomDatabase() {

    abstract fun storeOfflineDao(): StoreOfflineDao

    companion object {
        private const val DB_NAME = "moonask_store_offline.db"

        @Volatile
        private var INSTANCE: MoonAskRoomDatabase? = null

        fun getInstance(context: Context): MoonAskRoomDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MoonAskRoomDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
