package com.xifei.cycle.domain.impl

import com.xifei.cycle.domain.CycleCalculator
import com.xifei.cycle.domain.CycleRules
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.CyclePhase
import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.PredictionNote
// kotlinx-datetime 0.6.2 里 daysUntil 是顶层扩展函数（不是 LocalDate 的成员），必须显式导入。
// toEpochDays()/fromEpochDays() 分别是成员与伴生函数，无需导入。
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * 周期预测的默认实现：纯 Kotlin、无 Android 依赖、不读系统时钟，
 * 因此同样的 (records, today, rules) 必定得到同样的结果，可被单元测试完全守护。
 *
 * 严格实现 [CycleCalculator] KDoc 中列出的 10 条契约，逐条对应关系见各段注释。
 *
 * 健壮性约定（契约 1 的延伸）：入参乱序、重复、区间重叠、空表都不会抛异常。
 * 异常记录（endDate < startDate 之类）在这里不做校验拦截 —— 校验属于
 * [RecordValidator]，本类只保证「不崩、不编造」。具体策略：
 * - 起点相同的重复记录：间隔为 0，落在合理区间外，被契约 2 过滤，不参与平均；
 * - 负持续天数：只影响平均经期长度这一展示值，不会让日期计算崩溃。
 */
class DefaultCycleCalculator(
    private val rules: CycleRules = CycleRules.Default,
) : CycleCalculator {

    override fun calculate(records: List<CycleRecord>, today: LocalDate): CyclePrediction {
        // 契约 1：先按 startDate 升序。Kotlin 的 sortedBy 是稳定排序，
        // 因此完全相同的起点也会得到确定顺序（不抛异常）。
        val ordered = records.filter { it.startDate <= today }.sortedBy { it.startDate }

        val notes = mutableListOf<PredictionNote>()

        // 契约 4：平均经期长度按「全部记录」计算（不因间隔异常而剔除）。
        // 无记录时为 null，并标记使用了默认经期长度，提醒界面不要把它当成用户数据。
        val averagePeriodLengthDays = averageHalfUp(ordered.map { it.durationDays })
        if (ordered.isEmpty()) {
            notes += PredictionNote.DEFAULT_PERIOD_LENGTH_USED
        }

        // 契约 2：相邻记录起点间隔，只保留合理区间内的样本，异常间隔静默剔除（不报错）。
        val intervals = ordered
            .zipWithNext { earlier, later -> earlier.startDate.daysUntil(later.startDate) }
            .filter { it in rules.minPlausibleCycleDays..rules.maxPlausibleCycleDays }

        // 契约 3：无保留间隔时为 null。
        val averageCycleLengthDays = averageHalfUp(intervals)

        // completedCycles 的语义见 CyclePrediction KDoc：实际参与平均值计算的间隔数。
        val completedCycles = intervals.size

        // 实际用于日期推算的经期长度：优先用历史平均，缺失时才退到规则默认值。
        // 该默认值只在「有记录但无平均」这种理论不可达的分支里被用到，
        // 绝不会被用来在数据不足时编造日期（契约 5）。
        val periodLength = averagePeriodLengthDays ?: rules.defaultPeriodLengthDays
        val latestStart = ordered.lastOrNull()?.startDate

        // 契约 9：阶段分「观察到的事实」与「推断」两类能力。
        // 这里只传「样本是否足够做推断」这一个开关，而不是把 confidence 传进去 ——
        // 此刻 confidence 还没算出来，先算它再喂给 resolvePhase 会形成伪依赖
        // （confidence 本身又依赖统计量），等于把两个结论互相绑定。
        //
        // 判据用「完整周期数」，它覆盖 confidence == INSUFFICIENT_DATA 的主因（样本不足）。
        // 剩下那条 `averageCycleLengthDays == null` 由 resolvePhase 内部守卫挡住，且两者由定义绑定：
        // averageCycleLengthDays == null ⟺ intervals.isEmpty() ⟺ completedCycles == 0
        // （averageHalfUp 空集合返回 null、非空必返回整数），与 CycleRules 取值无关。
        // 因此「开关 + 内部守卫」对**任意规则取值**都等价于 confidence == INSUFFICIENT_DATA，
        // 不是靠默认值凑出来的巧合 —— 改规则时不要绕过这两个判据。
        val allowPhaseInference = completedCycles >= rules.minCompletedCyclesForPrediction
        val (phase, cycleDay) = resolvePhase(
            ordered = ordered,
            today = today,
            averageCycleLengthDays = averageCycleLengthDays,
            periodLength = periodLength,
            allowPhaseInference = allowPhaseInference,
        )

        // 契约 5：完整周期数不足 → 不给任何**日期**，禁止用默认 28 天补日期。
        // 契约 3 规定 averageCycleLengthDays「无保留间隔时为 null」，因此这里原样保留已算出的值：
        // 它是统计量而非编造的日期。**是否展示由界面决定，本层不假设会展示**
        // （单样本的「平均值」在统计上没有意义，界面已裁定不展示，保留只是不让契约 3 失真）。
        // phase / cycleDay 直接用 resolvePhase 的结果（契约 9 已在那一层区分事实与推断），
        // 此处不再额外特判，避免两处规则各说一套。
        if (averageCycleLengthDays == null || latestStart == null ||
            completedCycles < rules.minCompletedCyclesForPrediction
        ) {
            notes += PredictionNote.NEED_MORE_RECORDS
            // 契约 10：任何结果都必须带 ESTIMATE_ONLY。
            notes += PredictionNote.ESTIMATE_ONLY
            return CyclePrediction(
                nextPeriodStart = null,
                nextPeriodEnd = null,
                ovulationDate = null,
                fertileWindowStart = null,
                fertileWindowEnd = null,
                averageCycleLengthDays = averageCycleLengthDays,
                averagePeriodLengthDays = averagePeriodLengthDays,
                completedCycles = completedCycles,
                confidence = ConfidenceLevel.INSUFFICIENT_DATA,
                phaseOnReferenceDate = phase,
                cycleDayOnReferenceDate = cycleDay,
                notes = notes.distinct(),
            )
        }

        // 契约 6：以最近一条记录的 startDate 为基准推算。
        val nextPeriodStart = latestStart.plusDays(averageCycleLengthDays)
        val nextPeriodEnd = nextPeriodStart.plusDays(periodLength - 1)
        val ovulationDate = nextPeriodStart.plusDays(-rules.lutealPhaseDays)
        val fertileWindowStart = ovulationDate.plusDays(-rules.fertileWindowDaysBeforeOvulation)
        val fertileWindowEnd = ovulationDate.plusDays(rules.fertileWindowDaysAfterOvulation)

        // 契约 8：先按样本量定档，再按波动与过期逐级下调。
        var confidence = when {
            completedCycles >= rules.highConfidenceMinCycles -> ConfidenceLevel.HIGH
            completedCycles >= rules.mediumConfidenceMinCycles -> ConfidenceLevel.MEDIUM
            else -> ConfidenceLevel.LOW
        }

        // 此处 intervals 一定非空（averageCycleLengthDays != null 的前提），
        // 仍使用 maxOrNull/minOrNull 以免规则被改小后出现空集合异常。
        val spread = (intervals.maxOrNull() ?: 0) - (intervals.minOrNull() ?: 0)
        if (spread > rules.regularSpreadToleranceDays) {
            notes += PredictionNote.IRREGULAR_CYCLE
            confidence = confidence.downgrade()
        }

        // 契约 7：预计开始日 + 宽限 早于今天 → 提示已过期，日期保留供界面显示「已过 N 天」。
        val overdueBy = nextPeriodStart.plusDays(rules.overdueGraceDays).daysUntil(today)
        if (overdueBy > 0) {
            notes += PredictionNote.PREDICTION_DATE_PASSED
            confidence = confidence.downgrade()
        }

        notes += PredictionNote.ESTIMATE_ONLY

        return CyclePrediction(
            nextPeriodStart = nextPeriodStart,
            nextPeriodEnd = nextPeriodEnd,
            ovulationDate = ovulationDate,
            fertileWindowStart = fertileWindowStart,
            fertileWindowEnd = fertileWindowEnd,
            averageCycleLengthDays = averageCycleLengthDays,
            averagePeriodLengthDays = averagePeriodLengthDays,
            completedCycles = completedCycles,
            confidence = confidence,
            phaseOnReferenceDate = phase,
            cycleDayOnReferenceDate = cycleDay,
            notes = notes.distinct(),
        )
    }

    /**
     * 契约 9：判定「今天」所处的阶段与周期天数，并严格区分**观察到的事实**与**推断**。
     *
     * - 今天落在某条记录区间内（闭区间）→ MENSTRUAL，周期天数从该记录起点算起。
     *   这是**观察事实**，与样本量无关，[allowPhaseInference] 为 false 时也照常返回；
     *   若多条记录重叠覆盖今天，取起点最晚（即最近）的那条，保证结果确定。
     * - 否则若 [allowPhaseInference] 为 false（完整周期数不足 = confidence 会是 INSUFFICIENT_DATA）
     *   → 返回 (null, null)。理由是「黄体期」「周期第 30 天」都依赖「平均周期」这个推断量，
     *   用单样本推出来的阶段会与界面上「记录不足，暂不预测」自相矛盾，
     *   等于用确定语气包装不确定结论。
     * - 否则从最近一条记录起点推算；今天早于最近记录（理论上不允许出现）
     *   或缺少平均周期长度（无法得知周期边界）时返回 (null, null)，不猜测。
     */
    private fun resolvePhase(
        ordered: List<CycleRecord>,
        today: LocalDate,
        averageCycleLengthDays: Int?,
        periodLength: Int,
        allowPhaseInference: Boolean,
    ): Pair<CyclePhase?, Int?> {
        val containing = ordered.lastOrNull { record ->
            today >= record.startDate && today <= record.endDate
        }
        if (containing != null) {
            return CyclePhase.MENSTRUAL to (containing.startDate.daysUntil(today) + 1)
        }

        // 未落在任何已记录区间内 → 只能靠推断；样本不足时不给结论（契约 9）。
        if (!allowPhaseInference) return null to null

        val latestStart = ordered.lastOrNull()?.startDate ?: return null to null
        if (averageCycleLengthDays == null) return null to null
        // 理论上不允许出现（今天早于最近一条记录），按契约返回 null 而不是负的周期天数。
        if (today < latestStart) return null to null

        val cycleDay = latestStart.daysUntil(today) + 1
        val ovulationStartCycleDay = averageCycleLengthDays - rules.lutealPhaseDays
        val ovulationEndCycleDay = ovulationStartCycleDay + rules.fertileWindowDaysAfterOvulation

        val phase = when {
            cycleDay <= periodLength -> CyclePhase.MENSTRUAL
            cycleDay < ovulationStartCycleDay -> CyclePhase.FOLLICULAR
            cycleDay <= ovulationEndCycleDay -> CyclePhase.OVULATION
            else -> CyclePhase.LUTEAL
        }
        return phase to cycleDay
    }

    /**
     * 四舍五入（half-up）平均值；样本为空返回 null。
     *
     * 用整数运算而非 Double，避免 0.5 边界上的浮点误差导致测试结果不稳定。
     * 样本恒为非负值（正常数据下），所以 `(sum + count / 2) / count` 就是 half-up。
     */
    private fun averageHalfUp(values: List<Int>): Int? {
        if (values.isEmpty()) return null
        val sum = values.sumOf { it.toLong() }
        return ((sum + values.size / 2) / values.size).toInt()
    }

    /** 置信度下调一级，但不下调低于 LOW（INSUFFICIENT_DATA 分支已提前返回，这里不会遇到）。 */
    private fun ConfidenceLevel.downgrade(): ConfidenceLevel = when (this) {
        ConfidenceLevel.HIGH -> ConfidenceLevel.MEDIUM
        ConfidenceLevel.MEDIUM -> ConfidenceLevel.LOW
        ConfidenceLevel.LOW -> ConfidenceLevel.LOW
        ConfidenceLevel.INSUFFICIENT_DATA -> ConfidenceLevel.INSUFFICIENT_DATA
    }

    /**
     * 日期加减只走 LocalDate 的 epoch day 运算：与 plus(DatePeriod) 等价，
     * 但不涉及时区/DST，也不会因为月末加减月份而出现歧义（这里只做整天数平移）。
     */
    private fun LocalDate.plusDays(days: Int): LocalDate =
        LocalDate.fromEpochDays(this.toEpochDays() + days)
}
