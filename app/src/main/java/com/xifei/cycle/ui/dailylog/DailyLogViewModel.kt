package com.xifei.cycle.ui.dailylog

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.R
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.DailyLogRules
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.DailyLogSaveResult
import com.xifei.cycle.domain.model.DailyLogValidationError
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import com.xifei.cycle.ui.labels.labelRes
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
import kotlinx.datetime.LocalDate

/**
 * 每日记录的编辑草稿。
 *
 * 睡眠在这里刻意保留为**两段原始文本**（小时 / 分钟）而不是 `sleepMinutes`：
 * 用户输入的中间态（例如先敲了「1」再敲「0」）必须原样保留，否则输入框会跳字。
 * 真正的 `sleepMinutes` 只在保存那一刻由 [parseSleep] 换算出来。
 */
data class DailyLogDraft(
    val date: LocalDate,
    val flow: FlowLevel? = null,
    val pain: PainLevel? = null,
    val mood: MoodLevel? = null,
    val sleepHoursText: String = "",
    val sleepMinutesText: String = "",
    val note: String = "",
) {
    /**
     * 是否仍是「刚打开这一天、用户尚未输入任何内容」的状态。
     *
     * 只有 pristine 的草稿才允许被仓库里的已存值回填，避免把用户刚输入的内容覆盖掉。
     */
    val isPristine: Boolean
        get() = flow == null && pain == null && mood == null &&
            sleepHoursText.isEmpty() && sleepMinutesText.isEmpty() && note.isEmpty()

    /**
     * 备注是否超过字数上限。
     *
     * 与校验器同一口径：按 `trim()` 后的长度比较（见
     * [com.xifei.cycle.domain.DailyLogRules.maxNoteLength]），否则界面会预告一个
     * 仓库其实会接受的「错误」。真正的拒绝仍然只由仓库的 NOTE_TOO_LONG 决定。
     */
    val isNoteTooLong: Boolean
        get() = note.trim().length > DailyLogRules.maxNoteLength
}

/** 每日记录页状态。 */
sealed interface DailyLogUiState {
    data object Loading : DailyLogUiState

    /**
     * 读取失败。[messageRes] 是**可读原因**，界面同时提供「重试」入口，
     * 不允许只留一片空白。
     */
    data class Failed(@StringRes val messageRes: Int) : DailyLogUiState

    data class Ready(
        val date: LocalDate,
        val today: LocalDate,
        /** 这一天在仓库里**已经存在**的记录；null 表示这一天还没有记录。 */
        val savedLog: DailyLog?,
        val draft: DailyLogDraft,
        val isSaving: Boolean,
        val isDeleting: Boolean,
        /** 保存被拒绝的错误文案资源 id，逐条展示。空列表表示当前没有错误。 */
        val errorResIds: List<Int>,
        /** 是否正在展示删除二次确认对话框。 */
        val showDeleteConfirm: Boolean,
    ) : DailyLogUiState {
        /** 删除按钮只在这一天已有记录时才出现。 */
        val canDelete: Boolean get() = savedLog != null

        /** 保存按钮在写入过程中必须禁用，防止重复写。 */
        val canSave: Boolean get() = !isSaving && !isDeleting
    }
}

/** 每日记录页的一次性事件（轻提示 / 返回，不能放进 State 里反复触发）。 */
sealed interface DailyLogEvent {
    /** 保存成功：留在本页，弹一条轻提示。 */
    data object Saved : DailyLogEvent

    /** 删除成功：本页已经没有可编辑内容，退回上一级。 */
    data object Deleted : DailyLogEvent
}

/** 睡眠文本的解析结果。三态是必要的：留空是「未记录」，越界是「错误」，不能混为一谈。 */
private sealed interface SleepParse {
    data object Empty : SleepParse

    data class Minutes(val value: Int) : SleepParse

    data object Invalid : SleepParse
}

