package com.xifei.cycle.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import kotlinx.datetime.LocalDate

/**
 * 每日记录的持久化形态。表 `daily_logs`。
 *
 * ## 为什么主键是日期而不是自增 id
 * 「一天最多一条」是业务上的硬约束。用自增 id 做主键，约束就只能靠应用层
 * 「先查再插」维持，多一个写入口就会漏；把日期本身做成主键，数据库层面直接
 * 保证唯一，`@Upsert` 的语义也自然变成「覆盖那一天」。
 *
 * 另外 [logDateEpochDay] 是 `INTEGER PRIMARY KEY`（SQLite 的 rowid 别名）：
 * - 按日期区间查询是主键区间扫描，不需要二级索引；
 * - 排序即主键顺序，`ORDER BY log_date_epoch_day ASC` 与业务排序一致。
 *
 * ## 为什么枚举存 name 而不是序号
 * 存序号（ordinal）会在枚举被插入/重排时把历史数据整体解释成另一个等级 ——
 * 那是**静默的数据损坏**。存 `name` 至少是可读的，且解析失败时能降级为 null（见下）。
 *
 * ## 已知取舍
 * 枚举名被重命名（例如 `LIGHT` 改成 `SPARSE`）会让旧值解析成 null，表现为「那天这一项
 * 变成了未记录」。这是有意的降级：宁可少一项，也不要抛异常让整个页面打不开。
 * 真要重命名，必须写数据迁移把旧 name 更新成新 name，而不是改枚举。
 *
 * 本类型只在 data 层可见，绝不上浮到领域或 UI，映射函数就写在本文件下方。
 */
@Entity(tableName = "daily_logs")
data class DailyLogEntity(
    /**
     * 日期（epoch day，自 1970-01-01 起的天数），主键。
     * 用整数而不是字符串/毫秒时间戳的理由与 [CycleRecordEntity] 完全相同：
     * 领域层只有「日期」没有「时刻」，毫秒时间戳会引入时区与 DST 歧义。
     */
    @PrimaryKey
    @ColumnInfo(name = "log_date_epoch_day")
    val logDateEpochDay: Long,

    /** 经量等级（[FlowLevel.name]）；`null` = 未记录。 */
    @ColumnInfo(name = "flow")
    val flow: String? = null,

    /** 疼痛等级（[PainLevel.name]）；`null` = 未记录。 */
    @ColumnInfo(name = "pain")
    val pain: String? = null,

    /** 情绪等级（[MoodLevel.name]）；`null` = 未记录。 */
    @ColumnInfo(name = "mood")
    val mood: String? = null,

    /** 睡眠分钟数；`null` = 未记录。 */
    @ColumnInfo(name = "sleep_minutes")
    val sleepMinutes: Int? = null,

    /** 备注原文（**不**在存储层 trim，保留用户输入）；`null` = 未写。 */
    @ColumnInfo(name = "note")
    val note: String? = null,

    /** 最后写入时刻（epoch 毫秒），由仓库在写盘时赋值。NOT NULL：0 表示「从未写过」的占位。 */
    @ColumnInfo(name = "updated_at_epoch_millis")
    val updatedAtEpochMillis: Long = 0L,
)

/** 持久化 → 领域。枚举解析是容错的，未知值降级为 `null`。 */
fun DailyLogEntity.toDomain(): DailyLog = DailyLog(
    date = epochDayToLocalDate(logDateEpochDay),
    flow = enumOrNull<FlowLevel>(flow),
    pain = enumOrNull<PainLevel>(pain),
    mood = enumOrNull<MoodLevel>(mood),
    sleepMinutes = sleepMinutes,
    note = note,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

/** 领域 → 持久化。日期是主键，不存在「id 为 0 交给 Room 分配」的分支。 */
fun DailyLog.toEntity(): DailyLogEntity = DailyLogEntity(
    logDateEpochDay = date.toEpochDays().toLong(),
    flow = flow?.name,
    pain = pain?.name,
    mood = mood?.name,
    sleepMinutes = sleepMinutes,
    note = note,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

/**
 * 枚举名 → 枚举值，**永远不抛异常**：`null` / 空白 / 未知名字都返回 `null`。
 *
 * 为什么必须容错：库里可能存着**旧版本写入的**枚举名。如果某次发版删掉或重命名了
 * 一个枚举项（例如把 `MEDIUM` 拆成 `MEDIUM_LIGHT`/`MEDIUM_HEAVY`），那么用
 * `enumValueOf` 解析旧数据会抛 `IllegalArgumentException`，而这里的调用链在 Room 的
 * 查询回调里 —— 异常会沿着 Flow 冒到界面，让**整个列表/整页打不开**，用户还会以为
 * 数据丢了。一条历史记录的某个字段不可解释，最坏结果是那一项显示为「未记录」，
 * 绝不应该是崩溃。
 *
 * 用 `firstOrNull` 线性匹配而不是 `enumValueOf` + try/catch：枚举项个位数，
 * 这点开销远小于用异常做控制流的成本，而且不存在「异常被上层 catch 掉却没处理」的风险。
 */
private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? {
    if (name.isNullOrBlank()) return null
    return enumValues<T>().firstOrNull { it.name == name }
}

/**
 * epoch day → LocalDate 的唯一转换点。
 * 单独成函数是为了：一旦 kotlinx-datetime 调整了 epoch day 的位宽，
 * 只需改这一行，映射其余部分不受影响（与 `CycleRecordEntity` 保持一致）。
 */
private fun epochDayToLocalDate(epochDay: Long): LocalDate =
    LocalDate.fromEpochDays(epochDay.toInt())
