package com.xifei.cycle.ui.record

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xifei.cycle.R
import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.SaveResult
import com.xifei.cycle.domain.model.ValidationError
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
import kotlinx.datetime.daysUntil

/** 记录页的一次性事件（保存成功需要导航返回，不能放进 State 里反复触发）。 */
sealed interface RecordEvent {
    data object Saved : RecordEvent
}

/**
 * 表单状态。
 *
 * 注意：这里**不含任何校验规则**。业务校验（时长上下限、未来日期、区间重叠）
 * 全部由 `CycleRepository.create/update` 在同一事务内完成，本类只负责
 * 把 [ValidationError] 翻译成中文文案资源 id。
 */
data class RecordForm(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    /** 非 null 表示在编辑已有记录。 */
    val editingId: Long? = null,
    val isSaving: Boolean = false,
    /** 删除执行中。与 [isSaving] 一样禁用保存/删除按钮，防重复写。 */
    val isDeleting: Boolean = false,
    val errorResIds: List<Int> = emptyList(),
) {
    val isEditing: Boolean get() = editingId != null

    /** 仅用于展示的持续天数；起止顺序颠倒时不显示，交给领域层报错。 */
    val durationDays: Int?
        get() {
            val start = startDate ?: return null
            val end = endDate ?: return null
            if (end < start) return null
            return start.daysUntil(end) + 1
        }
}

sealed interface RecordUiState {
    data object Loading : RecordUiState

    data object Failed : RecordUiState

    data class Ready(
        val today: LocalDate,
        /** 全部真实记录，按开始日期倒序（最新在前）。空库时为空列表。 */
        val records: List<CycleRecord>,
        val form: RecordForm,
        /** 非 null 表示正在展示删除二次确认对话框。 */
        val pendingDelete: CycleRecord?,
    ) : RecordUiState
}

/**
 * 记录页 ViewModel：列表 + 表单 + 删除确认。
 *
 * 保存走「禁用按钮 + isSaving」双保险：`save()` 开头判断 isSaving 直接返回，
 * 同时按钮在 isSaving 时 disabled，避免快速连点产生两条记录。
 */
