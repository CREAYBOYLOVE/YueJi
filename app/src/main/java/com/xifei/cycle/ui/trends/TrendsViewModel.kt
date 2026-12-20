package com.xifei.cycle.ui.trends

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.R
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.impl.TrendCalculator
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.TrendSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * 趋势页的统计范围。
 *
 * [days] 是**含今天在内**的日历天数：近 7 天 = 今天往前数 6 天到今天。
 * 范围只影响取数区间，不影响任何聚合规则——聚合一律交给
 * `TrendCalculator.calculate`，界面层不做第二次统计。
 */
enum class TrendRange(
    val days: Int,
    @StringRes val labelRes: Int,
) {
    LAST_7(days = 7, labelRes = R.string.trends_range_7),
    LAST_30(days = 30, labelRes = R.string.trends_range_30),
}

/** 趋势页状态。 */
sealed interface TrendsUiState {
    data object Loading : TrendsUiState

    /** 读取失败。界面必须给出可读说明，不能显示空图表。 */
    data object Failed : TrendsUiState

    data class Ready(
        val range: TrendRange,
        /** 区间起止（闭区间），用于在界面上把「近 N 天」落成具体日期。 */
        val from: LocalDate,
        val to: LocalDate,
        val summary: TrendSummary,
    ) : TrendsUiState {
        /**
         * 区间内一条记录都没有。
         *
         * 此时界面必须显示明确的空态，而不是「全部 0 天」的假分布。
         */
        val isEmpty: Boolean get() = summary.loggedDays == 0
    }
}

/**
 * 趋势页 ViewModel。
 *
 * `dailyLogs.observeBetween(from, to)` → `TrendCalculator.calculate(logs, from, to)`
 * → [TrendsUiState.Ready]（不可变快照）→ Compose 渲染。
 *
 * `today` 在 `flatMapLatest` 内部读取：切换范围、重试、或回前台检测到跨天
 * （[refreshToday] 递增 dayTrigger）都会重建订阅并取到新的日期，不常驻任何定时器。
 */
class TrendsViewModel(
    private val repository: DailyLogRepository,
    private val nowProvider: NowProvider,
) : ViewModel() {

    private val rangeFlow = MutableStateFlow(TrendRange.LAST_7)

    /**
     * 重试计数。
     *
     * 不能靠「把 rangeFlow 重新设为同一个值」来重试：MutableStateFlow 会丢弃相等的值，
     * 订阅不会重建，Failed 状态就会永远卡住。所以另开一个触发器参与 combine。
     */
    private val retryFlow = MutableStateFlow(0)

    /**
     * 跨天触发器。回前台检测到「今天」变化后递增，驱动 `flatMapLatest` 用新的日期
     * 重算区间——[nowProvider.today()] 在 `flatMapLatest` 内部读取，重订阅即取到新日期。
     */
    private val dayTrigger = MutableStateFlow(0)

    private var lastKnownDay: LocalDate = nowProvider.today()

    /** 当前选中的范围。界面在 Loading / Failed 期间也要能正确高亮选中项，所以单独暴露。 */
    val selectedRange: StateFlow<TrendRange> = rangeFlow.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<TrendsUiState> =
        combine(rangeFlow, retryFlow, dayTrigger) { range, _, _ -> range }
            .flatMapLatest { range ->
                val today = nowProvider.today()
                val from = today.plus(DatePeriod(days = -(range.days - 1)))
                repository.observeBetween(from, today)
                    .map<List<DailyLog>, TrendsUiState> { logs ->
                        TrendsUiState.Ready(
                            range = range,
                            from = from,
                            to = today,
                            // 位置参数而非命名参数：避免把 UI 层耦合到领域函数的形参名上。
                            summary = TrendCalculator.calculate(logs, from, today),
                        )
                    }
                    // catch 必须在 flatMapLatest 内部：异常只终止这一次内层订阅，
                    // 外层 rangeFlow/retryFlow/dayTrigger 组合仍存活，重试与跨天刷新才有效。
                    .catch { emit(TrendsUiState.Failed) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = TrendsUiState.Loading,
            )

    fun selectRange(range: TrendRange) {
        rangeFlow.value = range
    }

    /** 从 Failed 恢复：重新订阅仓库。 */
    fun retry() {
        retryFlow.value += 1
    }

    /**
     * 回前台时调用：系统日期跨天则递增 [dayTrigger]，让 `flatMapLatest` 用新的
     * `nowProvider.today()` 重算统计区间右端；未跨天则不重订阅。
     */
    fun refreshToday() {
        if (isDayChanged()) dayTrigger.value += 1
    }

    private fun isDayChanged(): Boolean {
        val today = nowProvider.today()
        return (today != lastKnownDay).also { lastKnownDay = today }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        fun factory(
            repository: DailyLogRepository,
            nowProvider: NowProvider,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { TrendsViewModel(repository, nowProvider) }
        }
    }
}
