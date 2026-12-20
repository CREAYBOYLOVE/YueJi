package com.xifei.cycle.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.domain.CycleCalculator
import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.CycleRules
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.model.ConfidenceLevel
import com.xifei.cycle.domain.model.CyclePrediction
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.DailyLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.LocalDate

/**
 * 首页状态。
 *
 * 三种状态都必须是「真实的」：Loading 只用于数据库首次发出的极短窗口，
 * Ready 一定带着数据库里真实存在的记录（可以为空列表，但不能是示例数据）。
 */
sealed interface HomeUiState {
    data object Loading : HomeUiState

    /** 读取数据库失败（例如文件损坏）。界面上必须给出可读错误，不能静默留白。 */
    data object Failed : HomeUiState

    data class Ready(
        val today: LocalDate,
        val prediction: CyclePrediction,
        /** 最近 3 条记录，按开始日期倒序（最新在前）。 */
        val recentRecords: List<CycleRecord>,
        val totalRecordCount: Int,
        /** 给出预测所需的最少完整周期数，用于向用户解释进度。 */
        val minCyclesForPrediction: Int,
        /** 今天的每日记录；null 表示今天还没记录（不是「记录为空」，而是真的没有这一行）。 */
        val todayLog: DailyLog? = null,
    ) : HomeUiState {
        /** 有具体预测日期的唯一判据：置信度不是 INSUFFICIENT_DATA 且日期非空。 */
        val hasPrediction: Boolean
            get() = prediction.confidence != ConfidenceLevel.INSUFFICIENT_DATA &&
                prediction.nextPeriodStart != null
    }
}

/**
 * 首页 ViewModel。
 *
 * 数据流是单向的：`repository.observeRecords()` + `dailyLogs.observeAll()`（Room 的真实数据）
 * → `CycleCalculator.calculate`（纯函数）
 * → [HomeUiState]（不可变快照）
 * → Compose 渲染。
 *
 * 界面层不做任何日期算术，也不补任何默认值：算法说什么就是什么，
 * 没有预测就显示「记录不足」，绝不编造日期；今天没有每日记录就显示「记录今天」，
 * 绝不显示一条空白的摘要。
 */
class HomeViewModel(
    repository: CycleRepository,
    private val calculator: CycleCalculator,
    private val nowProvider: NowProvider,
    dailyLogs: DailyLogRepository,
) : ViewModel() {

    private val minCyclesForPrediction = CycleRules.Default.minCompletedCyclesForPrediction

    /**
     * 重试触发器。[retry()] 递增它，驱动下面的 `flatMapLatest` 重新订阅仓库——
     * 这是从 [HomeUiState.Failed] 恢复的唯一正确方式：单纯重置状态不会让已经
     * 终止的仓库 Flow 重新发射。
     *
     * 注意 `.catch` 刻意放在 `flatMapLatest` **内部**：异常只终止当前这一次内层订阅，
     * 外层的 [retryFlow]/[dayTrigger] 组合仍然存活，递增触发器即可重建订阅。
     * 若把 `.catch` 放在整条链末尾，异常会让整条链正常结束，之后递增触发器就再也
     * 不会有人订阅，重试失效。
     */
    private val retryFlow = MutableStateFlow(0)

    /** 跨天触发器：回前台检测到「今天」变化后递增，让 [buildState] 用新的日期重算。 */
    private val dayTrigger = MutableStateFlow(0)

    /** 上一次已知的「今天」，用于 [isDayChanged] 判断是否需要刷新。 */
    private var lastKnownDay: LocalDate = nowProvider.today()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<HomeUiState> = combine(retryFlow, dayTrigger) { _, _ -> Unit }
        .flatMapLatest {
            combine(
                repository.observeRecords(),
                dailyLogs.observeAll(),
            ) { records, logs ->
                buildState(records, logs)
            }
                .catch { emit(HomeUiState.Failed) }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = HomeUiState.Loading,
        )

    private fun buildState(
        records: List<CycleRecord>,
        logs: List<DailyLog>,
    ): HomeUiState {
        val today = nowProvider.today()
        val prediction = calculator.calculate(records, today)
        return HomeUiState.Ready(
            today = today,
            prediction = prediction,
            recentRecords = records.takeLast(RECENT_RECORD_LIMIT).reversed(),
            totalRecordCount = records.size,
            minCyclesForPrediction = minCyclesForPrediction,
            todayLog = logs.firstOrNull { it.date == today },
        )
    }

    /** 从 [HomeUiState.Failed] 恢复：重建仓库订阅（见 [retryFlow] 的说明）。 */
    fun retry() {
        retryFlow.value += 1
    }

    /**
     * 回前台时调用：检测系统日期是否跨天。变了就递增 [dayTrigger]，
     * 让 [buildState] 用新的 `nowProvider.today()` 重算预测与「今天」每日记录。
     * 日期没变则什么都不做，避免无谓重订阅。
     */
    fun refreshToday() {
        if (isDayChanged()) dayTrigger.value += 1
    }

    private fun isDayChanged(): Boolean {
        val today = nowProvider.today()
        return (today != lastKnownDay).also { lastKnownDay = today }
    }

    companion object {
        private const val RECENT_RECORD_LIMIT = 3
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        fun factory(
            repository: CycleRepository,
            calculator: CycleCalculator,
            nowProvider: NowProvider,
            dailyLogs: DailyLogRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { HomeViewModel(repository, calculator, nowProvider, dailyLogs) }
        }
    }
}
