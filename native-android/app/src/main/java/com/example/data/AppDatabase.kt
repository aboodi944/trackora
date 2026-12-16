package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [AssetEntity::class, SyncMutationEntity::class],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun assetDao(): AssetDao

    companion object {
        const val DATABASE_NAME = "trackora_2_inventory.db"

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

        // Keep the existing filename. Build 43 document IDs are unique within each owner.
        // Room runs the rebuild in its upgrade transaction. Leave the outbox untouched.
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE assets_scoped (
                        id TEXT NOT NULL, workspaceId TEXT NOT NULL,
                        assetTag TEXT NOT NULL, normalizedTag TEXT NOT NULL,
                        manufacturer TEXT NOT NULL, model TEXT NOT NULL,
                        serialNumber TEXT NOT NULL, location TEXT NOT NULL,
                        category TEXT NOT NULL, availability TEXT NOT NULL,
                        isArchived INTEGER NOT NULL, archivedAt INTEGER,
                        version INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(workspaceId, id)
                    )"""
                )
                // archivedAt is last on databases originally created at v1.
                val columns = "id, workspaceId, assetTag, normalizedTag, manufacturer, model, " +
                    "serialNumber, location, category, availability, isArchived, archivedAt, " +
                    "version, createdAt, updatedAt"
                db.execSQL("INSERT INTO assets_scoped ($columns) SELECT $columns FROM assets")
                db.execSQL("DROP TABLE assets")
                db.execSQL("ALTER TABLE assets_scoped RENAME TO assets")
                db.execSQL("CREATE UNIQUE INDEX index_assets_workspaceId_normalizedTag " +
                    "ON assets (workspaceId, normalizedTag)")
                db.execSQL("CREATE INDEX index_assets_workspaceId_isArchived_updatedAt " +
                    "ON assets (workspaceId, isArchived, updatedAt)")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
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
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .allowMainThreadQueries()
                .build()
        }
    }
}
