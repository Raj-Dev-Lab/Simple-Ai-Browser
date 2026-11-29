package com.simpleaibrowser.sab.data

import android.content.Context
import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "speed_dials")
data class SpeedDialEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val url: String,
    val accentHex: Long,
    val position: Int = 0
)

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val url: String,
    val folder: String = "General",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val url: String,
    val visitedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val systemDownloadId: Long = -1L,
    val fileName: String,
    val url: String,
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = -1L,
    val createdAt: Long = System.currentTimeMillis(),
    val localUri: String? = null,
    // CRITICAL: every defaultValue below MUST match the DEFAULT clause MIGRATION_3_4 adds.
    // Room validates the migrated SQLite schema against the entity schema; a missing
    // defaultValue here makes Room throw "Migration didn't properly handle downloads" when
    // the database opens — a permanent crash-on-launch for every upgrading user.
    @ColumnInfo(defaultValue = "") val taskId: String = UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "file") val kind: String = "file",
    @ColumnInfo(defaultValue = "completed") val status: String = "completed",
    @ColumnInfo(defaultValue = "0") val downloadedBytes: Long = 0L,
    @ColumnInfo(defaultValue = "0") val speedBytesPerSec: Long = 0L,
    @ColumnInfo(defaultValue = "-1") val etaSeconds: Long = -1L,
    @ColumnInfo(defaultValue = "1") val connectionsCount: Int = 1,
    @ColumnInfo(defaultValue = "0") val supportsRange: Boolean = false,
    @ColumnInfo(defaultValue = "") val stagingPath: String = "",
    val publicUri: String? = null,
    @ColumnInfo(defaultValue = "") val subfolder: String = "",
    val etag: String? = null,
    val segmentsJson: String? = null,
    val torrentInfoHash: String? = null,
    val torrentFilesJson: String? = null,
    @ColumnInfo(defaultValue = "0") val torrentPeers: Int = 0,
    @ColumnInfo(defaultValue = "0") val torrentSeeds: Int = 0,
    @ColumnInfo(defaultValue = "0") val sequentialTorrent: Boolean = false,
    @ColumnInfo(defaultValue = "0") val wifiOnly: Boolean = false,
    val errorMessage: String? = null,
    val sha256: String? = null,
    @ColumnInfo(defaultValue = "0") val completedAt: Long = 0L
)

@Entity(tableName = "saved_tabs")
data class SavedTabEntity(
    @PrimaryKey val tabId: String,
    val title: String,
    val url: String,
    val islandId: String? = null,
    val isActive: Boolean = false,
    val sortOrder: Int = 0
)

@Entity(tableName = "saved_islands")
data class SavedIslandEntity(
    @PrimaryKey val islandId: String,
    val name: String,
    val colorId: String,
    val isCollapsed: Boolean = false,
    val sortOrder: Int = 0
)

@Entity(tableName = "extension_records")
data class ExtensionRecordEntity(
    @PrimaryKey val extensionId: String,
    val name: String,
    val sourceType: String, // "amo" | "github" | "direct" | "builtin"
    val sourceRef: String,  // AMO guid/slug, GitHub "owner/repo", or direct XPI URL
    val installedVersion: String,
    val latestVersion: String? = null,
    val latestDownloadUrl: String? = null,
    val homepageUrl: String? = null,
    val iconUrl: String? = null,
    val autoUpdateEnabled: Boolean = true,
    val lastCheckedAt: Long = 0L,
    val lastUpdatedAt: Long = System.currentTimeMillis(),
    val lastError: String? = null
)

@Dao
interface SpeedDialDao {
    @Query("SELECT * FROM speed_dials ORDER BY position ASC, id ASC")
    fun observeAll(): Flow<List<SpeedDialEntity>>

