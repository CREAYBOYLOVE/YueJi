package com.xifei.cycle.ui.reminder

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.R
import com.xifei.cycle.data.reminder.ReminderPlanState
import com.xifei.cycle.data.reminder.ReminderScheduler
import com.xifei.cycle.domain.ReminderRepository
import com.xifei.cycle.domain.ReminderRules
import com.xifei.cycle.domain.model.ReminderConfig
import com.xifei.cycle.domain.model.ReminderSaveResult
import com.xifei.cycle.domain.model.ReminderType
import com.xifei.cycle.domain.model.ReminderValidationError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 提醒设置的表单草稿。
 *
 * 与「已保存的配置」是两个东西：草稿是用户当前在界面上看到/改到的值，
 * 只有按下保存才会变成 [ReminderConfig]。分开存的原因：
 * 1. 保存被拒绝时**必须保留输入**（[ReminderSaveResult.Rejected] 不能连带把用户填的值也扔掉）；
 * 2. 仓库回包（`observe`）可能随时再来一条，不能让它覆盖用户正在编辑的值；
 * 3. 界面需要如实提示「有未保存的修改」——这要求草稿与配置可比较。
 *
 * 默认值只在「用户从未设置过」（`observe` 发出 null）时使用：
 * 开关关、提前 [DEFAULT_ADVANCE_DAYS] 天、[ReminderRules.defaultHour]:[ReminderRules.defaultMinute]。
 */
data class ReminderDraft(
    val enabled: Boolean = false,
    val advanceDays: Int = DEFAULT_ADVANCE_DAYS,
    val hour: Int = ReminderRules.defaultHour,
    val minute: Int = ReminderRules.defaultMinute,
) {
    /** 构造保存请求。`updatedAtEpochMillis` 不传：时间戳由仓库在写盘时赋值。 */
    fun toConfig(): ReminderConfig = ReminderConfig(
        type = ReminderType.PERIOD_START,
        enabled = enabled,
        advanceDays = advanceDays,
        hour = hour,
        minute = minute,
    )
}

/** 提醒设置页状态。 */
sealed interface ReminderSettingsUiState {
    /** 配置还没从仓库回包。只覆盖极短窗口，界面显示进度而不是默认值。 */
    data object Loading : ReminderSettingsUiState

    /** 读取配置失败。[messageRes] 是**可读原因**，界面同时给出「重试」。 */
    data class Failed(@StringRes val messageRes: Int) : ReminderSettingsUiState

    data class Ready(
        val draft: ReminderDraft,
        /**
         * 数据层给出的、**当前真实生效**的计划状态。
         *
         * 它与 [draft] 可能不一致（例如开关已拨到「开」但还没保存）——这是刻意的：
         * 状态区陈述的是事实，而「有未保存的修改」由 [hasUnsavedChanges] 单独提示。
         * 把两者混为一谈会让界面在用户还没保存时就宣称「已开启」。
         */
        val plan: ReminderPlanState,
        val isSaving: Boolean,
        /** 正在调用 `reschedule()` 重试计划。 */
        val isRescheduling: Boolean,
        /** 保存被拒绝的逐条原因；空列表表示当前没有校验错误。 */
        val errors: List<ReminderValidationError>,
        /** 保存过程本身出错（不是校验拒绝）：没有对应的枚举，单独一个布尔。 */
        val saveFailed: Boolean,
        /** 草稿与已保存配置不一致。 */
        val hasUnsavedChanges: Boolean,
    ) : ReminderSettingsUiState {
        /** 写入过程中禁用所有控件：从机制上防双击，而不是靠业务标志。 */
        val canEdit: Boolean get() = !isSaving && !isRescheduling
    }
}

/** 一次性事件（轻提示不能放进 State，否则重组会重复弹）。 */
sealed interface ReminderEvent {
    data object Saved : ReminderEvent
}