class RecordViewModel(
    private val repository: CycleRepository,
    private val nowProvider: NowProvider,
) : ViewModel() {

    private var lastEntryId: String? = null
    private val form = MutableStateFlow(RecordForm())
    private val pendingDelete = MutableStateFlow<CycleRecord?>(null)

    /**
     * 重试触发器。[retry()] 递增它，驱动 `flatMapLatest` 重新订阅仓库。
     * `.catch` 放在 `flatMapLatest` 内部：异常只终止当前内层订阅，外层触发器组合存活，
     * 递增触发器即可从 [RecordUiState.Failed] 恢复。
     */
    private val retryFlow = MutableStateFlow(0)

    /** 跨天触发器：回前台检测到「今天」变化后递增，让 [buildState] 用新的日期重算。 */
    private val dayTrigger = MutableStateFlow(0)

    private var lastKnownDay: LocalDate = nowProvider.today()

    private val _events = MutableSharedFlow<RecordEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<RecordEvent> = _events.asSharedFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<RecordUiState> = combine(retryFlow, dayTrigger) { _, _ -> Unit }
        .flatMapLatest {
            combine(
                repository.observeRecords(),
                form,
                pendingDelete,
            ) { records, currentForm, pending ->
                buildState(records, currentForm, pending)
            }
                .catch { emit(RecordUiState.Failed) }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = RecordUiState.Loading,
        )

    private fun buildState(
        records: List<CycleRecord>,
        currentForm: RecordForm,
        pending: CycleRecord?,
    ): RecordUiState = RecordUiState.Ready(
        today = nowProvider.today(),
        records = records.sortedByDescending { it.startDate },
        form = currentForm,
        pendingDelete = pending,
    )

    /**
     * 进入记录页时调用：把表单重置为「新增」，可选地带上开始日期
     * （来自日历页的「以此为开始日记录」）。
     */
    fun prepareNewRecord(startDate: LocalDate?, entryId: String) {
        if (lastEntryId == entryId) return
        lastEntryId = entryId
        pendingDelete.value = null
        // 不再在这里裁剪未来日期：日历页点未来日期「以此为开始日记录」时应原样预填。
        // 是否越界（超出行医规则的未来窗口）统一由 CycleRepository → RecordValidator 判定，
        // 避免 UI 与领域层各存一套口径。
        form.value = RecordForm(startDate = startDate)
    }

    fun editRecord(record: CycleRecord) {
        form.value = RecordForm(
            startDate = record.startDate,
            endDate = record.endDate,
            editingId = record.id,
        )
    }

    fun setStartDate(date: LocalDate) {
        val current = form.value
        // 只做「界面一致性」处理：开始日期晚于已选结束日期时清掉结束日期，
        // 避免留下一个必然报错的组合。真正的先后校验仍在领域层。
        val end = current.endDate?.takeIf { it >= date }
        form.value = current.copy(startDate = date, endDate = end, errorResIds = emptyList())
    }

    fun setEndDate(date: LocalDate) {
        form.value = form.value.copy(endDate = date, errorResIds = emptyList())
    }

    fun cancelEditing() {
        form.value = RecordForm()
    }

    fun save() {
        val current = form.value
        if (current.isSaving || current.isDeleting) return

        val start = current.startDate
        val end = current.endDate
        if (start == null || end == null) {
            form.value = current.copy(
                errorResIds = listOf(R.string.record_error_date_required),
            )
            return
        }

        val editingId = current.editingId
        val record = CycleRecord(
            id = editingId ?: CycleRecord.NO_ID,
            startDate = start,
            endDate = end,
        )

        viewModelScope.launch {
            form.value = form.value.copy(isSaving = true, errorResIds = emptyList())
            val result = if (editingId != null) {
                repository.update(record)
            } else {
                repository.create(record)
            }
            when (result) {
                is SaveResult.Saved -> {
                    form.value = RecordForm()
                    _events.tryEmit(RecordEvent.Saved)
                }

                is SaveResult.Rejected -> {
                    form.value = form.value.copy(
                        isSaving = false,
                        errorResIds = translate(result.errors, editing = editingId != null),
                    )
                }
            }
        }
    }

    fun requestDelete(record: CycleRecord) {
        pendingDelete.value = record
    }

    fun cancelDelete() {
        pendingDelete.value = null
    }

    fun confirmDelete() {
        // 与 save() 同一套双保险口径：VM 早返回 + 界面按钮在 isDeleting 时 disabled。
        val current = form.value
        if (current.isSaving || current.isDeleting) return
        val target = pendingDelete.value ?: return
        pendingDelete.value = null
        if (current.editingId == target.id) {
            form.value = RecordForm(isDeleting = true)
        } else {
            form.value = current.copy(isDeleting = true)
        }
        viewModelScope.launch {
            try {
                repository.delete(target.id)
            } finally {
                form.value = form.value.copy(isDeleting = false)
            }
        }
    }

    /** 从 [RecordUiState.Failed] 恢复：重建仓库订阅（见 [retryFlow] 的说明）。 */
    fun retry() {
        retryFlow.value += 1
    }

    /**
     * 回前台时调用：系统日期跨天则递增 [dayTrigger]，让 [buildState] 用新的
     * `nowProvider.today()` 重算「今天」；未跨天则不重订阅。
     */
    fun refreshToday() {
        if (isDayChanged()) dayTrigger.value += 1
    }

    private fun isDayChanged(): Boolean {
        val today = nowProvider.today()
        return (today != lastKnownDay).also { lastKnownDay = today }
    }

    /**
     * 校验错误 → 文案。
     *
     * 空列表表示「未写入、且没有可归因的校验错误」，共有两个来源，事实各自归位：
     * - `update`：未传 id、记录已被删除、或读取后被删（三条成因 + 并发前提见
     *   [com.xifei.cycle.domain.CycleRepository.update]，接口 KDoc 是唯一事实源）；
     *   编辑态据此提示「记录已被删除」并引导取消编辑；
     * - `create`：插入未拿到自增 id 的防御分支（当前 `onConflict = ABORT` 下不可达，
     *   改成 `IGNORE` 即立刻可达），见 [com.xifei.cycle.data.CycleRepositoryImpl.create]。
     *
     * 呈现决策（UI 层自己的责任，不外链）：空列表文案必须按 [editing] 分叉 ——
     * 新建态界面上**没有**「取消编辑」按钮，复用编辑态文案会指向一个不存在的操作。
     * 正确性不依赖「该分支当前不可达」这个前提。
     */
    private fun translate(errors: List<ValidationError>, editing: Boolean): List<Int> =
        if (errors.isEmpty()) {
            listOf(
                if (editing) {
                    R.string.record_error_missing_record
                } else {
                    R.string.record_error_save_failed
                },
            )
        } else {
            errors.map { it.labelRes() }.distinct()
        }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        fun factory(
            repository: CycleRepository,
            nowProvider: NowProvider,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { RecordViewModel(repository, nowProvider) }
        }
    }
}
