package app.notibridge.storage

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "destination")
data class DestinationEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val method: String,
    val enabled: Boolean,
    val preset: String,
    val timeoutMs: Int,
    val hmacEnabled: Boolean,
    val hmacSecretCipher: ByteArray?,
    val pausedReason: String?,
    val cooldownSec: Int,
    val hourlyCap: Int,
    val template: String?,
)

@Entity(
    tableName = "destination_header",
    foreignKeys = [
        ForeignKey(
            entity = DestinationEntity::class,
            parentColumns = ["id"],
            childColumns = ["destinationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("destinationId")],
)
data class HeaderEntity(
    @PrimaryKey val id: String,
    val destinationId: String,
    val name: String,
    val valueCipher: ByteArray,
    val isSecret: Boolean,
)

@Entity(tableName = "app_selection")
data class AppSelectionEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val enabled: Boolean,
    val role: String,
    val addedAt: Long,
)

@Entity(tableName = "rule")
data class RuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val enabled: Boolean,
    val priority: Int,
    val scopeKind: String,
    val scopePackages: String,
    val matchJson: String,
    val otpPolicy: String,
    val maskJson: String,
    val includeBody: Boolean,
    val cooldownSec: Int,
    val batchWindowSec: Int,
    val destinationId: String,
    val stopOnMatch: Boolean,
)

@Entity(
    tableName = "event",
    indices = [Index(value = ["dedupeKey"], unique = true)],
)
data class EventEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val packageName: String,
    val appLabel: String,
    val sbnKey: String,
    val conversationKey: String,
    val category: String,
    val channelId: String,
    val sender: String,
    val title: String,
    val bodyCipher: ByteArray?,
    val bodyLen: Int,
    val postedAt: Long,
    val capturedAt: Long,
    val dedupeKey: String,
    val otpDetected: Boolean,
    val masked: Boolean,
    val hiddenByOs: Boolean,
    val truncated: Boolean,
    val filterReason: String?,
)

