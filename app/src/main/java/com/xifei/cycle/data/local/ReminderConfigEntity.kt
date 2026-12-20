package com.xifei.cycle.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.xifei.cycle.domain.model.ReminderConfig
import com.xifei.cycle.domain.model.ReminderType

/**
 * 提醒配置的持久化形态。表 `reminder_config`（v3 新增）。
 *
 * ## 为什么主键是 `type` 而不是自增 id
 * 「每种提醒类型最多一条配置」是业务上的硬约束（见 `ReminderRepository` 的不变量 1）。
 * 用自增 id 做主键，约束就只能靠应用层「先查再插」维持，多一个写入口就会漏；
 * 把类型本身做成主键，数据库层面直接保证唯一，`@Upsert` 的语义也自然变成
 * 「覆盖这一类型的配置」。
 *
 * ## 为什么类型存 name（TEXT）而不是 ordinal
 * 与 `DailyLogEntity` 存枚举 name 的理由完全相同：存序号会在枚举被插入/重排时
 * 把历史配置整体解释成另一个类型 —— 那是**静默的数据损坏**。解析失败时降级为
 * 「这一行不认识」（[toDomain] 返回 `null`），最坏结果是该类型回到「未配置」，
 * 而不是让应用打不开库。**重命名枚举项必须写数据迁移**，不能只改枚举。
 *
 * ## 为什么时间戳是 NOT NULL 且不带 SQL DEFAULT
 * 与 `daily_logs.updated_at_epoch_millis` 一致：实体没有声明
 * `@ColumnInfo(defaultValue = ...)`，所以建表语句里**不能**出现 DEFAULT 子句，
 * 否则 Room 的 schema 校验会因为 `dflt_value` 非空而失败（应用打不开库）。
 * 「从未写过」由仓库写入的 `0L` 表达，不靠 SQL 默认值。
 *
 * 本类型只在 data 层可见，绝不上浮到领域或 UI，映射函数就写在本文件下方。
 */
@Entity(tableName = "reminder_config")
data class ReminderConfigEntity(
    /** 提醒类型（[ReminderType.name]），主键。TEXT 主键必须显式 NOT NULL（见 MIGRATION_2_3）。 */
    @PrimaryKey
    @ColumnInfo(name = "type")
    val type: String,

    /** 是否启用。Room 会把 Boolean 映射为 INTEGER（0/1）。 */
    @ColumnInfo(name = "enabled")
    val enabled: Boolean,

    /** 提前天数（0..7，校验在仓库层）。 */
    @ColumnInfo(name = "advance_days")
    val advanceDays: Int,

    /** 提醒小时（0..23，本地时区）。 */
    @ColumnInfo(name = "hour")
    val hour: Int,

    /** 提醒分钟（0..59）。 */
    @ColumnInfo(name = "minute")
    val minute: Int,

    /** 最后写入时刻（epoch 毫秒），由仓库在写盘时赋值。0 表示「从未写过」的占位。 */
    @ColumnInfo(name = "updated_at_epoch_millis")
    val updatedAtEpochMillis: Long = 0L,
)

/**
 * 持久化 → 领域。**未知的 `type` 名字返回 `null`**，由调用方当作「这一类型未配置」。
 *
 * 为什么不在解析失败时抛异常：这一行唯一的用途就是「配置提醒」，
 * 一条无法解释的旧配置最多让提醒回到未设置状态，而抛异常会沿着 Room 的查询回调
 * 冒到界面，让整个设置页打不开 —— 代价远大于收益（与 `DailyLogEntity` 同一取舍）。
 */
fun ReminderConfigEntity.toDomain(): ReminderConfig? {
    val reminderType = ReminderType.entries.firstOrNull { it.name == type } ?: return null
    return ReminderConfig(
        type = reminderType,
        enabled = enabled,
        advanceDays = advanceDays,
        hour = hour,
        minute = minute,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )
}

/** 领域 → 持久化。类型存 name，与 [toDomain] 的解析规则严格对称。 */
fun ReminderConfig.toEntity(): ReminderConfigEntity = ReminderConfigEntity(
    type = type.name,
    enabled = enabled,
    advanceDays = advanceDays,
    hour = hour,
    minute = minute,
    updatedAtEpochMillis = updatedAtEpochMillis,
)