/**
 * 每日记录页 ViewModel。
 *
 * 数据流（单向）：
 * `dailyLogs.observeAll()`（仓库真实数据）+ 草稿 + 编辑状态
 * → [DailyLogUiState] → Compose 渲染。
 *
 * 三条明确的责任边界：
 * 1. **校验不在这里实现**：`FUTURE_DATE` / `NOTE_TOO_LONG` / `SLEEP_OUT_OF_RANGE` /
 *    `EMPTY_ENTRY` 都由 `DailyLogRepository.save` 判定，本类只把返回的枚举翻译成文案。
 *    唯一例外是「小时/分钟文本无法换算成 0..1440 的整数」——这种情况根本构造不出
 *    `sleepMinutes` 参数，只能在本地拦下并复用同一个 SLEEP_OUT_OF_RANGE 文案，
 *    注释就地说明（见 [parseSleep]）。
 * 2. **不统计**：本类不做任何分布/平均计算。
 * 3. **草稿进 [SavedStateHandle]**：旋转由 ViewModel 自身保活，进程重建由
 *    SavedStateHandle 落 Bundle，两者都有；这也是没有选 `rememberSaveable` 的原因
 *    （草稿要和仓库读回的数据合并，放在 ViewModel 里才有唯一来源）。
 */
class DailyLogViewModel(
    private val repository: DailyLogRepository,
    private val nowProvider: NowProvider,
    private val draftStore: SavedStateHandle,
) : ViewModel() {

    private val draftFlow = MutableStateFlow(draftStore.readDraft(nowProvider.today()))
    private val statusFlow = MutableStateFlow(EditingStatus())

    /** 重试计数：只有值变化才会重新订阅仓库，用于从 [DailyLogUiState.Failed] 恢复。 */
    private val retryFlow = MutableStateFlow(0)

    /**
     * 上一次已经应用过的「入场令牌」。
     *
     * 为什么需要令牌：`LaunchedEffect` 在旋转/主题切换时会重新执行，如果每次都按导航参数
     * 重置日期，用户在本页把日期改成别的天就会被静默丢弃；但「返回后再从首页/日历点进来」
     * 又必须重新定位到新的日期。两者只能靠**外部传入的令牌**区分：
     * - 每次真正的导航都会让令牌 +1（由 AppRoot 里 `rememberSaveable` 的计数器产生）；
     * - 令牌同时写进 SavedStateHandle，进程重建后不会把用户改过的日期冲掉。
     */
    private var lastEntryToken: Int? = draftStore.get<Int>(KEY_ENTRY_TOKEN)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val logsFlow = retryFlow.flatMapLatest { repository.observeAll() }

    private val _events = MutableSharedFlow<DailyLogEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<DailyLogEvent> = _events.asSharedFlow()

    val uiState: StateFlow<DailyLogUiState> = combine(logsFlow, draftFlow, statusFlow) { logs, draft, status ->
        buildState(logs, draft, status)
    }
        .catch { emit(DailyLogUiState.Failed(R.string.dailylog_error_load_failed)) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = DailyLogUiState.Loading,
        )

    private fun buildState(
        logs: List<DailyLog>,
        draft: DailyLogDraft,
        status: EditingStatus,
    ): DailyLogUiState = DailyLogUiState.Ready(
        date = draft.date,
        today = nowProvider.today(),
        savedLog = logs.firstOrNull { it.date == draft.date },
        draft = draft,
        isSaving = status.isSaving,
        isDeleting = status.isDeleting,
        errorResIds = status.errorResIds,
        showDeleteConfirm = status.showDeleteConfirm,
    )

    /**
     * 进入本页时调用。日期来自导航（首页「今天」/ 日历某一天），为 null 表示今天。
     *
     * 语义：
     * - 同一个 [entryToken] 重复调用（重组、旋转、进程重建）直接返回，不覆盖用户
     *   在本页改过的日期（见 [lastEntryToken]）；
     * - 令牌变了（真的从别的页面点进来）→ 按导航参数定位；
     * - 目标日期与当前草稿不同 → 换一天，草稿清空并异步用该天已存值回填；
     * - 草稿仍空白 → 尝试回填一次，避免「打开已有记录却显示空白，一保存就把原内容
     *   覆盖掉」。空白草稿本身不可能被保存成功（仓库会以 EMPTY_ENTRY 拒绝），
     *   所以回填不会覆盖任何有效输入。
     */
    fun enter(initialDate: LocalDate?, entryToken: Int) {
        if (lastEntryToken == entryToken) return
        lastEntryToken = entryToken
        draftStore[KEY_ENTRY_TOKEN] = entryToken

        val target = clampToPast(initialDate ?: nowProvider.today())
        if (draftFlow.value.date != target) {
            setDraft(DailyLogDraft(date = target))
            statusFlow.value = EditingStatus()
        }
        if (draftFlow.value.isPristine) {
            viewModelScope.launch { seedFromRepository(target) }
        }
    }

    /** 标题处改日期。未来日期在这里就被夹到今天，和 DatePicker 的禁止范围一致。 */
    fun setDate(date: LocalDate) {
        val target = clampToPast(date)
        if (draftFlow.value.date == target) return
        setDraft(DailyLogDraft(date = target))
        statusFlow.value = EditingStatus()
        viewModelScope.launch { seedFromRepository(target) }
    }

    fun selectFlow(level: FlowLevel?) {
        updateDraft { it.copy(flow = level) }
    }

    fun selectPain(level: PainLevel?) {
        updateDraft { it.copy(pain = level) }
    }

    fun selectMood(level: MoodLevel?) {
        updateDraft { it.copy(mood = level) }
    }

    fun setSleepHours(text: String) {
        updateDraft { it.copy(sleepHoursText = text.digitsOnly()) }
    }

    fun setSleepMinutes(text: String) {
        updateDraft { it.copy(sleepMinutesText = text.digitsOnly()) }
    }

    fun setNote(text: String) {
        updateDraft { it.copy(note = text) }
    }

    /**
     * 保存。
     *
     * `isSaving` 期间直接返回，同时界面按钮 disabled——双保险，避免快速连点写出两条。
     */
    fun save() {
        val status = statusFlow.value
        if (status.isSaving || status.isDeleting) return

        val draft = draftFlow.value
        val sleep = parseSleep(draft)
        if (sleep is SleepParse.Invalid) {
            // 见类注释第 1 条：这种输入无法构造出 sleepMinutes，只能在本地拦下。
            statusFlow.value = status.copy(
                errorResIds = listOf(R.string.dailylog_error_sleep_out_of_range),
            )
            return
        }

        val log = DailyLog(
            date = draft.date,
            flow = draft.flow,
            pain = draft.pain,
            mood = draft.mood,
            sleepMinutes = (sleep as? SleepParse.Minutes)?.value,
            note = draft.note.takeIf { it.isNotBlank() },
            // 时间戳由仓库写入：UI 层没有毫秒时钟（NowProvider 只提供「今天」），
            // 也不应该在界面层再造第二个时钟。
            updatedAtEpochMillis = 0L,
        )

        viewModelScope.launch {
            statusFlow.value = statusFlow.value.copy(isSaving = true, errorResIds = emptyList())
            val result = runCatching { repository.save(log) }.getOrNull()
            if (result == null) {
                statusFlow.value = statusFlow.value.copy(
                    isSaving = false,
                    errorResIds = listOf(R.string.dailylog_error_save_failed),
                )
                return@launch
            }
            when (result) {
                is DailyLogSaveResult.Saved -> {
                    statusFlow.value = statusFlow.value.copy(
                        isSaving = false,
                        errorResIds = emptyList(),
                    )
                    _events.tryEmit(DailyLogEvent.Saved)
                }

                is DailyLogSaveResult.Rejected -> {
                    // 保留全部输入，逐条显示错误，不做任何清空。
                    statusFlow.value = statusFlow.value.copy(
                        isSaving = false,
                        errorResIds = translate(result.errors),
                    )
                }
            }
        }
    }

    fun requestDelete() {
        if (statusFlow.value.isSaving) return
        statusFlow.value = statusFlow.value.copy(showDeleteConfirm = true)
    }

    fun cancelDelete() {
        statusFlow.value = statusFlow.value.copy(showDeleteConfirm = false)
    }

    fun confirmDelete() {
        val status = statusFlow.value
        if (status.isSaving || status.isDeleting) return
        val date = draftFlow.value.date
        statusFlow.value = status.copy(showDeleteConfirm = false, isDeleting = true)

        viewModelScope.launch {
            val failure = runCatching { repository.delete(date) }
            if (failure.isFailure) {
                statusFlow.value = statusFlow.value.copy(
                    isDeleting = false,
                    errorResIds = listOf(R.string.dailylog_error_delete_failed),
                )
                return@launch
            }
            // delete 返回 false 表示「该日期本来就没有记录」，同样算成功，不报错。
            statusFlow.value = statusFlow.value.copy(isDeleting = false, errorResIds = emptyList())
            setDraft(DailyLogDraft(date = date))
            _events.tryEmit(DailyLogEvent.Deleted)
        }
    }

    /** 从 [DailyLogUiState.Failed] 重试：重新订阅仓库。 */
    fun retry() {
        retryFlow.value += 1
    }

    private fun clampToPast(date: LocalDate): LocalDate {
        val today = nowProvider.today()
        return if (date > today) today else date
    }

    private fun updateDraft(transform: (DailyLogDraft) -> DailyLogDraft) {
        setDraft(transform(draftFlow.value))
        // 用户一动手就清掉上一次的保存错误，避免旧错误一直挂在界面上。
        if (statusFlow.value.errorResIds.isNotEmpty()) {
            statusFlow.value = statusFlow.value.copy(errorResIds = emptyList())
        }
    }

    /** 草稿的唯一写入口：内存态与 SavedStateHandle 必须同时更新，保证进程重建后不丢。 */
    private fun setDraft(draft: DailyLogDraft) {
        draftFlow.value = draft
        draftStore[KEY_DATE] = draft.date.toString()
        draftStore[KEY_FLOW] = draft.flow?.name
        draftStore[KEY_PAIN] = draft.pain?.name
        draftStore[KEY_MOOD] = draft.mood?.name
        draftStore[KEY_SLEEP_HOURS] = draft.sleepHoursText
        draftStore[KEY_SLEEP_MINUTES] = draft.sleepMinutesText
        draftStore[KEY_NOTE] = draft.note
    }

    private suspend fun seedFromRepository(target: LocalDate) {
        val existing = runCatching { repository.get(target) }.getOrNull() ?: return
        val current = draftFlow.value
        // 双重判据：日期没变 + 草稿仍空白，才允许回填。
        if (current.date == target && current.isPristine) {
            setDraft(
                current.copy(
                    flow = existing.flow,
                    pain = existing.pain,
                    mood = existing.mood,
                    sleepHoursText = existing.sleepMinutes?.let { (it / 60).toString() }.orEmpty(),
                    sleepMinutesText = existing.sleepMinutes
                        ?.let { minutes -> (minutes % 60).takeIf { it != 0 }?.toString() }
                        .orEmpty(),
                    note = existing.note.orEmpty(),
                ),
            )
        }
    }

    /**
     * 把「小时 / 分钟」两段文本换算成 `sleepMinutes`。
     *
     * 越界判定用的是仓库契约里的 [DailyLogRules.minSleepMinutes] /
     * [DailyLogRules.maxSleepMinutes]，不另立一套阈值。
     */
    private fun parseSleep(draft: DailyLogDraft): SleepParse {
        val hoursText = draft.sleepHoursText
        val minutesText = draft.sleepMinutesText
        if (hoursText.isEmpty() && minutesText.isEmpty()) return SleepParse.Empty

        val hours = if (hoursText.isEmpty()) 0 else hoursText.toIntOrNull() ?: return SleepParse.Invalid
        val minutes = if (minutesText.isEmpty()) 0 else minutesText.toIntOrNull() ?: return SleepParse.Invalid
        if (hours < 0 || minutes < 0) return SleepParse.Invalid

        val total = hours * 60 + minutes
        return if (total < DailyLogRules.minSleepMinutes || total > DailyLogRules.maxSleepMinutes) {
            SleepParse.Invalid
        } else {
            SleepParse.Minutes(total)
        }
    }

    private fun translate(errors: List<DailyLogValidationError>): List<Int> =
        if (errors.isEmpty()) {
            // 空列表表示「未写入且没有可归因的校验错误」，不能当成成功。
            listOf(R.string.dailylog_error_save_failed)
        } else {
            errors.map { it.labelRes() }.distinct()
        }

    /** 编辑过程中的瞬时状态。合成一个流，避免 combine 参数过多以及多次重建快照。 */
    private data class EditingStatus(
        val isSaving: Boolean = false,
        val isDeleting: Boolean = false,
        val errorResIds: List<Int> = emptyList(),
        val showDeleteConfirm: Boolean = false,
    )

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        fun factory(
            repository: DailyLogRepository,
            nowProvider: NowProvider,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { DailyLogViewModel(repository, nowProvider, createSavedStateHandle()) }
        }
    }
}

