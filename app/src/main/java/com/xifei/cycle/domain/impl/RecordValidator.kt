package com.xifei.cycle.domain.impl

import com.xifei.cycle.domain.CycleRules
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.ValidationError
import kotlinx.datetime.LocalDate

/**
 * 记录校验。纯 Kotlin，不读系统时钟，也不碰数据库 ——
 * 「今天」由调用方注入，便于测试固定日期。
 *
 * 输出是 [ValidationError] 列表，空列表表示可以写入。列表顺序固定
 * （END_BEFORE_START → 时长 → FUTURE_DATE → OVERLAPS_EXISTING），
 * 方便界面按稳定顺序展示，也方便测试断言。
 *
 * 设计取舍：
 * - 终点早于起点时只报 END_BEFORE_START，不再叠加时长错误 —— 时长是从两个端点
 *   算出来的派生量，此时「太短」只是前一个错误的重复噪音。
 * - 区间比较一律按端点规范化（min..max）后再判断重叠，这样即便历史脏数据里
 *   存在 endDate < startDate 的记录，重叠判断也不会漏判或误判。
 * - 与自身 id 相同的记录不参与重叠判断，否则「编辑一条记录但不改日期」会被自己拦住。
 */
class RecordValidator(
    private val rules: CycleRules = CycleRules.Default,
) {

    fun validate(
        candidate: CycleRecord,
        existing: List<CycleRecord>,
        today: LocalDate,
    ): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()

        val endBeforeStart = candidate.endDate < candidate.startDate
        if (endBeforeStart) {
            errors += ValidationError.END_BEFORE_START
        } else {
            val duration = candidate.durationDays
            when {
                // 注意可达性：end>=start 时 durationDays >= 1，而默认 minRecordedPeriodDays = 1，
                // 所以**默认配置下这个分支永远不命中**（0 天只会是 end<start，已在上面走 END_BEFORE_START）。
                // 保留它是因为下限可由 CycleRules 调高（例如产品改为「经期至少 2 天」），
                // 那样分支立刻生效；把它删掉等于把「可配置的下限」变成「写死无下限」。
                duration < rules.minRecordedPeriodDays -> errors += ValidationError.PERIOD_TOO_SHORT
                duration > rules.maxRecordedPeriodDays -> errors += ValidationError.PERIOD_TOO_LONG
            }
        }

        // 允许记录的最大未来日期：today + maxFutureDaysAllowed（默认 30，即允许预先登记未来 30 天内的经期）。
        // 起止日任一越界都算，避免用户只改一端绕过限制。
        val latestAllowed = today.plusDays(rules.maxFutureDaysAllowed)
        if (candidate.startDate > latestAllowed || candidate.endDate > latestAllowed) {
            errors += ValidationError.FUTURE_DATE
        }

        if (overlapsExisting(candidate, existing)) {
            errors += ValidationError.OVERLAPS_EXISTING
        }

        return errors.distinct()
    }

    /** 闭区间相交判断：两条记录共享任意一天（含端点）即为重叠。 */
    private fun overlapsExisting(candidate: CycleRecord, existing: List<CycleRecord>): Boolean {
        val (candidateFrom, candidateTo) = candidate.normalized()
        return existing.any { other ->
            if (other.id == candidate.id) return@any false
            val (otherFrom, otherTo) = other.normalized()
            candidateFrom <= otherTo && otherFrom <= candidateTo
        }
    }

    /** 端点规范化，返回 (较早日, 较晚日)，使 endDate < startDate 的脏数据也能参与区间判断。 */
    private fun CycleRecord.normalized(): Pair<LocalDate, LocalDate> =
        if (endDate < startDate) endDate to startDate else startDate to endDate

    private fun LocalDate.plusDays(days: Int): LocalDate =
        LocalDate.fromEpochDays(this.toEpochDays() + days)
}
