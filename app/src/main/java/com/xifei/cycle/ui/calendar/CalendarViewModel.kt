package com.xifei.cycle.ui.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.domain.CycleCalculator
import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.NowProvider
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
 * 日历页状态。
 *
 * Ready 里同时给出「当前展示的月份」「网格格子」「选中日及其标记」「选中日的每日记录」，
 * 这样 Compose 侧是纯渲染，不需要自己算日期、也不需要自己去仓库里捞当天数据。
 */
sealed interface CalendarUiState {
    data object Loading : CalendarUiState

    data object Failed : CalendarUiState

    data class Ready(
        val today: LocalDate,
        val displayedMonth: YearMonth,
        /** 长度为 7 的倍数的日期格子，null 为占位。 */
        val cells: List<LocalDate?>,
        val records: List<CycleRecord>,
        val prediction: CyclePrediction,
        /** 当前选中的日期；切换月份时会被清空。 */
        val selectedDate: LocalDate?,
        val selectedStatus: DayStatus?,
        /** 选中日期当天的每日记录；null 表示这一天还没有记录。 */
        val selectedDailyLog: DailyLog?,
    ) : CalendarUiState
}

/**
 * 日历页 ViewModel。
 *
 * 四个状态源（经期记录 / 展示月份 / 选中日期 / 每日记录）用 combine 合成一个不可变快照，
 * 任一变化都会重算网格与标记，避免界面里到处 remember 派生状态。
 */
class CalendarViewModel(
    repository: CycleRepository,
    private val calculator: CycleCalculator,
    private val nowProvider: NowProvider,
    dailyLogs: DailyLogRepository,
) : ViewModel() {

    private val displayedMonth = MutableStateFlow(YearMonth.of(nowProvider.today()))
    private val selectedDate = MutableStateFlow<LocalDate?>(null)

    /**
     * 重试触发器。[retry()] 递增它，驱动 `flatMapLatest` 重新订阅仓库——
     * 单纯重置状态不会让已经终止的仓库 Flow 重新发射。`.catch` 放在 `flatMapLatest`
     * 内部，让异常只终止当前内层订阅，外层触发器组合始终存活。
     */
    private val retryFlow = MutableStateFlow(0)

    /** 跨天触发器：回前台检测到「今天」变化后递增，让 [buildState] 用新的日期重算标记。 */
    private val dayTrigger = MutableStateFlow(0)

    private var lastKnownDay: LocalDate = nowProvider.today()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<CalendarUiState> = combine(retryFlow, dayTrigger) { _, _ -> Unit }
        .flatMapLatest {
            combine(
                repository.observeRecords(),
                displayedMonth,
                selectedDate,
                dailyLogs.observeAll(),
            ) { records, month, selected, logs ->
                buildState(records, month, selected, logs)
            }
                .catch { emit(CalendarUiState.Failed) }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = CalendarUiState.Loading,
        )

    private fun buildState(
        records: List<CycleRecord>,
        month: YearMonth,
        selected: LocalDate?,
        logs: List<DailyLog>,
    ): CalendarUiState {
        val today = nowProvider.today()
        val prediction = calculator.calculate(records, today)
        return CalendarUiState.Ready(
            today = today,
            displayedMonth = month,
            cells = buildMonthGrid(month.year, month.month),
            records = records,
            prediction = prediction,
            selectedDate = selected,
            selectedStatus = selected?.let { dayStatusOf(it, today, records, prediction) },
            selectedDailyLog = selected?.let { date -> logs.firstOrNull { it.date == date } },
        )
    }

    fun showToday() {
        val today = nowProvider.today()
        displayedMonth.value = YearMonth.of(today)
        selectedDate.value = today
    }

    fun showPreviousMonth() {
        displayedMonth.value = displayedMonth.value.previous
        selectedDate.value = null
    }

    fun showNextMonth() {
        displayedMonth.value = displayedMonth.value.next
        selectedDate.value = null
    }

    fun selectDate(date: LocalDate) {
        selectedDate.value = if (selectedDate.value == date) null else date
    }

    /** 从 [CalendarUiState.Failed] 恢复：重建仓库订阅（见 [retryFlow] 的说明）。 */
    fun retry() {
        retryFlow.value += 1
    }

    /**
     * 回前台时调用：系统日期跨天则递增 [dayTrigger]，让 [buildState] 用新的
     * `nowProvider.today()` 重算「今天」标记与预测；未跨天则不重订阅。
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
            repository: CycleRepository,
            calculator: CycleCalculator,
            nowProvider: NowProvider,
            dailyLogs: DailyLogRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { CalendarViewModel(repository, calculator, nowProvider, dailyLogs) }
        }
    }
}