    @Query("SELECT COUNT(*) FROM speed_dials")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<SpeedDialEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SpeedDialEntity)

    @Query("DELETE FROM speed_dials WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE url = :url LIMIT 1")
    suspend fun findByUrl(url: String): BookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM bookmarks WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT 250")
    fun observeRecent(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE url = :url ORDER BY visitedAt DESC LIMIT 1")
    suspend fun findLatestByUrl(url: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: HistoryEntity)

    @Query("UPDATE history SET title = :title, visitedAt = :visitedAt WHERE id = :id")
    suspend fun updateVisit(id: Long, title: String, visitedAt: Long)

    @Query("DELETE FROM history WHERE url = :url AND id != :keepId")
    suspend fun deleteOlderDuplicates(url: String, keepId: Long)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM history")
    suspend fun clearAll()
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    suspend fun getAll(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE taskId = :taskId LIMIT 1")
    suspend fun findByTaskId(taskId: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE torrentInfoHash = :infoHash LIMIT 1")
    suspend fun findByInfoHash(infoHash: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: DownloadEntity): Long

    @Query(
        "UPDATE downloads SET fileName = :fileName, sizeBytes = :sizeBytes, downloadedBytes = :downloadedBytes, " +
            "speedBytesPerSec = :speedBytesPerSec, etaSeconds = :etaSeconds, status = :status, " +
            "supportsRange = :supportsRange, etag = :etag, segmentsJson = :segmentsJson, " +
            "torrentPeers = :torrentPeers, torrentSeeds = :torrentSeeds, torrentFilesJson = :torrentFilesJson, " +
            "torrentInfoHash = :torrentInfoHash, errorMessage = :errorMessage WHERE taskId = :taskId"
    )
    suspend fun updateRuntimeState(
        taskId: String,
        fileName: String,
        sizeBytes: Long,
        downloadedBytes: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long,
        status: String,
        supportsRange: Boolean,
        etag: String?,
        segmentsJson: String?,
        torrentPeers: Int,
        torrentSeeds: Int,
        torrentFilesJson: String?,
        torrentInfoHash: String?,
        errorMessage: String?
    )

    @Query(
        "UPDATE downloads SET status = :status, speedBytesPerSec = 0, etaSeconds = -1, errorMessage = :errorMessage " +
            "WHERE taskId = :taskId"
    )
    suspend fun updateStatus(taskId: String, status: String, errorMessage: String? = null)

    @Query(
        "UPDATE downloads SET status = 'completed', downloadedBytes = :totalBytes, sizeBytes = :totalBytes, " +
            "speedBytesPerSec = 0, etaSeconds = 0, localUri = :localUri, publicUri = :publicUri, " +
            "stagingPath = :stagingPath, sha256 = :sha256, completedAt = :completedAt, errorMessage = NULL " +
            "WHERE taskId = :taskId"
    )
    suspend fun markCompleted(
        taskId: String,
        totalBytes: Long,
        localUri: String?,
        publicUri: String?,
        stagingPath: String,
        sha256: String?,
        completedAt: Long
    )

    @Query("UPDATE downloads SET sequentialTorrent = :sequential WHERE taskId = :taskId")
    suspend fun setTorrentSequential(taskId: String, sequential: Boolean)

    @Query("UPDATE downloads SET torrentFilesJson = :filesJson WHERE taskId = :taskId")
    suspend fun updateTorrentFilesJson(taskId: String, filesJson: String)

    @Query("UPDATE downloads SET fileName = :fileName, stagingPath = :stagingPath, localUri = :localUri, publicUri = :publicUri WHERE taskId = :taskId")
    suspend fun updateFileLocations(
        taskId: String,
        fileName: String,
        stagingPath: String,
        localUri: String?,
        publicUri: String?
    )

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('completed', 'failed', 'cancelled')")
    suspend fun clearFinished()

    @Query("DELETE FROM downloads")
    suspend fun clearAll()
}

@Dao
interface SessionSnapshotDao {
    @Query("SELECT * FROM saved_tabs ORDER BY sortOrder ASC")
    suspend fun getSavedTabs(): List<SavedTabEntity>

    @Query("SELECT * FROM saved_islands ORDER BY sortOrder ASC")
    suspend fun getSavedIslands(): List<SavedIslandEntity>

    @Query("DELETE FROM saved_tabs")
    suspend fun clearSavedTabs()

    @Query("DELETE FROM saved_islands")
    suspend fun clearSavedIslands()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTabs(tabs: List<SavedTabEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIslands(islands: List<SavedIslandEntity>)
}

@Dao
interface ExtensionRecordDao {
    @Query("SELECT * FROM extension_records ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<ExtensionRecordEntity>>

    @Query("SELECT * FROM extension_records")
    suspend fun getAll(): List<ExtensionRecordEntity>

    @Query("SELECT * FROM extension_records WHERE extensionId = :extensionId LIMIT 1")
    suspend fun findById(extensionId: String): ExtensionRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: ExtensionRecordEntity)

    @Query("UPDATE extension_records SET autoUpdateEnabled = :enabled WHERE extensionId = :extensionId")
    suspend fun setAutoUpdate(extensionId: String, enabled: Boolean)

    @Query(
        "UPDATE extension_records SET latestVersion = :latestVersion, latestDownloadUrl = :downloadUrl, " +
            "lastCheckedAt = :checkedAt, lastError = :error WHERE extensionId = :extensionId"
    )
    suspend fun updateCheckMetadata(
        extensionId: String,
        latestVersion: String?,
        downloadUrl: String?,
        checkedAt: Long,
        error: String?
    )

    @Query("DELETE FROM extension_records WHERE extensionId = :extensionId")
    suspend fun deleteById(extensionId: String)
}

@Entity(
    tableName = "site_permissions",
    primaryKeys = ["origin", "permission"]
)
data class SitePermissionEntity(
    val origin: String,
    val permission: String,
    val allow: Boolean,
    val updatedAt: Long = System.currentTimeMillis()
)

@Dao
interface SitePermissionDao {
    @Query("SELECT * FROM site_permissions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SitePermissionEntity>>

    @Query("SELECT * FROM site_permissions ORDER BY updatedAt DESC")
    suspend fun getAll(): List<SitePermissionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SitePermissionEntity)

    @Query("DELETE FROM site_permissions WHERE origin = :origin AND permission = :permission")
    suspend fun delete(origin: String, permission: String)

    @Query("DELETE FROM site_permissions WHERE origin = :origin")
    suspend fun deleteAllForOrigin(origin: String)

    @Query("DELETE FROM site_permissions")
    suspend fun clearAll()
}

/**
 * Dashboard vault: passwords and TOTP seeds. Only ciphertext is stored — plaintext secrets
 * exist exclusively in memory (DashboardViewModel) and are produced on demand via the
 * injected [com.simpleaibrowser.sab.core.dashboard.VaultCipher] (AndroidKeyStore AES-256-GCM).
 *
 * NOTE on schema: every column here is created WITHOUT a DEFAULT clause in MIGRATION_5_6, so
 * unlike DownloadEntity there are no @ColumnInfo(defaultValue=...) requirements. If you ever
 * add a column with a DEFAULT clause in a migration, mirror it in the entity (see the
 * invariant comment on DownloadEntity).
 */
@Entity(tableName = "vault_entries")
data class VaultEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val username: String,
    val url: String,
    val passwordCipher: ByteArray,
    val notesCipher: ByteArray? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "totp_entries")
data class TotpEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val label: String,
    val issuer: String,
    val secretCipher: ByteArray,
    val algorithm: String,
    val digits: Int,
    val period: Int,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface VaultDao {
    @Query("SELECT * FROM vault_entries ORDER BY updatedAt DESC")
    fun getAll(): Flow<List<VaultEntryEntity>>

    @Query("SELECT * FROM vault_entries WHERE id = :id")
    suspend fun getById(id: Long): VaultEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: VaultEntryEntity): Long

    @Query("DELETE FROM vault_entries WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM vault_entries")
    suspend fun clearAll()
}

@Dao
interface TotpDao {
    @Query("SELECT * FROM totp_entries ORDER BY createdAt ASC")
    fun getAll(): Flow<List<TotpEntryEntity>>

    @Query("SELECT * FROM totp_entries WHERE id = :id")
    suspend fun getById(id: Long): TotpEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TotpEntryEntity): Long

    @Query("DELETE FROM totp_entries WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM totp_entries")
    suspend fun clearAll()
}

