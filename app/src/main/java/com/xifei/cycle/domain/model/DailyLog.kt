package com.xifei.cycle.domain.model

import kotlinx.datetime.LocalDate

/**
 * 某一天的身体/情绪状态记录。
 *
 * ## 最重要的约定：`null` 不是「正常」
 * 除 [date] 外所有字段都可空，且 `null` 的语义统一是
 * **「用户没有记录这一项」**，而不是「这一项是正常/没有」：
 * - `flow = null` 表示当天没记经量（可能是没来，也可能是懒得记），
 *   **不能**推断为「无出血」；
 * - `pain = null` 表示没记疼痛，**不能**当成不痛；用户明确选了「不痛」时是 [PainLevel.NONE]；
 * - `mood = null` 同理，不代表情绪平稳；
 * - `sleepMinutes = null` 表示没记睡眠，**不参与**平均睡眠的分母。
 *
 * 统计口径因此必须坚持「null 项不进分母」，否则会把「没记」误算成「没有」，
 * 让趋势图看起来比真实情况更「健康」——这是错误信息，不是容错。
 *
 * ## 身份
 * 一条记录的唯一标识就是 [date]（一天最多一条），**没有自增 id**。
 * 保存动作是「按日期整行覆盖」（见 `DailyLogRepository.save`），不存在追加语义。
 *
 * 本类型不含任何 Android / Room 类型，可直接在 JVM 单元测试里构造。
 */
data class DailyLog(
    /** 记录所属日期。闭区间语义，无时区歧义（不存时刻）。 */
    val date: LocalDate,

    /** 经量；`null` = 未记录该项。 */
    val flow: FlowLevel? = null,

    /** 疼痛；`null` = 未记录该项（[PainLevel.NONE] 才是「记录了不痛」）。 */
    val pain: PainLevel? = null,

    /** 情绪；`null` = 未记录该项。 */
    val mood: MoodLevel? = null,

    /** 睡眠时长（分钟）；`null` = 未记录。合法区间与校验见 `DailyLogRules`。 */
    val sleepMinutes: Int? = null,

    /** 备注；`null` = 未写。是否「空白算空」由校验层决定，本类型不做 trim（不静默改用户输入）。 */
    val note: String? = null,

    /** 最后写入时刻（epoch 毫秒）。由仓库在写盘时统一赋值，调用方传入的值会被覆盖。 */
    val updatedAtEpochMillis: Long = 0L,
)
