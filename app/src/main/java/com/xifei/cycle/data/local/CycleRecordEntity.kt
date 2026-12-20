package com.xifei.cycle.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.xifei.cycle.domain.model.CycleRecord
import kotlinx.datetime.LocalDate

/**
 * 经期记录的持久化形态。
 *
 * 为什么用 epoch day（自 1970-01-01 起的天数）而不是字符串/时间戳：
 * - 领域层只有「日期」，没有「时刻」，用毫秒时间戳会引入时区与 DST 歧义
 *   （同一个日期在不同时区可能落到前一天）；
 * - epoch day 是整数，可直接比较大小与区间，SQL 排序即业务排序，索引高效；
 * - 转换完全可逆，不丢信息。
 *
 * 本类型只在 data 层可见，绝不上浮到领域或 UI，映射函数就写在本文件下方。
 */
@Entity(tableName = "cycle_records")
data class CycleRecordEntity(
    /** 自增主键；0 表示尚未落库（与 [CycleRecord.NO_ID] 语义一致）。 */
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    /** 起始日（含），epoch day。 */
    @ColumnInfo(name = "start_epoch_day")
    val startEpochDay: Long,

    /** 结束日（含），epoch day。 */
    @ColumnInfo(name = "end_epoch_day")
    val endEpochDay: Long,
)

/** 持久化 → 领域。 */
fun CycleRecordEntity.toDomain(): CycleRecord = CycleRecord(
    id = id,
    startDate = epochDayToLocalDate(startEpochDay),
    endDate = epochDayToLocalDate(endEpochDay),
)

/** 领域 → 持久化。id 为 0 时交给 Room 自增分配。 */
fun CycleRecord.toEntity(): CycleRecordEntity = CycleRecordEntity(
    id = id,
    startEpochDay = startDate.toEpochDays().toLong(),
    endEpochDay = endDate.toEpochDays().toLong(),
)

/**
 * epoch day → LocalDate 的唯一转换点。
 * 单独成函数是为了：一旦 kotlinx-datetime 调整了 epoch day 的位宽，
 * 只需改这一行，映射其余部分不受影响。
 */
private fun epochDayToLocalDate(epochDay: Long): LocalDate =
    LocalDate.fromEpochDays(epochDay.toInt())
