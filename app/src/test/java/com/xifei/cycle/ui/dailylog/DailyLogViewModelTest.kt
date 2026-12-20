package com.xifei.cycle.ui.dailylog

import androidx.lifecycle.SavedStateHandle
import com.xifei.cycle.R
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.DailyLogSaveResult
import com.xifei.cycle.domain.model.DailyLogValidationError
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.domain.model.MoodLevel
import com.xifei.cycle.domain.model.PainLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [DailyLogViewModel] 的**流程级**测试：用假仓库驱动真实的 ViewModel，断言「保存被拒绝后
 * 输入不丢」「保存中不得重复写」「已有记录回填」「删除链路」等界面流程的**状态契约**。
 *
 * ## 明确的范围声明（不要把它当成 UI 已验证）
 * 本文件只做到 **ViewModel 级**，没有渲染 Compose 界面。也就是说它验证的是
 * 「界面拿到的 `uiState.draft` / `errorResIds` 是对的」，而**不是**「屏幕上真的显示了
 * 这段文字、输入框里真的是这段内容」。后者需要 `createComposeRule()` 的 UI 级测试
 * （见 `DailyLogScreenTest`，若该文件不存在则说明 UI 级验证未完成）。
 *
 * ## 为什么用 UnconfinedTestDispatcher 而不是 StandardTestDispatcher
 * 生产里 `viewModelScope` 用的是 `Dispatchers.Main.immediate`：`save()` 里
 * `viewModelScope.launch { ... isSaving = true ... }` 会**同步**执行到第一个挂起点。
 * 这正是「连点两次保存只写一次」的机制来源。StandardTestDispatcher 会把协程排队，
 * 连点两次都会通过 `isSaving` 检查 —— 那样测出来的就不是生产行为，而是一个测试人造的 bug。
 * 因此这里用 `UnconfinedTestDispatcher`（eager 执行）复现 `Main.immediate` 的时序。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DailyLogViewModelTest {

    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = UnconfinedTestDispatcher(scheduler)

    private val today = d(2026, 3, 10)

    private val nowProvider = object : NowProvider {
        override fun today(): LocalDate = today
    }

    @Before
    fun setUp() {
        // viewModelScope 依赖 Main；不替换会在构造 ViewModel 时抛「Module with the Main dispatcher had failed」。
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---------------------------------------------------------------- 初始状态

    @Test
    fun ready_state_starts_with_todays_blank_draft_and_no_delete() = runTest(dispatcher) {
        val viewModel = viewModel(FakeDailyLogRepository())

        collectState(viewModel)

        val state = viewModel.ready()
        assertEquals(today, state.date)
        assertEquals(today, state.today)
        assertNull(state.savedLog)
        assertTrue("草稿应为空白", state.draft.isPristine)
        assertFalse("没有记录时不应出现删除按钮", state.canDelete)
        assertTrue(state.canSave)
        assertEquals(emptyList<Int>(), state.errorResIds)
    }

    // ---------------------------------------------------------------- 保存被拒绝：输入不丢（核心用例）

    /** 用例 A（ViewModel 级）：仓库拒绝保存时，**全部输入原样保留**，错误按枚举翻译成文案 id。 */
    @Test
    fun rejected_save_keeps_every_input_and_shows_error() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(
            saveResult = { DailyLogSaveResult.Rejected(listOf(DailyLogValidationError.NOTE_TOO_LONG)) },
        )
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.selectFlow(FlowLevel.MEDIUM)
        viewModel.selectPain(PainLevel.MILD)
        viewModel.selectMood(MoodLevel.LOW)
        viewModel.setSleepHours("6")
        viewModel.setSleepMinutes("30")
        viewModel.setNote("今天很累，写了一句很长的备注")
        viewModel.save()

        val state = viewModel.ready()
        assertEquals("备注输入不得被清空", "今天很累，写了一句很长的备注", state.draft.note)
        assertEquals(FlowLevel.MEDIUM, state.draft.flow)
        assertEquals(PainLevel.MILD, state.draft.pain)
        assertEquals(MoodLevel.LOW, state.draft.mood)
        assertEquals("6", state.draft.sleepHoursText)
        assertEquals("30", state.draft.sleepMinutesText)
        assertEquals(
            listOf(R.string.dailylog_error_note_too_long),
            state.errorResIds,
        )
        assertEquals(1, repo.saveCallCount)
    }

    /** 保存被拒绝后 `isSaving` 必须复位，否则保存按钮会永久禁用。 */
    @Test
    fun rejected_save_resets_is_saving_and_allows_retry() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(
            saveResult = { DailyLogSaveResult.Rejected(listOf(DailyLogValidationError.EMPTY_ENTRY)) },
        )
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.save()

        val state = viewModel.ready()
        assertFalse(state.isSaving)
        assertTrue("按钮必须重新可用，用户才能改完再存一次", state.canSave)
        assertEquals(listOf(R.string.dailylog_error_empty_entry), state.errorResIds)

        // 第二次仍然被拒 → 不会因为「上一次的 isSaving 没复位」而静默不执行。
        viewModel.save()
        assertEquals(2, repo.saveCallCount)
    }

    /** 多条错误逐条翻译，顺序与校验器一致（不合并成一句「保存失败」）。 */
    @Test
    fun multiple_validation_errors_are_mapped_in_order() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(
            saveResult = {
                DailyLogSaveResult.Rejected(
                    listOf(
                        DailyLogValidationError.FUTURE_DATE,
                        DailyLogValidationError.NOTE_TOO_LONG,
                        DailyLogValidationError.SLEEP_OUT_OF_RANGE,
                    ),
                )
            },
        )
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setNote("x")
        viewModel.save()

        assertEquals(
            listOf(
                R.string.dailylog_error_future_date,
                R.string.dailylog_error_note_too_long,
                R.string.dailylog_error_sleep_out_of_range,
            ),
            viewModel.ready().errorResIds,
        )
    }

    /** 契约违反（Rejected 但 errors 为空）不能被当成成功：必须退化成通用失败文案。 */
    @Test
    fun rejected_with_empty_errors_falls_back_to_generic_save_failed() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(saveResult = { DailyLogSaveResult.Rejected(emptyList()) })
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setNote("x")
        viewModel.save()

        assertEquals(listOf(R.string.dailylog_error_save_failed), viewModel.ready().errorResIds)
    }

    /** 仓库抛异常时同样要落到「保存失败」，不能让异常冒到界面。 */
    @Test
    fun repository_exception_maps_to_generic_save_failed() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(saveResult = { throw IllegalStateException("磁盘满了") })
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setNote("x")
        viewModel.save()

        val state = viewModel.ready()
        assertEquals(listOf(R.string.dailylog_error_save_failed), state.errorResIds)
        assertFalse(state.isSaving)
        assertEquals("输入仍要保留，让用户能重试", "x", state.draft.note)
    }

    /** 保存成功：清空错误、`isSaving` 复位、发出一次性 Saved 事件。 */
    @Test
    fun successful_save_clears_errors_and_emits_saved_event() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository()
        val viewModel = viewModel(repo)
        collectState(viewModel)
        val events = mutableListOf<DailyLogEvent>()
        backgroundScope.launch { viewModel.events.collect { events += it } }

        viewModel.selectFlow(FlowLevel.LIGHT)
        viewModel.save()

        val state = viewModel.ready()
        assertFalse(state.isSaving)
        assertEquals(emptyList<Int>(), state.errorResIds)
        assertEquals(1, repo.saveCallCount)
        assertEquals(listOf<DailyLogEvent>(DailyLogEvent.Saved), events)
        // 保存后这一天的记录应出现在 savedLog 里（删除按钮据此出现）。
        assertEquals(FlowLevel.LIGHT, state.savedLog?.flow)
        assertTrue(state.canDelete)
    }

    // ---------------------------------------------------------------- 防重复写

    /**
     * 用例 C（ViewModel 级）：保存**在飞行中**时再次点击只调用一次 `save`。
     *
     * 用「门闩仓库」让第一次保存挂起，从而精确复现「第一笔还没写完，用户又点了一次」。
     */
    @Test
    fun second_save_while_first_is_in_flight_is_ignored() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(gated = true)
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setNote("x")
        viewModel.save()

        val inFlight = viewModel.ready()
        assertTrue("保存中按钮必须禁用", inFlight.isSaving)
        assertFalse(inFlight.canSave)

        // 连点第二下：必须被 isSaving 拦下，不再调用仓库。
        viewModel.save()
        assertEquals("保存中不得重复写库", 1, repo.saveCallCount)

        repo.releaseSave()
        val done = viewModel.ready()
        assertFalse(done.isSaving)
        assertTrue(done.canSave)
        assertEquals(1, repo.saveCallCount)
    }

    /** 保存中请求删除也要被拦下（两条写路径不能并发）。 */
    @Test
    fun delete_request_is_ignored_while_saving() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(gated = true)
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setNote("x")
        viewModel.save()
        viewModel.requestDelete()

        assertFalse("保存中不应弹出删除确认", viewModel.ready().showDeleteConfirm)

        repo.releaseSave()
    }

    // ---------------------------------------------------------------- 本地输入拦下

    /** 睡眠文本无法换算成合法分钟数时，在本地拦下，**不调用仓库**（复用同一文案）。 */
    @Test
    fun sleep_over_24_hours_is_blocked_locally_without_calling_repository() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository()
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setSleepHours("25")
        viewModel.save()

        assertEquals(
            listOf(R.string.dailylog_error_sleep_out_of_range),
            viewModel.ready().errorResIds,
        )
        assertEquals("根本构造不出 sleepMinutes，不应调用仓库", 0, repo.saveCallCount)
    }

    /** 小时 + 分钟要合并成一个分钟数交给仓库。 */
    @Test
    fun hours_and_minutes_text_are_combined_into_minutes() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository()
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setSleepHours("7")
        viewModel.setSleepMinutes("15")
        viewModel.save()

        assertEquals(435, repo.savedLogs.single().sleepMinutes)
    }

    /** 空文本 = 未记录（null），不是 0。 */
    @Test
    fun empty_sleep_text_is_sent_as_null_not_zero() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository()
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setSleepHours("")
        viewModel.setSleepMinutes("")
        viewModel.setNote("只写了备注")
        viewModel.save()

        assertNull(repo.savedLogs.single().sleepMinutes)
    }

    /** 纯空白备注按「未写」提交（null），不让一个空格变成一条记录。 */
    @Test
    fun blank_note_is_sent_as_null() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository()
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.selectFlow(FlowLevel.LIGHT)
        viewModel.setNote("   ")
        viewModel.save()

        assertNull(repo.savedLogs.single().note)
    }

    /** 非数字字符被过滤（`digitsOnly`），用户敲 "7h" 只会留下 "7"。 */
    @Test
    fun non_digit_characters_are_stripped_from_sleep_input() = runTest(dispatcher) {
        val viewModel = viewModel(FakeDailyLogRepository())
        collectState(viewModel)

        viewModel.setSleepHours("7h")
        viewModel.setSleepMinutes("1 5")

        assertEquals("7", viewModel.ready().draft.sleepHoursText)
        assertEquals("15", viewModel.ready().draft.sleepMinutesText)
    }

    // ---------------------------------------------------------------- 已有记录回填

    /** 进入「已有记录」的日期 → 字段必须回填，删除按钮出现（否则一保存就覆盖原内容）。 */
    @Test
    fun enter_seeds_draft_from_existing_record() = runTest(dispatcher) {
        val existing = DailyLog(
            date = today,
            flow = FlowLevel.HEAVY,
            pain = PainLevel.MODERATE,
            mood = MoodLevel.IRRITABLE,
            sleepMinutes = 435,
            note = "已存在的记录",
        )
        val viewModel = viewModel(FakeDailyLogRepository(initial = listOf(existing)))
        collectState(viewModel)

        viewModel.enter(initialDate = today, entryToken = 1)

        val state = viewModel.ready()
        assertEquals(FlowLevel.HEAVY, state.draft.flow)
        assertEquals(PainLevel.MODERATE, state.draft.pain)
        assertEquals(MoodLevel.IRRITABLE, state.draft.mood)
        assertEquals("7", state.draft.sleepHoursText)
        assertEquals("15", state.draft.sleepMinutesText)
        assertEquals("已存在的记录", state.draft.note)
        assertTrue("已有记录时必须能删除", state.canDelete)
    }

    /** 整小时睡眠（435 → 7h15；420 → 7h 且分钟框留空，不能显示 "0"）。 */
    @Test
    fun whole_hour_sleep_leaves_minute_field_empty() = runTest(dispatcher) {
        val viewModel = viewModel(
            FakeDailyLogRepository(
                initial = listOf(DailyLog(date = today, sleepMinutes = 420)),
            ),
        )
        collectState(viewModel)

        viewModel.enter(initialDate = today, entryToken = 1)

        assertEquals("7", viewModel.ready().draft.sleepHoursText)
        assertEquals("", viewModel.ready().draft.sleepMinutesText)
    }

    /** 同一入场令牌重复调用（重组/旋转）不得覆盖用户已经改过的内容。 */
    @Test
    fun repeated_enter_with_same_token_keeps_user_input() = runTest(dispatcher) {
        val viewModel = viewModel(
            FakeDailyLogRepository(initial = listOf(DailyLog(date = today, note = "库里的"))),
        )
        collectState(viewModel)

        viewModel.enter(initialDate = today, entryToken = 1)
        viewModel.setNote("用户改过的")

        viewModel.enter(initialDate = today, entryToken = 1)

        assertEquals("用户改过的", viewModel.ready().draft.note)
    }

    /** 空白草稿进入时若用户已经动手，回填不得覆盖（双重判据里的 isPristine）。 */
    @Test
    fun seeding_does_not_overwrite_non_pristine_draft() = runTest(dispatcher) {
        val viewModel = viewModel(
            FakeDailyLogRepository(initial = listOf(DailyLog(date = today, note = "库里的"))),
        )
        collectState(viewModel)

        viewModel.setNote("先输入的")
        viewModel.enter(initialDate = today, entryToken = 1)

        assertEquals("先输入的", viewModel.ready().draft.note)
    }

    /** 换到另一个有记录的日期：日期变化、草稿清空、再用那天的值回填。 */
    @Test
    fun changing_date_loads_that_days_record() = runTest(dispatcher) {
        val otherDay = d(2026, 3, 5)
        val viewModel = viewModel(
            FakeDailyLogRepository(
                initial = listOf(DailyLog(date = otherDay, mood = MoodLevel.HAPPY, note = "3/5")),
            ),
        )
        collectState(viewModel)

        viewModel.setDate(otherDay)

        val state = viewModel.ready()
        assertEquals(otherDay, state.date)
        assertEquals(MoodLevel.HAPPY, state.draft.mood)
        assertEquals("3/5", state.draft.note)
    }

    /** 未来日期在 ViewModel 层就被夹到今天（与 DatePicker 的禁止范围一致）。 */
    @Test
    fun future_date_is_clamped_to_today() = runTest(dispatcher) {
        val viewModel = viewModel(FakeDailyLogRepository())
        collectState(viewModel)

        // 先切到一个合法的过去日期，否则「初始已经是今天」会让 this 分支不可达。
        viewModel.setDate(d(2026, 3, 5))
        assertEquals(d(2026, 3, 5), viewModel.ready().date)

        viewModel.setDate(d(2026, 4, 1))

        assertEquals(today, viewModel.ready().date)
    }

    // ---------------------------------------------------------------- 删除

    @Test
    fun confirm_delete_removes_record_and_emits_deleted_event() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(initial = listOf(DailyLog(date = today, flow = FlowLevel.LIGHT)))
        val viewModel = viewModel(repo)
        collectState(viewModel)
        val events = mutableListOf<DailyLogEvent>()
        backgroundScope.launch { viewModel.events.collect { events += it } }
        viewModel.enter(initialDate = today, entryToken = 1)

        viewModel.requestDelete()
        assertTrue("必须先弹二次确认", viewModel.ready().showDeleteConfirm)
        assertEquals("确认前不得删库", 0, repo.deleteCallCount)

        viewModel.confirmDelete()

        assertEquals(1, repo.deleteCallCount)
        assertEquals(today, repo.deletedDates.single())
        assertEquals(listOf<DailyLogEvent>(DailyLogEvent.Deleted), events)
        val state = viewModel.ready()
        assertNull("删完这一天就没有记录了", state.savedLog)
        assertFalse(state.canDelete)
        assertTrue("草稿清空", state.draft.isPristine)
    }

    @Test
    fun cancel_delete_keeps_record() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(initial = listOf(DailyLog(date = today, flow = FlowLevel.LIGHT)))
        val viewModel = viewModel(repo)
        collectState(viewModel)
        viewModel.enter(initialDate = today, entryToken = 1)

        viewModel.requestDelete()
        viewModel.cancelDelete()

        assertFalse(viewModel.ready().showDeleteConfirm)
        assertEquals(0, repo.deleteCallCount)
        assertTrue(viewModel.ready().canDelete)
    }

    /** 删除失败：错误文案要落到 `dailylog_error_delete_failed`，`isDeleting` 复位。 */
    @Test
    fun delete_failure_maps_to_delete_failed_and_resets_flag() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(
            initial = listOf(DailyLog(date = today, flow = FlowLevel.LIGHT)),
            failDelete = true,
        )
        val viewModel = viewModel(repo)
        collectState(viewModel)
        viewModel.enter(initialDate = today, entryToken = 1)

        viewModel.requestDelete()
        viewModel.confirmDelete()

        val state = viewModel.ready()
        assertEquals(listOf(R.string.dailylog_error_delete_failed), state.errorResIds)
        assertFalse(state.isDeleting)
    }

    // ---------------------------------------------------------------- 错误清理

    /** 用户一动手就清掉上一次的保存错误，避免旧错误一直挂在界面上。 */
    @Test
    fun editing_after_a_rejection_clears_the_old_error() = runTest(dispatcher) {
        val repo = FakeDailyLogRepository(
            saveResult = { DailyLogSaveResult.Rejected(listOf(DailyLogValidationError.EMPTY_ENTRY)) },
        )
        val viewModel = viewModel(repo)
        collectState(viewModel)

        viewModel.setNote("x")
        viewModel.save()
        assertEquals(1, viewModel.ready().errorResIds.size)

        viewModel.setNote("y")

        assertEquals(emptyList<Int>(), viewModel.ready().errorResIds)
    }

    // ---------------------------------------------------------------- 工具

    private fun viewModel(repo: DailyLogRepository): DailyLogViewModel =
        DailyLogViewModel(repo, nowProvider, SavedStateHandle())

    /** `stateIn(WhileSubscribed)` 需要真实订阅才会开始计算状态，否则永远停在 Loading。 */
    private fun TestScope.collectState(viewModel: DailyLogViewModel) {
        backgroundScope.launch { viewModel.uiState.collect { } }
    }

    private fun DailyLogViewModel.ready(): DailyLogUiState.Ready =
        uiState.value as DailyLogUiState.Ready

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)

    /**
     * 假仓库：内存列表 + 可编排的保存结果。
     *
     * [gated] = true 时 `save` 会挂起在 [saveGate] 上，用来复现「保存还没写完，用户又点了一次」。
     * 它同时记录调用次数，让「不得重复写」这条断言可观测。
     */
    private class FakeDailyLogRepository(
        initial: List<DailyLog> = emptyList(),
        private val gated: Boolean = false,
        private val failDelete: Boolean = false,
        private val saveResult: (DailyLog) -> DailyLogSaveResult = { DailyLogSaveResult.Saved(it) },
    ) : DailyLogRepository {

        private val logs = MutableStateFlow(initial)
        private val saveGate = CompletableDeferred<Unit>()

        var saveCallCount = 0
            private set
        var deleteCallCount = 0
            private set
        val savedLogs = mutableListOf<DailyLog>()
        val deletedDates = mutableListOf<LocalDate>()

        override fun observeAll(): Flow<List<DailyLog>> = logs

        override fun observeBetween(from: LocalDate, to: LocalDate): Flow<List<DailyLog>> =
            logs.map { list -> list.filter { it.date >= from && it.date <= to } }

        override suspend fun get(date: LocalDate): DailyLog? =
            logs.value.firstOrNull { it.date == date }

        override suspend fun save(log: DailyLog): DailyLogSaveResult {
            saveCallCount += 1
            if (gated) saveGate.await()
            val result = saveResult(log)
            if (result is DailyLogSaveResult.Saved) {
                savedLogs += log
                logs.value = (logs.value.filter { it.date != log.date } + result.log).sortedBy { it.date }
            }
            return result
        }

        override suspend fun delete(date: LocalDate): Boolean {
            deleteCallCount += 1
            deletedDates += date
            if (failDelete) throw IllegalStateException("删除失败")
            val before = logs.value.size
            logs.value = logs.value.filter { it.date != date }
            return logs.value.size != before
        }

        override suspend fun count(): Int = logs.value.size

        /** 放行被门闩挂起的保存。 */
        fun releaseSave() {
            saveGate.complete(Unit)
        }
    }
}
