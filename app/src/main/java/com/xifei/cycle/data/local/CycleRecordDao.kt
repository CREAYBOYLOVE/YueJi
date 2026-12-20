package com.xifei.cycle.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * 经期记录的数据库访问接口。只做「增删改查」，不含任何业务规则
 * （校验在 [com.xifei.cycle.domain.impl.RecordValidator]，由仓库层编排）。
 *
 * 排序约定：所有列表查询都以 start_epoch_day ASC, id ASC 输出。
 * 排序放在 SQL 里而不是内存里，是为了让界面拿到 Flow 即可直接渲染，
 * 也避免同一个界面在不同数据量下出现不一致的顺序（id 兜底让相同日期也稳定）。
 */
@Dao
interface CycleRecordDao {

    /** 观察全部记录，升序；表内容变化时 Room 自动重新发出。 */
    @Query("SELECT * FROM cycle_records ORDER BY start_epoch_day ASC, id ASC")
    fun observeAll(): Flow<List<CycleRecordEntity>>

    /** 一次性读取全部记录，升序。 */
    @Query("SELECT * FROM cycle_records ORDER BY start_epoch_day ASC, id ASC")
    suspend fun getAll(): List<CycleRecordEntity>

    /** 按 id 读取单条；不存在返回 null。 */
    @Query("SELECT * FROM cycle_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CycleRecordEntity?

    /** 插入并返回新分配的 id（自增失败会抛异常，不会静默返回 0）。 */
    @Insert
    suspend fun insert(entity: CycleRecordEntity): Long

    /** 按主键更新，返回受影响行数（0 表示记录不存在）。 */
    @Update
    suspend fun update(entity: CycleRecordEntity): Int

    /** 按 id 删除，返回受影响行数（0 表示记录不存在，视为无操作成功）。 */
    @Query("DELETE FROM cycle_records WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    /** 行数。用于打开数据库后做一次真实查询自检（Room 默认惰性打开，不查询等于没验证）。 */
    @Query("SELECT COUNT(*) FROM cycle_records")
    suspend fun count(): Int

    /**
     * 清空本表。**唯一调用方是备份导入的 REPLACE 策略**，且必须在
     * [androidx.room.withTransaction] 的同一个事务中与另外两张表一起调用。
     * 普通业务删除请走 [deleteById]，不要在这里加按条件删除的口子。
     */
    @Query("DELETE FROM cycle_records")
    suspend fun deleteAll()
}