/** 只保留数字，并限制长度，避免用户敲出天文数字把 Int 撑爆。 */
private fun String.digitsOnly(): String = filter { it.isDigit() }.take(MAX_SLEEP_TEXT_LENGTH)

private const val MAX_SLEEP_TEXT_LENGTH = 4

/** 从 SavedStateHandle 还原草稿；没有存过就退回「今天 + 空白草稿」。 */
private fun SavedStateHandle.readDraft(fallbackDate: LocalDate): DailyLogDraft {
    val storedDate = get<String>(KEY_DATE)
        ?.let { stored -> runCatching { LocalDate.parse(stored) }.getOrNull() }
        ?: fallbackDate
    return DailyLogDraft(
        date = storedDate,
        flow = enumOrNull(get<String>(KEY_FLOW), FlowLevel.entries),
        pain = enumOrNull(get<String>(KEY_PAIN), PainLevel.entries),
        mood = enumOrNull(get<String>(KEY_MOOD), MoodLevel.entries),
        sleepHoursText = get<String>(KEY_SLEEP_HOURS).orEmpty(),
        sleepMinutesText = get<String>(KEY_SLEEP_MINUTES).orEmpty(),
        note = get<String>(KEY_NOTE).orEmpty(),
    )
}

/** 按键名反查枚举；未知名字（例如降级安装了更旧的版本）一律当作「未记录」。 */
private fun <T : Enum<T>> enumOrNull(name: String?, entries: List<T>): T? =
    name?.let { stored -> entries.firstOrNull { it.name == stored } }

// SavedStateHandle 的键：读（readDraft）与写（setDraft）共用同一份常量，避免拼错。
private const val KEY_ENTRY_TOKEN = "dailylog_entry_token"
private const val KEY_DATE = "dailylog_draft_date"
private const val KEY_FLOW = "dailylog_draft_flow"
private const val KEY_PAIN = "dailylog_draft_pain"
private const val KEY_MOOD = "dailylog_draft_mood"
private const val KEY_SLEEP_HOURS = "dailylog_draft_sleep_hours"
private const val KEY_SLEEP_MINUTES = "dailylog_draft_sleep_minutes"
private const val KEY_NOTE = "dailylog_draft_note"
