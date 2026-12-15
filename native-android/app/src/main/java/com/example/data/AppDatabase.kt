package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [AssetEntity::class, SyncMutationEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun assetDao(): AssetDao

    companion object {
        const val DATABASE_NAME = "trackora_native_v2.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * Non-destructive migration from v1 (initial assets table without tombstone timestamp or
         * durable pending_mutations outbox) to v2.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `assets` ADD COLUMN `archivedAt` INTEGER DEFAULT NULL")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_assets_workspaceId_isArchived_updatedAt` " +
                        "ON `assets` (`workspaceId`, `isArchived`, `updatedAt`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_mutations` (" +
                        "`mutationId` TEXT NOT NULL, " +
                        "`workspaceId` TEXT NOT NULL, " +
                        "`entityType` TEXT NOT NULL, " +
                        "`entityId` TEXT NOT NULL, " +
                        "`operation` TEXT NOT NULL, " +
                        "`baseVersion` INTEGER NOT NULL, " +
                        "`targetVersion` INTEGER NOT NULL, " +
                        "`payloadJson` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`mutationId`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_mutations_workspaceId_status_createdAt` " +
                        "ON `pending_mutations` (`workspaceId`, `status`, `createdAt`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_mutations_entityId` " +
                        "ON `pending_mutations` (`entityId`)"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    // Intentionally NO fallbackToDestructiveMigration: schema upgrades must use explicit migrations.
                    .build()
                INSTANCE = instance
                instance
            }
        }

        fun createInMemory(context: Context): AppDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                AppDatabase::class.java
            )
                .addMigrations(MIGRATION_1_2)
                .allowMainThreadQueries()
                .build()
        }
    }
}