/**
 * 提醒设置页 ViewModel。
 *
 * 数据流（单向）：
 * `repository.observe()`（已保存配置）+ 草稿 + 编辑状态 + `scheduler.planState()`
 * → [ReminderSettingsUiState] → Compose 渲染。
 *
 * 责任边界：
 * 1. **不算日期、不碰闹钟**：提醒日期由 `ReminderPlanner` 算、闹钟由 `ReminderScheduler` 注册；
 *    本类只调 `save()` / `reschedule()`，绝不出现 `AlarmManager`。
 * 2. **不做校验**：`ADVANCE_DAYS_OUT_OF_RANGE` / `TIME_OUT_OF_RANGE` 由仓库判定，
 *    本类只把枚举翻成文案。界面上的天数范围与时间范围取自 [ReminderRules]，
 *    是「不让用户选到非法值」而不是「替仓库做校验」。
 * 3. **保存成功后不自己造状态**：`save()` 会触发数据层重建计划，
 *    界面通过 `planState()` 拿到真实结果，本类不猜「保存成功后应该是 Scheduled」。
 */
class ReminderSettingsViewModel(
    private val repository: ReminderRepository,
    private val scheduler: ReminderScheduler,
) : ViewModel() {

    private val draftFlow = MutableStateFlow(ReminderDraft())
    private val statusFlow = MutableStateFlow(EditingStatus())

    /** 重试计数：只有值变化才会重新订阅仓库，用于从 [ReminderSettingsUiState.Failed] 恢复。 */
    private val retryFlow = MutableStateFlow(0)

    /**
     * 用户是否动过表单。
     *
     * 一旦为 true，仓库回包就不再覆盖草稿 —— 否则用户改到一半、数据层恰好回一条旧值，
     * 输入会被静默吞掉。这不是「脏标记」，是「不许回填」的开关。
     */
    private var draftEdited: Boolean = false

    @OptIn(ExperimentalCoroutinesApi::class)
    private val configFlow = retryFlow.flatMapLatest { repository.observe() }

    private val _events = MutableSharedFlow<ReminderEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<ReminderEvent> = _events.asSharedFlow()

    init {
        // 首次回包（含 null = 从未设置）时用配置初始化草稿。
        // 单独订阅一次而不是在 combine 里做副作用：combine 的 transform 必须是纯函数，
        // 否则会随订阅者数量与重订阅次数产生难以推理的写入。
        viewModelScope.launch {
            runCatching {
                configFlow.collect { config -> seedDraft(config) }
            }
        }
    }

    val uiState: StateFlow<ReminderSettingsUiState> = combine(
        configFlow,
        draftFlow,
        statusFlow,
        scheduler.planState(),
    ) { config, draft, status, plan ->
        buildState(config = config, draft = draft, status = status, plan = plan)
    }
        .catch { emit(ReminderSettingsUiState.Failed(R.string.reminder_load_failed)) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = ReminderSettingsUiState.Loading,
        )

    fun setEnabled(enabled: Boolean) = edit { it.copy(enabled = enabled) }

    /** 天数由界面按 [ReminderRules] 的区间提供，这里再夹一次，杜绝非法值流出。 */
    fun setAdvanceDays(days: Int) = edit {
        it.copy(advanceDays = days.coerceIn(ReminderRules.minAdvanceDays, ReminderRules.maxAdvanceDays))
    }

    fun setTime(hour: Int, minute: Int) = edit {
        it.copy(hour = hour.coerceIn(0, 23), minute = minute.coerceIn(0, 59))
    }

    /**
     * 保存。
     *
     * `isSaving` 期间直接返回，同时界面按钮 disabled —— 双保险，避免快速连点写出两次。
     * `Rejected` 保留全部输入，只显示错误；`Saved` 后计划状态由 `planState()` 自行刷新。
     */
    fun save() {
        val status = statusFlow.value
        if (status.isSaving || status.isRescheduling) return
        val draft = draftFlow.value

        viewModelScope.launch {
            statusFlow.value = statusFlow.value.copy(
                isSaving = true,
                errors = emptyList(),
                saveFailed = false,
            )
            val result = runCatching { repository.save(draft.toConfig()) }.getOrNull()
            statusFlow.value = when (result) {
                null -> statusFlow.value.copy(isSaving = false, saveFailed = true)

                is ReminderSaveResult.Saved -> {
                    _events.tryEmit(ReminderEvent.Saved)
                    statusFlow.value.copy(isSaving = false, errors = emptyList(), saveFailed = false)
                }

                is ReminderSaveResult.Rejected -> if (result.errors.isEmpty()) {
                    // 契约上 Rejected 必带非空 errors；空列表是契约违反，按「保存失败」处理，
                    // 绝不假装保存成功。
                    statusFlow.value.copy(isSaving = false, saveFailed = true)
                } else {
                    statusFlow.value.copy(isSaving = false, errors = result.errors.distinct())
                }
            }
        }
    }

    /** 计划失败后的「重试」：只重排，不改配置。 */
    fun retryPlan() {
        val status = statusFlow.value
        if (status.isSaving || status.isRescheduling) return
        viewModelScope.launch {
            statusFlow.value = statusFlow.value.copy(isRescheduling = true)
            runCatching { scheduler.reschedule() }
            statusFlow.value = statusFlow.value.copy(isRescheduling = false)
        }
    }

    /**
     * 通知权限从「不给」变成「给了」时调用（用户在系统弹窗或系统设置里打开了通知）。
     *
     * 为什么要显式调用：数据层只在配置变化时重建计划，权限变化不是配置变化，
     * 不重排的话状态区会一直停在 PermissionMissing，用户明明已经授予了权限。
     * 静默执行（不显示 loading）：这是一次后台补偿，不该在界面上闪一圈进度。
     */
    fun onNotificationPermissionGranted() {
        viewModelScope.launch { runCatching { scheduler.reschedule() } }
    }

    /** 从 [ReminderSettingsUiState.Failed] 重试：重新订阅仓库。 */
    fun retry() {
        retryFlow.value += 1
    }

    private fun edit(transform: (ReminderDraft) -> ReminderDraft) {
        draftEdited = true
        draftFlow.value = transform(draftFlow.value)
        // 用户一动手就清掉上一次的保存错误，避免旧错误永远挂在界面上。
        val status = statusFlow.value
        if (status.errors.isNotEmpty() || status.saveFailed) {
            statusFlow.value = status.copy(errors = emptyList(), saveFailed = false)
        }
    }

    /**
     * 用仓库回包初始化草稿。
     *
     * 只在用户尚未编辑过时执行；越界值一律夹回合法区间（脏数据不该让界面显示出
     * 一个选不中的天数），真正的拒绝仍由仓库负责。
     */
    private fun seedDraft(config: ReminderConfig?) {
        if (draftEdited) return
        draftFlow.value = config?.toDraft() ?: ReminderDraft()
    }

    private fun buildState(
        config: ReminderConfig?,
        draft: ReminderDraft,
        status: EditingStatus,
        plan: ReminderPlanState,
    ): ReminderSettingsUiState = ReminderSettingsUiState.Ready(
        draft = draft,
        plan = plan,
        isSaving = status.isSaving,
        isRescheduling = status.isRescheduling,
        errors = status.errors,
        saveFailed = status.saveFailed,
        hasUnsavedChanges = draft != (config?.toDraft() ?: ReminderDraft()),
    )

    /** 编辑过程中的瞬时状态。合成一个类，避免 combine 参数膨胀与多次快照。 */
    private data class EditingStatus(
        val isSaving: Boolean = false,
        val isRescheduling: Boolean = false,
        val errors: List<ReminderValidationError> = emptyList(),
        val saveFailed: Boolean = false,
    )

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        fun factory(
            repository: ReminderRepository,
            scheduler: ReminderScheduler,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { ReminderSettingsViewModel(repository, scheduler) }
        }
    }
}

/**
 * 已保存配置 → 表单草稿。
 *
 * 越界值夹回合法区间：库里若有脏数据（例如 advanceDays = 99），界面必须仍然可用，
 * 且保存时把它修正成合法值，而不是把脏数据原样再写回去。
 */
private fun ReminderConfig.toDraft(): ReminderDraft = ReminderDraft(
    enabled = enabled,
    advanceDays = advanceDays.coerceIn(ReminderRules.minAdvanceDays, ReminderRules.maxAdvanceDays),
    hour = hour.coerceIn(0, 23),
    minute = minute.coerceIn(0, 59),
)

/**
 * 「从未设置」时的默认提前天数。
 *
 * 契约里只给了 `ReminderRules.defaultHour/defaultMinute`，没有 `defaultAdvanceDays`；
 * 3 天是本轮产品口径（见需求原文「Unconfigured → 开关关、默认 09:00、提前 3 天」）。
 * 放在 UI 层而不是领域层，是因为它只影响「表单初始值」，不参与任何校验或调度；
 * 一旦要把它变成业务参数，应该搬到 `ReminderRules` 并同步测试。
 */
private const val DEFAULT_ADVANCE_DAYS = 3