@Database(
    entities = [
        SpeedDialEntity::class,
        BookmarkEntity::class,
        HistoryEntity::class,
        DownloadEntity::class,
        SavedTabEntity::class,
        SavedIslandEntity::class,
        ExtensionRecordEntity::class,
        SitePermissionEntity::class,
        VaultEntryEntity::class,
        TotpEntryEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class SabDatabase : RoomDatabase() {
    abstract fun speedDialDao(): SpeedDialDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun historyDao(): HistoryDao
    abstract fun downloadDao(): DownloadDao
    abstract fun sessionSnapshotDao(): SessionSnapshotDao
    abstract fun extensionRecordDao(): ExtensionRecordDao
    abstract fun sitePermissionDao(): SitePermissionDao
    abstract fun vaultDao(): VaultDao
    abstract fun totpDao(): TotpDao

    companion object {
        /** Production database file name (Room storage, app-private). */
        const val DATABASE_NAME = "sab_browser.db"

        @Volatile
        private var instance: SabDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `downloads` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `systemDownloadId` INTEGER NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `saved_tabs` (
                        `tabId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `islandId` TEXT,
                        `isActive` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`tabId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `saved_islands` (
                        `islandId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `colorId` TEXT NOT NULL,
                        `isCollapsed` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`islandId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `localUri` TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `extension_records` (
                        `extensionId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `sourceRef` TEXT NOT NULL,
                        `installedVersion` TEXT NOT NULL,
                        `latestVersion` TEXT,
                        `latestDownloadUrl` TEXT,
                        `homepageUrl` TEXT,
                        `iconUrl` TEXT,
                        `autoUpdateEnabled` INTEGER NOT NULL,
                        `lastCheckedAt` INTEGER NOT NULL,
                        `lastUpdatedAt` INTEGER NOT NULL,
                        `lastError` TEXT,
                        PRIMARY KEY(`extensionId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `taskId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE `downloads` SET `taskId` = 'legacy-' || `id` WHERE `taskId` = ''")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'file'")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `status` TEXT NOT NULL DEFAULT 'completed'")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `downloadedBytes` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `downloads` SET `downloadedBytes` = CASE WHEN `sizeBytes` > 0 THEN `sizeBytes` ELSE 0 END")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `speedBytesPerSec` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `etaSeconds` INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `connectionsCount` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `supportsRange` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `stagingPath` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `publicUri` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `subfolder` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `etag` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `segmentsJson` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `torrentInfoHash` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `torrentFilesJson` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `torrentPeers` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `torrentSeeds` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `sequentialTorrent` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `wifiOnly` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `errorMessage` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `sha256` TEXT")
                db.execSQL("ALTER TABLE `downloads` ADD COLUMN `completedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `downloads` SET `completedAt` = `createdAt`")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `site_permissions` (
                        `origin` TEXT NOT NULL,
                        `permission` TEXT NOT NULL,
                        `allow` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`origin`, `permission`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * v5 -> v6: dashboard vault (passwords + TOTP seeds). New tables only — v5 tables are
         * untouched, so no existing user data can be affected by this migration.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vault_entries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `username` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `passwordCipher` BLOB NOT NULL,
                        `notesCipher` BLOB,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `totp_entries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `label` TEXT NOT NULL,
                        `issuer` TEXT NOT NULL,
                        `secretCipher` BLOB NOT NULL,
                        `algorithm` TEXT NOT NULL,
                        `digits` INTEGER NOT NULL,
                        `period` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Builds a Room database with the production configuration (all migrations + the
         * destructive last-resort net). Single entry point so tests can exercise the exact
         * production upgrade path on an isolated file (DatabaseUpgradeTest) without the
         * process-wide singleton returning a different, already-open instance.
         */
        fun build(context: Context, name: String = DATABASE_NAME): SabDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SabDatabase::class.java,
                name
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                // Last-resort net: if a future upgrade path is ever missing or a schema is
                // damaged beyond repair, rebuild the database instead of crashing on every
                // launch. Normal upgrades go through the real migrations above and keep
                // all data; only an unmatched path (or an unrecoverable schema) is reset.
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()

        fun getInstance(context: Context): SabDatabase {
            return instance ?: synchronized(this) {
                instance ?: build(context).also { instance = it }
            }
        }
    }
}
