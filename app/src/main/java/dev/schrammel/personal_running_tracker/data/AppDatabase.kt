package dev.schrammel.personal_running_tracker.data

import android.app.Application
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@TypeConverters(Converters::class)
@Database(entities = [RunEntity::class, GpsEntity::class, SensorEntity::class, EstimatedPositionEntity::class, RunDiagnostic::class, SplitEntity::class, RunStateEntity::class, RunEvent::class, PersonalRecordCache::class, TargetEntity::class, GoalEntity::class, LapEntity::class, RouteEntity::class, RoutePointEntity::class, SafetyContactEntity::class, RunPhotoEntity::class, OfflineRegionEntity::class, GearEntity::class], version = 12, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun runDao(): RunDao
    abstract fun gpsDao(): GpsDao
    abstract fun sensorDao(): SensorDao
    abstract fun estimatedPositionDao(): EstimatedPositionDao
    abstract fun runDiagnosticDao(): RunDiagnosticDao
    abstract fun splitDao(): SplitDao
    abstract fun runStateDao(): RunStateDao
    abstract fun runEventDao(): RunEventDao
    abstract fun personalRecordCacheDao(): PersonalRecordCacheDao
    abstract fun targetDao(): TargetDao
    abstract fun goalDao(): GoalDao
    abstract fun lapDao(): LapDao
    abstract fun routeDao(): RouteDao
    abstract fun routePointDao(): RoutePointDao
    abstract fun safetyContactDao(): SafetyContactDao
    abstract fun runPhotoDao(): RunPhotoDao
    abstract fun offlineRegionDao(): OfflineRegionDao
    abstract fun gearDao(): GearDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Application): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context).also { instance -> INSTANCE = instance }
            }
        }

        /** Closes and clears the singleton so the underlying files can be replaced (backup restore). */
        fun closeInstance() {
            synchronized(this) {
                INSTANCE?.close()
                INSTANCE = null
            }
        }

        private fun buildDatabase(context: Application): AppDatabase {
            val encryption = DatabaseEncryption.prepare(context)
            val builder = Room.databaseBuilder(
                context,
                AppDatabase::class.java,
                "personal_running_tracker.db"
            )
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12)

            encryption.passphrase?.let { passphrase ->
                builder.openHelperFactory(SupportOpenHelperFactory(passphrase))
            }
            encryption.plaintextBackup?.let { backup ->
                builder.addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        // Keep the plaintext source until the encrypted database is opened
                        // successfully, including Room schema migrations.
                        backup.delete()
                    }
                })
            }
            return builder.build()
        }

        /** Adds crash-recovery state without touching existing run history. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS run_state (id INTEGER NOT NULL, runId INTEGER NOT NULL, isRunning INTEGER NOT NULL, isPaused INTEGER NOT NULL, accumElapsedMs INTEGER NOT NULL, accumMovingMs INTEGER NOT NULL, segmentStartMs INTEGER NOT NULL, distanceMeters REAL NOT NULL, stepCount INTEGER NOT NULL, trackingProfile TEXT NOT NULL, batteryStartPct INTEGER, PRIMARY KEY(id))",
                )
            }
        }

        /** Preserves existing data: new columns default to 0, new tables start empty. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE runs ADD COLUMN runningDurationSeconds INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE runs ADD COLUMN walkingDurationSeconds INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS run_events (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, runId INTEGER NOT NULL, timestamp INTEGER NOT NULL, label TEXT NOT NULL, type TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS pr_cache (distanceMeters REAL NOT NULL, bestSeconds INTEGER NOT NULL, runId INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(distanceMeters))"
                )
            }
        }

        /** Phase 0 groundwork: adds new tables (targets, goals, laps, routes, route_points,
         *  safety_contacts, run_photos) and new columns on runs (activityType, feelRating). */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS targets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, kind TEXT NOT NULL, targetValue REAL NOT NULL, periodStartMs INTEGER NOT NULL, periodEndMs INTEGER NOT NULL, activityType TEXT, completed INTEGER NOT NULL, completedAtMs INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS goals (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, kind TEXT NOT NULL, period TEXT NOT NULL, targetValue REAL NOT NULL, startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, completed INTEGER NOT NULL, completedAtMs INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS laps (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, runId INTEGER NOT NULL, lapNumber INTEGER NOT NULL, startTimestamp INTEGER NOT NULL, endTimestamp INTEGER NOT NULL, distanceMeters REAL NOT NULL, durationSeconds INTEGER NOT NULL, avgPace REAL NOT NULL, avgSpeed REAL NOT NULL, isManual INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS routes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, createdAt INTEGER NOT NULL, color TEXT NOT NULL DEFAULT '#FF5252')"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS route_points (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, routeId INTEGER NOT NULL, sequence INTEGER NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS safety_contacts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, phone TEXT NOT NULL, email TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS run_photos (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, runId INTEGER NOT NULL, filePath TEXT NOT NULL, timestampMs INTEGER NOT NULL, caption TEXT)"
                )
                db.execSQL("ALTER TABLE runs ADD COLUMN activityType TEXT NOT NULL DEFAULT 'OUTDOOR_RUN'")
                db.execSQL("ALTER TABLE runs ADD COLUMN feelRating INTEGER")
            }
        }

        /** Phase 0 groundwork: nothing extra beyond 5→6; schema version 7. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // No schema changes between v6 and v7 (kept to match version numbering).
            }
        }

        /** Phase 7: offline map regions are mirrored locally for listing and management. */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS offline_regions (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "regionId INTEGER NOT NULL, " +
                        "name TEXT NOT NULL, " +
                        "styleUrl TEXT NOT NULL, " +
                        "minLatitude REAL NOT NULL, " +
                        "minLongitude REAL NOT NULL, " +
                        "maxLatitude REAL NOT NULL, " +
                        "maxLongitude REAL NOT NULL, " +
                        "minZoom REAL NOT NULL, " +
                        "maxZoom REAL NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "completedResourceCount INTEGER NOT NULL, " +
                        "requiredResourceCount INTEGER NOT NULL, " +
                        "completedResourceSizeBytes INTEGER NOT NULL, " +
                        "isComplete INTEGER NOT NULL, " +
                        "lastError TEXT)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_offline_regions_regionId " +
                        "ON offline_regions (regionId)"
                )
            }
        }

        /** Keeps the selected activity type when an in-progress run is restored. */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE run_state ADD COLUMN activityType TEXT NOT NULL DEFAULT 'OUTDOOR_RUN'")
            }
        }

        /** Stores opt-in weather summaries with their run and recovery state. */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE runs ADD COLUMN startWeatherSummary TEXT")
                db.execSQL("ALTER TABLE runs ADD COLUMN endWeatherSummary TEXT")
                db.execSQL("ALTER TABLE run_state ADD COLUMN runStartWeatherSummary TEXT")
            }
        }

        /** Fixes schema mismatch for runs table (Room + SQLCipher strict validation). */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE runs_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        startTimestamp INTEGER NOT NULL,
                        endTimestamp INTEGER NOT NULL,
                        elapsedDurationSeconds INTEGER NOT NULL,
                        movingDurationSeconds INTEGER NOT NULL,
                        pausedDurationSeconds INTEGER NOT NULL,
                        distanceMeters REAL NOT NULL,
                        originalDistanceMeters REAL NOT NULL,
                        averagePaceSecondsPerMeter REAL NOT NULL,
                        averageSpeedMetersPerSecond REAL NOT NULL,
                        elevationGainMeters REAL NOT NULL,
                        elevationLossMeters REAL NOT NULL,
                        stepCount INTEGER NOT NULL,
                        trackingProfile TEXT NOT NULL,
                        trackingAlgorithmVersion TEXT NOT NULL,
                        userAdjusted INTEGER NOT NULL DEFAULT 0,
                        notes TEXT NOT NULL DEFAULT '',
                        runningDurationSeconds INTEGER NOT NULL DEFAULT 0,
                        walkingDurationSeconds INTEGER NOT NULL DEFAULT 0,
                        activityType TEXT NOT NULL DEFAULT 'OUTDOOR_RUN',
                        startWeatherSummary TEXT,
                        endWeatherSummary TEXT,
                        createdAt INTEGER NOT NULL,
                        modifiedAt INTEGER NOT NULL,
                        feelRating INTEGER
                    )
                """.trimIndent())
                // Preserve feelRating; it was added to runs in migration 5→6.
                db.execSQL("""
                    INSERT INTO runs_new (
                        id, startTimestamp, endTimestamp, elapsedDurationSeconds,
                        movingDurationSeconds, pausedDurationSeconds, distanceMeters,
                        originalDistanceMeters, averagePaceSecondsPerMeter,
                        averageSpeedMetersPerSecond, elevationGainMeters,
                        elevationLossMeters, stepCount, trackingProfile,
                        trackingAlgorithmVersion, userAdjusted, notes,
                        runningDurationSeconds, walkingDurationSeconds, activityType,
                        startWeatherSummary, endWeatherSummary, createdAt,
                        modifiedAt, feelRating
                    )
                    SELECT
                        id, startTimestamp, endTimestamp, elapsedDurationSeconds,
                        movingDurationSeconds, pausedDurationSeconds, distanceMeters,
                        originalDistanceMeters, averagePaceSecondsPerMeter,
                        averageSpeedMetersPerSecond, elevationGainMeters,
                        elevationLossMeters, stepCount, trackingProfile,
                        trackingAlgorithmVersion, userAdjusted, notes,
                        COALESCE(runningDurationSeconds, 0),
                        COALESCE(walkingDurationSeconds, 0),
                        COALESCE(activityType, 'OUTDOOR_RUN'),
                        startWeatherSummary, endWeatherSummary, createdAt,
                        modifiedAt, feelRating
                    FROM runs
                """.trimIndent())
                db.execSQL("DROP TABLE runs")
                db.execSQL("ALTER TABLE runs_new RENAME TO runs")
            }
        }

        /** Adds local shoes/gear records and nullable run assignment. */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE runs ADD COLUMN gearId INTEGER")
                db.execSQL(
                    """
                        CREATE TABLE IF NOT EXISTS gear (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            name TEXT NOT NULL,
                            retireAtMeters REAL NOT NULL,
                            retired INTEGER NOT NULL,
                            createdAt INTEGER NOT NULL
                        )
                    """.trimIndent()
                )
            }
        }
    }
}