@Entity(
    tableName = "delivery",
    foreignKeys = [
        ForeignKey(
            entity = EventEntity::class,
            parentColumns = ["id"],
            childColumns = ["eventId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["eventId", "ruleId", "destinationId"], unique = true),
        Index("status"),
        Index("nextAttemptAt"),
        Index(value = ["ruleId", "status"]),
    ],
)
data class DeliveryEntity(
    @PrimaryKey val id: String,
    val eventId: String,
    val ruleId: String,
    val destinationId: String,
    val status: String,
    val attemptCount: Int,
    val nextAttemptAt: Long,
    val lastHttpCode: Int?,
    val lastErrorClass: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val ignoreAge: Boolean,
    val bodyCipher: ByteArray? = null,
    @ColumnInfo(defaultValue = "0") val masked: Boolean = false,
    @ColumnInfo(defaultValue = "0") val truncated: Boolean = false,
)

@Entity(
    tableName = "delivery_attempt",
    foreignKeys = [
        ForeignKey(
            entity = DeliveryEntity::class,
            parentColumns = ["id"],
            childColumns = ["deliveryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("deliveryId")],
)
data class AttemptEntity(
    @PrimaryKey val id: String,
    val deliveryId: String,
    val at: Long,
    val httpCode: Int?,
    val durationMs: Long,
    val errorClass: String?,
    val respSnippet: String?,
)

@Entity(tableName = "conversation_watermark", primaryKeys = ["packageName", "sbnKey"])
data class WatermarkEntity(
    val packageName: String,
    val sbnKey: String,
    val lastMessageTime: Long,
    val messageCount: Int,
    @ColumnInfo(defaultValue = "''") val lastContentHash: String = "",
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0L,
)

@Entity(tableName = "filtered_log")
data class FilteredLogEntity(
    @PrimaryKey val id: String,
    val at: Long,
    val packageName: String,
    val reason: String,
    val textLen: Int,
)

data class EventStatusRow(
    @Embedded val event: EventEntity,
    val pendingCount: Int,
    val deadCount: Int,
    val summaryCount: Int,
    val sentCount: Int,
) {
    fun resolvedKind(): String = when {
        pendingCount > 0 -> "pending"
        deadCount > 0 -> "failed"
        summaryCount > 0 -> "summary"
        sentCount > 0 -> "sent"
        else -> event.filterReason ?: "pending"
    }

    companion object {
        /** Same result as [resolvedKind], for one event whose deliveries are already loaded. */
        fun kindOf(deliveries: List<DeliveryEntity>, filterReason: String?): String = when {
            deliveries.any { it.status in setOf("PENDING", "RETRY_WAIT", "SENDING", "PAUSED") } -> "pending"
            deliveries.any { it.status == "DEAD" } -> "failed"
            deliveries.any { it.lastErrorClass == "summary" } -> "summary"
            deliveries.any { it.status == "SENT" } -> "sent"
            else -> filterReason ?: "pending"
        }
    }
}

data class RuleLastMatch(
    val ruleId: String,
    val lastPostedAt: Long?,
)

data class CaptureEntry(
    val event: EventEntity,
    val deliveries: List<DeliveryEntity> = emptyList(),
)

data class CaptureCommitResult(
    val queuedCount: Int,
    val insertedEventIds: Set<String>,
)

data class BackupImportSummary(
    val newDestinations: Int,
    val mergedDestinations: Int,
    val missingDestinationRules: Int,
)

@Dao
abstract class BridgeDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertEvent(event: EventEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertDeliveries(rows: List<DeliveryEntity>)

    @Transaction
    open suspend fun insertFresh(event: EventEntity, deliveries: List<DeliveryEntity>): Boolean {
        if (insertEvent(event) == -1L) return false
        if (deliveries.isNotEmpty()) insertDeliveries(deliveries)
        return true
    }

    @Transaction
    open suspend fun commitCapture(
        entries: List<CaptureEntry>,
        watermark: WatermarkEntity?,
    ): CaptureCommitResult {
        var queued = 0
        val inserted = LinkedHashSet<String>(entries.size)
        for (entry in entries) {
            if (insertFresh(entry.event, entry.deliveries)) {
                inserted.add(entry.event.id)
                if (entry.deliveries.isNotEmpty()) queued++
            }
        }
        if (watermark != null) {
            upsertWatermark(watermark)
        }
        return CaptureCommitResult(queuedCount = queued, insertedEventIds = inserted)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertDestination(row: DestinationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertDestinationStrict(row: DestinationEntity)

    @Query(
        """
        UPDATE destination
        SET name = :name, url = :url, method = :method, enabled = :enabled,
            preset = :preset, timeoutMs = :timeoutMs, cooldownSec = :cooldownSec,
            hourlyCap = :hourlyCap, template = :template
        WHERE id = :id
        """,
    )
    abstract suspend fun updateDestinationMetadata(
        id: String,
        name: String,
        url: String,
        method: String,
        enabled: Boolean,
        preset: String,
        timeoutMs: Int,
        cooldownSec: Int,
        hourlyCap: Int,
        template: String?,
    )

    @Transaction
    open suspend fun importBackupAtomically(
        destinations: List<DestinationEntity>,
        rules: List<RuleEntity>,
        apps: List<AppSelectionEntity>,
    ): BackupImportSummary {
        val existingById = destinations().associateBy { it.id }
        val idRemap = HashMap<String, String>()
        var newDests = 0
        var mergedDests = 0
        for (row in destinations) {
            val existing = existingById[row.id]
            when {
                existing == null -> {
                    insertDestinationStrict(row)
                    newDests++
                }
                existing.url == row.url -> {
                    updateDestinationMetadata(
                        id = row.id,
                        name = row.name,
                        url = row.url,
                        method = row.method,
                        enabled = row.enabled,
                        preset = row.preset,
                        timeoutMs = row.timeoutMs,
                        cooldownSec = row.cooldownSec,
                        hourlyCap = row.hourlyCap,
                        template = row.template,
                    )
                    mergedDests++
                }
                else -> {
                    val freshId = app.notibridge.core.Ulid.generate()
                    idRemap[row.id] = freshId
                    insertDestinationStrict(row.copy(id = freshId))
                    newDests++
                }
            }
        }
        val remappedRules = rules.map { rule ->
            val remapped = idRemap[rule.destinationId]
            if (remapped != null) rule.copy(destinationId = remapped) else rule
        }
        remappedRules.forEach { upsertRule(it) }
        apps.forEach { upsertApp(it) }
        val knownDestIds = destinations().mapTo(HashSet()) { it.id }
        val missing = remappedRules.count { it.destinationId.isNotBlank() && it.destinationId !in knownDestIds }
        return BackupImportSummary(
            newDestinations = newDests,
            mergedDestinations = mergedDests,
            missingDestinationRules = missing,
        )
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertHeader(row: HeaderEntity)

    @Query("DELETE FROM destination_header WHERE destinationId = :destinationId")
    abstract suspend fun deleteHeaders(destinationId: String)

    @Transaction
    open suspend fun saveDestinationAtomically(
        destination: DestinationEntity,
        headers: List<HeaderEntity>,
    ) {
        upsertDestination(destination)
        deleteHeaders(destination.id)
        headers.forEach { upsertHeader(it) }
        attachDefaultDestination(destination.id)
    }

    @Query("DELETE FROM destination WHERE id = :id")
    abstract suspend fun deleteDestination(id: String)

    @Query("SELECT COUNT(*) FROM rule WHERE destinationId = :destinationId")
    abstract suspend fun countRulesForDestination(destinationId: String): Int

    @Query("UPDATE rule SET destinationId = '' WHERE destinationId = :destinationId")
    abstract suspend fun detachRulesForDestination(destinationId: String): Int

    @Query("DELETE FROM delivery WHERE destinationId = :destinationId AND status IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED')")
    abstract suspend fun deleteQueuedDeliveriesForDestination(destinationId: String): Int

    @Transaction
    open suspend fun deleteDestinationAndDetachRules(destinationId: String): Int {
        val affected = detachRulesForDestination(destinationId)
        deleteQueuedDeliveriesForDestination(destinationId)
        deleteDestination(destinationId)
        return affected
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertApp(row: AppSelectionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertRule(row: RuleEntity)

    @Query("UPDATE rule SET destinationId = :destinationId WHERE TRIM(destinationId) = ''")
    abstract suspend fun attachDefaultDestination(destinationId: String): Int

    @Query("DELETE FROM rule WHERE id = :id")
    abstract suspend fun deleteRule(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertWatermark(row: WatermarkEntity)

    @Query("DELETE FROM conversation_watermark WHERE packageName = :packageName AND sbnKey = :sbnKey")
    abstract suspend fun deleteWatermark(packageName: String, sbnKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertFiltered(row: FilteredLogEntity)

    @Insert
    abstract suspend fun insertAttempt(row: AttemptEntity)

    @Query("SELECT * FROM destination ORDER BY name")
    abstract fun observeDestinations(): Flow<List<DestinationEntity>>

    @Query("SELECT * FROM destination ORDER BY name")
    abstract suspend fun destinations(): List<DestinationEntity>

    @Query("SELECT * FROM destination WHERE id = :id")
    abstract suspend fun destination(id: String): DestinationEntity?

    @Query("SELECT * FROM destination_header WHERE destinationId = :destinationId")
    abstract suspend fun headers(destinationId: String): List<HeaderEntity>

    @Query("SELECT * FROM app_selection")
    abstract fun observeApps(): Flow<List<AppSelectionEntity>>

    @Query("SELECT * FROM app_selection WHERE packageName = :packageName")
    abstract suspend fun app(packageName: String): AppSelectionEntity?

    @Query("SELECT * FROM rule ORDER BY priority DESC, id ASC")
    abstract suspend fun rules(): List<RuleEntity>

    @Query("SELECT * FROM rule ORDER BY priority DESC, id ASC")
    abstract fun observeRules(): Flow<List<RuleEntity>>

    @Query("SELECT * FROM rule WHERE id = :id")
    abstract suspend fun rule(id: String): RuleEntity?

    @Query("SELECT * FROM conversation_watermark WHERE packageName = :packageName AND sbnKey = :sbnKey")
    abstract suspend fun watermark(packageName: String, sbnKey: String): WatermarkEntity?

    @Query("SELECT * FROM event ORDER BY postedAt DESC LIMIT 200")
    abstract fun observeEvents(): Flow<List<EventEntity>>

    @Query(
        """
        SELECT e.*,
            COALESCE(SUM(CASE WHEN d.status IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED') THEN 1 ELSE 0 END), 0) AS pendingCount,
            COALESCE(SUM(CASE WHEN d.status = 'DEAD' THEN 1 ELSE 0 END), 0) AS deadCount,
            COALESCE(SUM(CASE WHEN d.lastErrorClass = 'summary' THEN 1 ELSE 0 END), 0) AS summaryCount,
            COALESCE(SUM(CASE WHEN d.status = 'SENT' THEN 1 ELSE 0 END), 0) AS sentCount
        FROM event e
        LEFT JOIN delivery d ON d.eventId = e.id
        GROUP BY e.id
        ORDER BY e.postedAt DESC
        LIMIT 200
        """,
    )
    abstract fun observeEventsWithStatus(): Flow<List<EventStatusRow>>

    @Query("SELECT * FROM event WHERE id = :id")
    abstract suspend fun event(id: String): EventEntity?

    @Query("SELECT * FROM filtered_log ORDER BY at DESC LIMIT 100")
    abstract fun observeFiltered(): Flow<List<FilteredLogEntity>>

    @Query("SELECT * FROM filtered_log WHERE reason = 'duplicate' ORDER BY at DESC LIMIT 100")
    abstract fun observeDuplicates(): Flow<List<FilteredLogEntity>>

    @Query("SELECT * FROM delivery WHERE eventId = :eventId")
    abstract suspend fun deliveriesFor(eventId: String): List<DeliveryEntity>

    @Query("SELECT * FROM delivery WHERE eventId = :eventId")
    abstract fun observeDeliveriesFor(eventId: String): Flow<List<DeliveryEntity>>

    @Query("SELECT * FROM delivery_attempt WHERE deliveryId = :deliveryId ORDER BY at ASC")
    abstract fun observeAttempts(deliveryId: String): Flow<List<AttemptEntity>>

    @Query(
        """
        SELECT d.* FROM delivery d
        LEFT JOIN destination dest ON dest.id = d.destinationId
        WHERE d.status IN ('PENDING', 'RETRY_WAIT')
          AND d.nextAttemptAt <= :now
          AND (dest.id IS NULL OR (dest.enabled = 1 AND dest.pausedReason IS NULL))
        ORDER BY d.nextAttemptAt ASC
        LIMIT :limit
        """,
    )
    abstract suspend fun due(now: Long, limit: Int = 30): List<DeliveryEntity>

    @Query(
        """
        UPDATE delivery
        SET status = 'PENDING', updatedAt = :now
        WHERE status = 'SENDING' AND updatedAt < :cutoff
        """,
    )
    abstract suspend fun recoverStuck(cutoff: Long, now: Long)

    @Query(
        """
        UPDATE delivery
        SET status = :status, attemptCount = :attemptCount, nextAttemptAt = :nextAttemptAt,
            lastHttpCode = :httpCode, lastErrorClass = :errorClass, updatedAt = :now, ignoreAge = :ignoreAge
        WHERE id = :id AND status IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED', 'DEAD')
        """,
    )
    abstract suspend fun updateDelivery(
        id: String,
        status: String,
        attemptCount: Int,
        nextAttemptAt: Long,
        httpCode: Int?,
        errorClass: String?,
        now: Long,
        ignoreAge: Boolean,
    )

    @Query(
        """
        UPDATE delivery SET status = 'SENDING', updatedAt = :now
        WHERE id = :id AND status IN ('PENDING', 'RETRY_WAIT')
        """,
    )
    abstract suspend fun claim(id: String, now: Long): Int

    @Query(
        """
        SELECT MIN(d.nextAttemptAt) FROM delivery d
        LEFT JOIN destination dest ON dest.id = d.destinationId
        WHERE d.status IN ('PENDING', 'RETRY_WAIT')
          AND (dest.id IS NULL OR (dest.enabled = 1 AND dest.pausedReason IS NULL))
        """,
    )
    abstract suspend fun soonest(): Long?

    @Query("SELECT COUNT(*) FROM delivery WHERE status = 'SENT' AND updatedAt >= :start")
    abstract fun observeSentSince(start: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM delivery WHERE status IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED')")
    abstract fun observePending(): Flow<Int>

    @Query("SELECT COUNT(*) FROM delivery WHERE status = 'DEAD'")
    abstract fun observeDead(): Flow<Int>

    @Query("SELECT MAX(at) FROM delivery_attempt WHERE httpCode BETWEEN 200 AND 299")
    abstract fun observeLastSuccess(): Flow<Long?>

    @Query("SELECT * FROM delivery WHERE status = 'DEAD' ORDER BY updatedAt DESC LIMIT 1")
    abstract fun observeLatestDead(): Flow<DeliveryEntity?>

    @Query("SELECT MIN(createdAt) FROM delivery WHERE status IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED')")
    abstract suspend fun oldestQueuedAt(): Long?

    @Query("SELECT MAX(postedAt) FROM event")
    abstract suspend fun latestEventAt(): Long?

    @Query(
        """
        SELECT a.at FROM delivery_attempt a
        JOIN delivery d ON d.id = a.deliveryId
        WHERE d.destinationId = :destinationId AND a.httpCode BETWEEN 200 AND 299 AND a.at >= :start
        """,
    )
    abstract suspend fun successTimes(destinationId: String, start: Long): List<Long>

    @Query(
        """
        SELECT MAX(a.at) FROM delivery_attempt a
        JOIN delivery d ON d.id = a.deliveryId
        WHERE d.destinationId = :destinationId AND a.httpCode BETWEEN 200 AND 299
        """,
    )
    abstract suspend fun lastSuccess(destinationId: String): Long?

    @Query(
        """
        UPDATE destination SET pausedReason = :reason WHERE id = :id
        """,
    )
    abstract suspend fun setPaused(id: String, reason: String?)

    @Query(
        """
        UPDATE delivery SET status = 'PAUSED', updatedAt = :now
        WHERE destinationId = :destinationId AND status IN ('PENDING', 'RETRY_WAIT', 'SENDING')
        """,
    )
    abstract suspend fun pauseQueue(destinationId: String, now: Long)

    @Query(
        """
        UPDATE delivery SET status = 'PENDING', nextAttemptAt = :now, updatedAt = :now
        WHERE destinationId = :destinationId AND status = 'PAUSED'
        """,
    )
    abstract suspend fun resumeQueue(destinationId: String, now: Long)

    @Query(
        """
        UPDATE event SET bodyCipher = NULL
        WHERE bodyCipher IS NOT NULL AND postedAt < :cutoff
        AND id NOT IN (
            SELECT eventId FROM delivery WHERE status IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED')
        )
        """,
    )
    abstract suspend fun forgetEventBodies(cutoff: Long)

    @Query(
        """
        UPDATE delivery SET bodyCipher = NULL
        WHERE bodyCipher IS NOT NULL
        AND status NOT IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED')
        AND eventId IN (SELECT id FROM event WHERE postedAt < :cutoff)
        """,
    )
    abstract suspend fun forgetDeliveryBodies(cutoff: Long)

    @Transaction
    open suspend fun forgetBodies(cutoff: Long) {
        forgetEventBodies(cutoff)
        forgetDeliveryBodies(cutoff)
    }

    @Query("DELETE FROM delivery_attempt WHERE at < :cutoff")
    abstract suspend fun forgetAttempts(cutoff: Long)

    @Query("DELETE FROM filtered_log WHERE at < :cutoff")
    abstract suspend fun forgetFiltered(cutoff: Long)

    @Query(
        """
        DELETE FROM event
        WHERE postedAt < :cutoff
        AND id NOT IN (
            SELECT eventId FROM delivery WHERE status IN ('PENDING', 'RETRY_WAIT', 'SENDING', 'PAUSED')
        )
        """,
    )
    abstract suspend fun pruneOldEvents(cutoff: Long): Int

    @Query(
        """
        DELETE FROM conversation_watermark
        WHERE (updatedAt > 0 AND updatedAt < :cutoff)
           OR (updatedAt = 0 AND lastMessageTime > 0 AND lastMessageTime < :cutoff)
        """,
    )
    abstract suspend fun pruneOldWatermarks(cutoff: Long): Int

    @Query(
        """
        SELECT COUNT(*) FROM delivery d
        JOIN event e ON e.id = d.eventId
        WHERE d.destinationId = :destinationId AND d.ruleId = :ruleId AND d.status = 'SENT' AND d.updatedAt >= :start
        """,
    )
    abstract suspend fun sentRuleSince(destinationId: String, ruleId: String, start: Long): Int

    @Query(
        """
        SELECT MAX(e.postedAt) FROM delivery d
        JOIN event e ON e.id = d.eventId
        WHERE d.ruleId = :ruleId AND d.status != 'DEAD'
        """,
    )
    abstract suspend fun lastRuleMatch(ruleId: String): Long?

    @Query(
        """
        SELECT d.ruleId AS ruleId, MAX(e.postedAt) AS lastPostedAt
        FROM delivery d
        JOIN event e ON e.id = d.eventId
        WHERE d.status != 'DEAD'
        GROUP BY d.ruleId
        """,
    )
    abstract suspend fun lastRuleMatches(): List<RuleLastMatch>
}

@Database(
    entities = [
        DestinationEntity::class,
        HeaderEntity::class,
        AppSelectionEntity::class,
        RuleEntity::class,
        EventEntity::class,
        DeliveryEntity::class,
        AttemptEntity::class,
        WatermarkEntity::class,
        FilteredLogEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): BridgeDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE delivery ADD COLUMN bodyCipher BLOB")
                db.execSQL("ALTER TABLE delivery ADD COLUMN masked INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE delivery ADD COLUMN truncated INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation_watermark ADD COLUMN lastContentHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversation_watermark ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_delivery_ruleId_status ON delivery (ruleId, status)")
            }
        }
    }
}
