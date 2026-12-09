package com.yh.schedule.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "custom_events",
    indices = [Index(value = ["syncId"], unique = true)],
)
data class CustomEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 云同步稳定 id（32 位 hex）；v3 以前的历史数据迁移时自动补 */
    val syncId: String = "",
    val title: String,
    /** 开始日期 ISO yyyy-MM-dd */
    val date: String,
    /** 结束日期 ISO yyyy-MM-dd（支持跨天） */
    val endDate: String = "",
    /** 开始时间 HH:mm */
    val startTime: String = "08:00",
    /** 结束时间 HH:mm */
    val endTime: String = "09:00",
    /** 用户填写的备注 / 描述 */
    val note: String = "",
    /** SCHEDULE / DEADLINE */
    val type: String = "SCHEDULE",
    /** 自动生成的时间描述，如「第8周 周三 08:00」 */
    val remark: String = "",
    /** 最后修改时间（毫秒），用于保留 30 天删除墓碑 */
    val updatedAt: Long = 0,
    /** 软删除墓碑：UI 过滤掉，同步时上传，避免别处复活 */
    val deleted: Boolean = false,
    /** 本地有未推送修改 */
    val dirty: Boolean = true,
)

@Entity(tableName = "exam_records")
data class ExamRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val course: String,
    val examDate: String,
    val timeRange: String,
    val room: String,
)

@Dao
interface CustomEventDao {
    @Query("SELECT * FROM custom_events WHERE deleted = 0 ORDER BY date ASC")
    fun all(): Flow<List<CustomEventEntity>>

    @Query(
        "SELECT * FROM custom_events WHERE deleted = 0 AND date BETWEEN :from AND :to " +
            "ORDER BY date ASC",
    )
    fun range(from: String, to: String): Flow<List<CustomEventEntity>>

    @Query("SELECT * FROM custom_events WHERE id = :id")
    suspend fun byId(id: Long): CustomEventEntity?

    /** 同步用：未删除 + 30 天内的删除墓碑 */
    @Query(
        "SELECT * FROM custom_events WHERE deleted = 0 OR updatedAt >= :cutoff " +
            "ORDER BY date ASC",
    )
    suspend fun syncRows(cutoff: Long): List<CustomEventEntity>

    @Insert
    suspend fun insert(e: CustomEventEntity): Long

    @Update
    suspend fun update(e: CustomEventEntity)

    @Delete
    suspend fun delete(e: CustomEventEntity)

    /** 软删除：留墓碑给云同步，避免别的设备把这条又推回来 */
    @Query("UPDATE custom_events SET deleted = 1, dirty = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: Long, now: Long)

    @Query("DELETE FROM custom_events")
    suspend fun clearAll()

    @Insert
    suspend fun insertAll(list: List<CustomEventEntity>)
}

@Dao
interface ExamRecordDao {
    @Query("SELECT * FROM exam_records ORDER BY examDate ASC")
    suspend fun all(): List<ExamRecordEntity>

    @Insert
    suspend fun insertAll(list: List<ExamRecordEntity>)

    @Query("DELETE FROM exam_records")
    suspend fun clear()
}

@Database(
    entities = [CustomEventEntity::class, ExamRecordEntity::class],
    version = 4,
    exportSchema = false,
)
abstract class AppDb : RoomDatabase() {
    abstract fun customEventDao(): CustomEventDao
    abstract fun examRecordDao(): ExamRecordDao

    companion object {
        @Volatile private var inst: AppDb? = null

        /** v2 → v3：日程表新增 endDate / type / remark，保留已有数据 */
        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE custom_events ADD COLUMN endDate TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE custom_events ADD COLUMN type TEXT NOT NULL DEFAULT 'SCHEDULE'")
                db.execSQL("ALTER TABLE custom_events ADD COLUMN remark TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v3 → v4：日程接入云同步，补 syncId / updatedAt / deleted / dirty，历史数据不丢 */
        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE custom_events ADD COLUMN syncId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE custom_events ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE custom_events ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE custom_events ADD COLUMN dirty INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    "UPDATE custom_events SET syncId = lower(hex(randomblob(16))) " +
                        "WHERE syncId = ''"
                )
                db.execSQL(
                    "UPDATE custom_events SET updatedAt = CAST(strftime('%s','now') AS INTEGER) * 1000 " +
                        "WHERE updatedAt = 0"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_custom_events_syncId " +
                        "ON custom_events(syncId)"
                )
            }
        }

        fun get(context: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(context, AppDb::class.java, "yh_schedule.db")
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                // 只允许 v1 重建（v1 的表结构已无从考证）。
                // 不能把 2 也列进来：MIGRATION_2_3 的起始版本就是 2，
                // Room 会直接抛 IllegalArgumentException "Inconsistency detected"，
                // 而且是在 build() 里抛，等于一启动就崩。
                // v3 之后新增字段必须写 Migration：否则宁可构建期/测试期暴露，
                // 也不要静默清空用户的日程。
                .fallbackToDestructiveMigrationFrom(1)
                .build()
                .also { inst = it }
        }
    }
}
