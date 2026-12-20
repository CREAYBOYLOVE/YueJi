package com.xifei.cycle.domain.impl

import com.xifei.cycle.domain.DailyLogRules
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.DailyLogValidationError
import kotlinx.datetime.LocalDate

/**
 * 每日记录校验。纯 Kotlin，不读系统时钟，也不碰数据库 ——
 * 「今天」由调用方注入，便于测试固定日期（与 [RecordValidator] 同一约定）。
 *
 * 输出是 [DailyLogValidationError] 列表，空列表表示可以写入。顺序固定
 * （FUTURE_DATE → NOTE_TOO_LONG → SLEEP_OUT_OF_RANGE → EMPTY_ENTRY），
 * 便于界面按稳定顺序逐条展示，也便于测试断言。
 *
 * ## 为什么这些检查互不排斥、全部返回
 * 界面把每条错误都映射成独立文案逐条显示（不做合并/取第一条），所以这里**不做
 * 「报一个就返回」的短路**：一次告诉用户全部问题，比让他改一条再点一次保存要好。
 * 唯一的去重是末尾的 `distinct()`，防止将来新增分支时同一枚举被加两次。
 *
 * ## 空记录（EMPTY_ENTRY）的判定
 * 「经量/疼痛/情绪/睡眠/备注全部为空」才算空，其中**备注只有空白字符也算空**
 * （用户敲了空格再保存，等价于什么都没写）。注意这条与
 * 「用户明确选了 [com.xifei.cycle.domain.model.PainLevel.NONE]」不同：选了 NONE 是
 * 一次有效记录，不会触发 EMPTY_ENTRY。
 *
 * ## 阈值来源
 * 全部读 [DailyLogRules] 的常量，与 UI 共用同一个事实源（字数计数器、睡眠越界提示
 * 都用同一份数），不在本类里写任何字面量。本类因此没有可注入的规则参数：
 * 那四个边界是产品硬约束，不需要按测试场景变形；真要调整就改 [DailyLogRules]，
 * 并同步更新校验器与单元测试的边界用例。
 */
class DefaultDailyLogValidator {

    fun validate(candidate: DailyLog, today: LocalDate): List<DailyLogValidationError> {
        val errors = mutableListOf<DailyLogValidationError>()

        // 允许的最大日期 = today + maxFutureDaysAllowed。默认 0，即「今天合法、明天非法」；
        // 用 > 而不是 >=，是为了让默认配置下 today 本身通过。
        val latestAllowed = today.plusDays(DailyLogRules.maxFutureDaysAllowed)
        if (candidate.date > latestAllowed) {
            errors += DailyLogValidationError.FUTURE_DATE
        }

        // 备注长度按 trim 后计算：前后空白是用户手滑，不该把一个 500 字上限卡在 498 字上。
        // 但存储层**不** trim（不静默改用户输入），所以这里只用于判断，不回写。
        val trimmedNote = candidate.note?.trim()
        if (trimmedNote != null && trimmedNote.length > DailyLogRules.maxNoteLength) {
            errors += DailyLogValidationError.NOTE_TOO_LONG
        }

        // 睡眠：null 表示「没记」，不是 0，也不是越界，直接跳过。
        candidate.sleepMinutes?.let { minutes ->
            if (minutes < DailyLogRules.minSleepMinutes || minutes > DailyLogRules.maxSleepMinutes) {
                errors += DailyLogValidationError.SLEEP_OUT_OF_RANGE
            }
        }

        if (candidate.isBlankEntry()) {
            errors += DailyLogValidationError.EMPTY_ENTRY
        }

        return errors.distinct()
    }

    /** 五个内容字段全空（备注按空白算空）。[DailyLog.date] 是主键，不参与判断。 */
    private fun DailyLog.isBlankEntry(): Boolean =
        flow == null &&
            pain == null &&
            mood == null &&
            sleepMinutes == null &&
            note.isNullOrBlank()

    private fun LocalDate.plusDays(days: Int): LocalDate =
        LocalDate.fromEpochDays(this.toEpochDays() + days)
}
