package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AssetEntity::class, SyncMutationEntity::class, CustodyLoanExtension::class, CustodyEvent::class, ActiveCustody::class,
        LocationEntity::class, AssetTransferEvent::class, CompanyBranding::class,
        RepairTicket::class, RepairEvent::class, SoftwareLicense::class, AssetReservation::class,
        CustodyLoan::class, Consumable::class, StockMovement::class,
        AssetFinancials::class, LicenseSeat::class, AssetSpecs::class, RecordSyncState::class
    ],
    version = 18,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun assetDao(): AssetDao
    abstract fun custodyDao(): CustodyDao
    abstract fun locationTransferDao(): LocationTransferDao
    abstract fun brandingDao(): CompanyBrandingDao
    abstract fun loanExtensionDao(): LoanExtensionDao
    abstract fun repairDao(): RepairDao
    abstract fun licenseDao(): LicenseDao
    abstract fun reservationDao(): ReservationDao
    abstract fun loanDao(): LoanDao
    abstract fun consumableDao(): ConsumableDao
    abstract fun financialsDao(): FinancialsDao
    abstract fun licenseSeatDao(): LicenseSeatDao
    abstract fun specsDao(): SpecsDao
    abstract fun recordSyncDao(): RecordSyncDao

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

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS custody_events (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, kind TEXT NOT NULL,
                    assetId TEXT NOT NULL, assetTag TEXT NOT NULL, serialNumber TEXT NOT NULL,
                    personId TEXT NOT NULL, personName TEXT NOT NULL, employeeId TEXT NOT NULL,
                    condition TEXT NOT NULL, notes TEXT NOT NULL, custodianSignature TEXT NOT NULL,
                    issuerName TEXT NOT NULL, issuerSignature TEXT NOT NULL, createdAt INTEGER NOT NULL,
                    assignmentEventId TEXT, PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_custody_events_workspaceId_assetId_createdAt ON custody_events(workspaceId, assetId, createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_custody_events_workspaceId_personId_createdAt ON custody_events(workspaceId, personId, createdAt)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_custody_events_workspaceId_assignmentEventId ON custody_events(workspaceId, assignmentEventId)")
                db.execSQL("""CREATE TABLE IF NOT EXISTS active_custody (
                    workspaceId TEXT NOT NULL, assetId TEXT NOT NULL, assignmentEventId TEXT NOT NULL,
                    personId TEXT NOT NULL, assignedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, assetId))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_active_custody_workspaceId_personId ON active_custody(workspaceId, personId)")
            }
        }

        // Add a reference only for new 2.0 multi-item events; existing signed rows are unchanged.
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE custody_events ADD COLUMN batchId TEXT")
            }
        }


        // Add 2.0-only workspace locations and immutable transfer history. Existing free-text
        // asset locations are deliberately not imported or guessed into the directory.
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS locations (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL,
                    normalizedName TEXT NOT NULL, code TEXT NOT NULL, normalizedCode TEXT NOT NULL,
                    notes TEXT NOT NULL, archived INTEGER NOT NULL, revision INTEGER NOT NULL,
                    createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_locations_workspaceId_normalizedName ON locations(workspaceId, normalizedName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_locations_workspaceId_normalizedCode ON locations(workspaceId, normalizedCode)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_locations_workspaceId_archived_name ON locations(workspaceId, archived, name)")
                db.execSQL("""CREATE TABLE IF NOT EXISTS asset_transfer_events (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, assetId TEXT NOT NULL,
                    assetTag TEXT NOT NULL, serialNumber TEXT NOT NULL,
                    fromLocationName TEXT NOT NULL, toLocationId TEXT NOT NULL,
                    toLocationName TEXT NOT NULL, toLocationCode TEXT NOT NULL,
                    performedBy TEXT NOT NULL, notes TEXT NOT NULL,
                    baseAssetVersion INTEGER NOT NULL, targetAssetVersion INTEGER NOT NULL,
                    createdAt INTEGER NOT NULL, PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_asset_transfer_events_workspaceId_assetId_createdAt ON asset_transfer_events(workspaceId, assetId, createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_asset_transfer_events_workspaceId_toLocationId_createdAt ON asset_transfer_events(workspaceId, toLocationId, createdAt)")
            }
        }

        // Branding is 2.0 workspace-local. Custody rows keep the exact name/logo snapshot used
        // when signed so later settings edits cannot rewrite historical documents.
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS company_branding (
                    workspaceId TEXT NOT NULL, companyName TEXT NOT NULL,
                    logoPngBase64 TEXT, revision INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId))""")
                db.execSQL("ALTER TABLE custody_events ADD COLUMN brandingName TEXT NOT NULL DEFAULT 'Trackora'")
                db.execSQL("ALTER TABLE custody_events ADD COLUMN brandingLogoPngBase64 TEXT")
            }
        }

        // Repair tickets and their immutable activity log are 2.0-only local records. Existing
        // MAINTENANCE assets are left as they are (shown as "needs review" until a ticket exists).
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS repair_tickets (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, assetId TEXT NOT NULL,
                    assetTag TEXT NOT NULL, serialNumber TEXT NOT NULL, issue TEXT NOT NULL,
                    technician TEXT NOT NULL, costMilli INTEGER NOT NULL, status TEXT NOT NULL,
                    loggedComplete INTEGER NOT NULL, revision INTEGER NOT NULL,
                    createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, resolvedAt INTEGER,
                    PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_repair_tickets_workspaceId_assetId_createdAt ON repair_tickets(workspaceId, assetId, createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_repair_tickets_workspaceId_status_updatedAt ON repair_tickets(workspaceId, status, updatedAt)")
                db.execSQL("""CREATE TABLE IF NOT EXISTS repair_events (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, ticketId TEXT NOT NULL,
                    assetId TEXT NOT NULL, status TEXT NOT NULL, technician TEXT NOT NULL,
                    costMilli INTEGER NOT NULL, note TEXT NOT NULL, createdAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_repair_events_workspaceId_ticketId_createdAt ON repair_events(workspaceId, ticketId, createdAt)")
            }
        }

        // Software licenses are 2.0-only local records; no license keys and no legacy import.
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS software_licenses (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL,
                    vendor TEXT NOT NULL, category TEXT NOT NULL, totalSeats INTEGER NOT NULL,
                    usedSeats INTEGER NOT NULL, annualCostMilli INTEGER NOT NULL,
                    renewalDate TEXT NOT NULL, notes TEXT NOT NULL, archived INTEGER NOT NULL,
                    revision INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_software_licenses_workspaceId_archived_name ON software_licenses(workspaceId, archived, name)")
            }
        }

        // Equipment reservations are 2.0-only local records and never change asset rows.
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS asset_reservations (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, assetId TEXT NOT NULL,
                    assetTag TEXT NOT NULL, serialNumber TEXT NOT NULL, kind TEXT NOT NULL,
                    recipient TEXT NOT NULL, pickupDate TEXT NOT NULL, dueDate TEXT NOT NULL,
                    state TEXT NOT NULL, revision INTEGER NOT NULL, createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL, PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_asset_reservations_workspaceId_assetId_pickupDate ON asset_reservations(workspaceId, assetId, pickupDate)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_asset_reservations_workspaceId_state_pickupDate ON asset_reservations(workspaceId, state, pickupDate)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS custody_loans (
                    workspaceId TEXT NOT NULL, assignmentEventId TEXT NOT NULL, assetId TEXT NOT NULL,
                    assetTag TEXT NOT NULL, personName TEXT NOT NULL, dueDate TEXT NOT NULL,
                    originalDueDate TEXT NOT NULL, extensions INTEGER NOT NULL, revision INTEGER NOT NULL,
                    createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, assignmentEventId))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_custody_loans_workspaceId_dueDate ON custody_loans(workspaceId, dueDate)")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS consumables (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL, location TEXT NOT NULL,
                    nameKey TEXT NOT NULL, locationKey TEXT NOT NULL, minimum INTEGER NOT NULL,
                    quantity INTEGER NOT NULL, revision INTEGER NOT NULL, createdAt INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL, PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_consumables_workspaceId_name ON consumables(workspaceId, nameKey, locationKey)")
                db.execSQL("""CREATE TABLE IF NOT EXISTS stock_movements (
                    workspaceId TEXT NOT NULL, id TEXT NOT NULL, consumableId TEXT NOT NULL,
                    change INTEGER NOT NULL, quantityAfter INTEGER NOT NULL, createdAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, id))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_stock_movements_workspaceId_consumableId_createdAt ON stock_movements(workspaceId, consumableId, createdAt)")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS asset_financials (
                    workspaceId TEXT NOT NULL, assetId TEXT NOT NULL, purchaseDate TEXT NOT NULL,
                    warrantyExpires TEXT NOT NULL, purchaseCostMilli INTEGER NOT NULL,
                    residualValueMilli INTEGER NOT NULL, lifespanMonths INTEGER NOT NULL,
                    revision INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, assetId))""")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS license_seats (
                    workspaceId TEXT NOT NULL, licenseId TEXT NOT NULL, personId TEXT NOT NULL,
                    personName TEXT NOT NULL, assignedAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, licenseId, personId))""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_license_seats_workspaceId_personId ON license_seats(workspaceId, personId)")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS asset_specs (
                    workspaceId TEXT NOT NULL, assetId TEXT NOT NULL, processor TEXT NOT NULL, ram TEXT NOT NULL,
                    storage TEXT NOT NULL, operatingSystem TEXT NOT NULL, macAddress TEXT NOT NULL,
                    ipAddress TEXT NOT NULL, department TEXT NOT NULL, notes TEXT NOT NULL,
                    revision INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(workspaceId, assetId))""")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS record_sync_state (
                    workspaceId TEXT NOT NULL, recordId TEXT NOT NULL, tableName TEXT NOT NULL,
                    hash TEXT NOT NULL, syncedAt INTEGER NOT NULL, PRIMARY KEY(workspaceId, recordId))""")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS custody_loan_extensions (
                    workspaceId TEXT NOT NULL, assignmentEventId TEXT NOT NULL, seq INTEGER NOT NULL,
                    fromDate TEXT NOT NULL, toDate TEXT NOT NULL, reason TEXT NOT NULL, createdAt INTEGER NOT NULL,
                    PRIMARY KEY(workspaceId, assignmentEventId, seq))""")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Only add the column if it is missing, so the migration is safe to run on any copy of v17.
                val hasColumn = db.query("PRAGMA table_info(company_branding)").use { c ->
                    val nameIndex = c.getColumnIndexOrThrow("name")
                    var found = false
                    while (c.moveToNext()) if (c.getString(nameIndex) == "currencyCode") found = true
                    found
                }
                if (!hasColumn) db.execSQL("ALTER TABLE company_branding ADD COLUMN currencyCode TEXT NOT NULL DEFAULT 'KWD'")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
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
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
                .allowMainThreadQueries()
                .build()
        }
    }
}
