package com.xifei.cycle.ui.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.backup.ShareOptions
import com.xifei.cycle.domain.backup.buildShareSummary
import com.xifei.cycle.domain.model.DailyLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.LocalDate

/** 摘要的统计区间。闭区间，right = 今天（由 NowProvider 统一提供）。 */
enum class ShareRange(val days: Int) {
    DAYS_7(7),
    DAYS_30(30),
    ALL(Int.MAX_VALUE),
}

data class ShareUiState(
    val range: ShareRange = ShareRange.DAYS_30,
    val options: ShareOptions = ShareOptions(),
    /** 由纯函数生成的最新文本（每次勾选变化都会重算）。 */
    val generated: String = "",
    /** 输入框里实际显示的文本。用户改过后可能与 [generated] 不同。 */
    val preview: String = "",
    /** 用户是否手动编辑过预览：为 true 时勾选不再覆盖预览。 */
    val userEdited: Boolean = false,
    /** 区间内有记录的天数，仅用于一行说明，不参与摘要文本生成。 */
    val loggedDays: Int = 0,
)

/**
 * 分享摘要页 ViewModel。
 *
 * 数据流（单向）：
 * `dailyLogs.observeAll()`（真实记录）+ 区间 + 四个脱敏开关 + 用户是否编辑
 * → [ShareUiState] → Compose 渲染；预览文本由领域纯函数 [buildShareSummary] 生成，
 * 本类不做任何字符串拼接、不读文件、不发 Intent。
 *
 * ## 用户编辑与勾选的冲突处理（本轮明确决策）
 * 用 `_preview`（`String?`）表达「是否已被用户改动」：
 * - null  = 未编辑，预览始终等于最新生成结果 —— 勾选任一开关会**立即**刷新预览；
 * - 非 null = 用户手改过，勾选只更新内部的 [ShareUiState.generated]，
 *   **不覆盖**预览，界面同时显示「预览已手动修改」提示与「恢复自动生成」按钮。
 * 这样既满足「勾选后立即重新生成」，又绝不静默丢弃用户正在编辑的内容。
 *
 * 默认 [ShareOptions] 全 false：只输出区间 / 有记录天数 / 流量分布，
 * 备注、疼痛、情绪、睡眠四项都需显式勾选才并入。
 */
class ShareSummaryViewModel(
    private val dailyLogs: DailyLogRepository,
    private val nowProvider: NowProvider,
) : ViewModel() {

    /**
     * 统计区间右端「今天」。做成 StateFlow 并参与 [uiState] 的 combine，
     * 让回前台检测到跨天时 [refreshToday] 能刷新区间，而不是停留在进入页面那一天的日期。
     */
    private val todayFlow = MutableStateFlow(nowProvider.today())

    /** 读取失败时退回空列表：界面会如实显示「这段时间还没有记录」，不编造数据。 */
    private val logsFlow: StateFlow<List<DailyLog>> = dailyLogs.observeAll()
        .catch { emit(emptyList()) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = emptyList(),
        )

    private val _range = MutableStateFlow(ShareRange.DAYS_30)
    private val _options = MutableStateFlow(ShareOptions())
    /** null = 未编辑（跟随生成结果）；非 null = 用户手改的文本。 */
    private val _preview = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ShareUiState> = combine(
        logsFlow,
        _range,
        _options,
        _preview,
        todayFlow,
    ) { logs, range, options, userText, today ->
        val from = range.from(today)
        val generated = buildShareSummary(logs, from, today, options)
        ShareUiState(
            range = range,
            options = options,
            generated = generated,
            // 未编辑时预览 = 最新生成结果；已编辑时保留用户文本（勾选不覆盖）。
            preview = userText ?: generated,
            userEdited = userText != null,
            loggedDays = logs.count { it.date in from..today },
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = ShareUiState(),
    )

    fun setRange(range: ShareRange) {
        _range.value = range
    }

    /** 勾选只改开关；是否刷新预览由 [_preview] 决定（见类注释的冲突处理）。 */
    fun setOption(
        includeNotes: Boolean = _options.value.includeNotes,
        includePain: Boolean = _options.value.includePain,
        includeMood: Boolean = _options.value.includeMood,
        includeSleep: Boolean = _options.value.includeSleep,
    ) {
        _options.value = ShareOptions(
            includeNotes = includeNotes,
            includePain = includePain,
            includeMood = includeMood,
            includeSleep = includeSleep,
        )
    }

    /** 用户在预览框里打字：标记已编辑，之后勾选不再覆盖。 */
    fun onPreviewChanged(text: String) {
        _preview.value = text
    }

    /** 「恢复自动生成」：清掉编辑标记，预览重新跟随生成结果。 */
    fun resetPreview() {
        _preview.value = null
    }

    /**
     * 回前台时调用：系统日期跨天则更新 [todayFlow]，让统计区间右端前移到新的今天；
     * 未跨天则不发射，避免无谓重算。用户已手改的预览不受影响（[userEdited] 语义不变）。
     */
    fun refreshToday() {
        val today = nowProvider.today()
        if (today != todayFlow.value) todayFlow.value = today
    }

    private fun ShareRange.from(today: LocalDate): LocalDate = when (this) {
        ShareRange.ALL -> LocalDate.fromEpochDays(0) // 1970-01-01，覆盖任何真实记录日期
        ShareRange.DAYS_7, ShareRange.DAYS_30 -> LocalDate.fromEpochDays(today.toEpochDays() - days)
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        fun factory(
            dailyLogs: DailyLogRepository,
            nowProvider: NowProvider,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ShareSummaryViewModel(dailyLogs, nowProvider)
            }
        }
    }
}
