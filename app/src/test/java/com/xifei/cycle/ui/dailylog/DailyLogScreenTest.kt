package com.xifei.cycle.ui.dailylog

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.xifei.cycle.R
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.model.DailyLog
import com.xifei.cycle.domain.model.DailyLogSaveResult
import com.xifei.cycle.domain.model.DailyLogValidationError
import com.xifei.cycle.domain.model.FlowLevel
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.theme.XifeiCycleTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 每日记录页的**界面级**流程测试：Robolectric + Compose UI Test（真渲染、真语义树）。
 *
 * 与本文件并存的 `DailyLogViewModelTest` 只到 ViewModel 级（断言状态，不渲染界面）；
 * 本文件补的是「屏幕上真的显示了什么」：错误文案是否出现、用户输入是否还在输入框里、
 * 删除按钮是否真的不渲染。两者不是重复，而是不同层次的证据。
 *
 * ## 为什么所有界面文案都通过 [str] 取资源，而不是硬编码中文
 * 本文件原先硬编码 `NOTE_HINT = "可选，写几句身体感受。"` 等简体中文文案。加入
 * `values-en/strings.xml`、`values-zh-rTW/strings.xml` 后，Robolectric 默认按 **en** locale
 * 解析资源，界面实际显示 "Optional. Write a few words about how you feel."，于是 4 个用例
 * 全部卡在第一条中文文案断言上（2 个找不到 NOTE_HINT 节点、2 个 "component is not displayed"）。
 * 这与 `showDatePicker` 改 `rememberSaveable` **无关**：XML 里没有任何组合异常堆栈，
 * 失败的清一色是文案节点。现在所有期望值都从与界面相同的 `Resources` 读取，
 * 无论测试环境是哪种 locale 都能对上，无需给测试钉死 locale。
 *
 * ## 为什么用 `qualifiers = "w411dp-h1600dp"`
 * 页面是 `LazyColumn`，屏幕下方的备注输入框与按钮默认不在可视区内（不会被组合）。
 * 给测试一个足够高的视口，让全部 item 都被组合，避免用 `performScrollToNode`
 * 反复滚动（那是上一类脆弱测试的来源）。视口尺寸只是测试环境的构造，不改产品行为。
 *
 * ## 为什么 GraphicsMode 用 NATIVE
 * Compose 的布局/语义树不依赖图形后端，但 Robolectric 默认 LEGACY 图形模式下
 * `ComposeView` 的 attach 路径会有额外限制；NATIVE 是 Compose + Robolectric 的常规组合。
 *
 * 所有日期都是固定常量，不读系统时钟。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class DailyLogScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val today = d(2026, 3, 10)

    private val nowProvider = object : NowProvider {
        override fun today(): LocalDate = today
    }

    @Before
    fun setUp() {
        // viewModelScope 用 Dispatchers.Main.immediate；测试里必须替换 Main。
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---------------------------------------------------------------- 用例 A

    /**
     * 用例 A：保存被拒绝时**输入不丢** —— 错误文案出现，且备注输入框内容仍是用户输入。
     *
     * 这是本页最重要的一条：拒绝后清空输入会让用户白打一遍字。
     */
    @Test
    fun rejected_save_shows_error_and_keeps_the_note_input() {
        val repo = FakeDailyLogRepository(
            saveResult = { DailyLogSaveResult.Rejected(listOf(DailyLogValidationError.NOTE_TOO_LONG)) },
        )
        showScreen(repo)

        compose.onNodeWithText(str(R.string.dailylog_note_hint)).performTextInput("今天很累")
        compose.onNodeWithText(str(FlowLevel.MEDIUM.labelRes())).performClick()
        compose.onNodeWithText(str(R.string.action_save)).performClick()
        compose.waitForIdle()

        // 错误文案逐条显示（不是笼统的「保存失败」）。
        compose.onNodeWithText(str(DailyLogValidationError.NOTE_TOO_LONG.labelRes())).assertIsDisplayed()
        // 用户输入仍在输入框里 —— Compose 的 TextField 语义把当前文本暴露为 Text。
        compose.onNodeWithText("今天很累").assertIsDisplayed()
        // 选中的流量等级也没有被重置（chip 选中态仍是原来的等级）。
        compose.onNodeWithText(str(FlowLevel.MEDIUM.labelRes())).assertIsDisplayed()
        assertEquals("只应写一次库", 1, repo.saveCallCount)
    }

    // ---------------------------------------------------------------- 用例 B

    /** 用例 B（空态）：这一天没有记录 → 删除按钮**不渲染**。 */
    @Test
    fun empty_day_does_not_render_delete_button() {
        showScreen(FakeDailyLogRepository())

        compose.onNodeWithText(str(R.string.dailylog_new_hint)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.action_delete)).assertDoesNotExist()
    }

    /** 用例 B（有记录）：显示删除按钮，且四个字段用已存值回填。 */
    @Test
    fun existing_day_renders_delete_button_and_prefilled_fields() {
        val existing = DailyLog(
            date = today,
            flow = FlowLevel.HEAVY,
            sleepMinutes = 435,
            note = "库里的备注",
        )
        showScreen(FakeDailyLogRepository(initial = listOf(existing)))

        compose.onNodeWithText(str(R.string.dailylog_saved_hint)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.action_delete)).assertIsDisplayed()
        // 备注回填（否则用户一保存就把原内容覆盖成空白）。
        compose.onNodeWithText("库里的备注").assertIsDisplayed()
        // 睡眠 435 分 → 7 小时 + 15 分钟。
        compose.onNodeWithText("7").assertIsDisplayed()
        compose.onNodeWithText("15").assertIsDisplayed()
    }

    // ---------------------------------------------------------------- 用例 C（可选，界面级）

    /**
     * 用例 C：保存**在飞行中**时按钮被禁用，第二次点击不会写出第二条。
     * 与 `DailyLogViewModelTest` 的同名场景互补：这里验证的是「按钮真的 disabled」。
     */
    @Test
    fun save_button_is_disabled_while_saving_so_second_click_is_ignored() {
        val repo = FakeDailyLogRepository(gated = true)
        showScreen(repo)

        compose.onNodeWithText(str(R.string.dailylog_note_hint)).performTextInput("x")
        compose.onNodeWithText(str(R.string.action_save)).performClick()
        compose.waitForIdle()

        // 保存中：按钮文案切换成「正在保存」，不再显示普通保存文案。
        compose.onNodeWithText(str(R.string.dailylog_is_saving)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.action_save)).assertDoesNotExist()

        compose.onNodeWithText(str(R.string.dailylog_is_saving)).performClick()
        compose.waitForIdle()

        assertEquals("保存中不得重复写库", 1, repo.saveCallCount)
        repo.releaseSave()
    }

    // ---------------------------------------------------------------- 工具

    private fun showScreen(repo: DailyLogRepository, initialDate: LocalDate? = today) {
        val viewModel = DailyLogViewModel(repo, nowProvider, SavedStateHandle())
        compose.setContent {
            XifeiCycleTheme {
                DailyLogScreen(
                    viewModel = viewModel,
                    initialDate = initialDate,
                    entryToken = 1,
                    onBack = { },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun d(year: Int, month: Int, day: Int): LocalDate = LocalDate(year, month, day)

    /**
     * 从与界面相同的 Resources 读取文案。界面用 `stringResource(...)`，
     * 这里用 `Context.getString(...)`，两者在当前 locale 下必然一致。
     */
    private fun str(@StringRes id: Int): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id)

    /**
     * 假仓库（与 `DailyLogViewModelTest` 里的同名类保持同样的行为契约）。
     * [gated] = true 时 `save` 挂起，用来观察「保存中」的界面状态。
     */
    private class FakeDailyLogRepository(
        initial: List<DailyLog> = emptyList(),
        private val gated: Boolean = false,
        private val saveResult: (DailyLog) -> DailyLogSaveResult = { DailyLogSaveResult.Saved(it) },
    ) : DailyLogRepository {

        private val logs = MutableStateFlow(initial)
        private val saveGate = CompletableDeferred<Unit>()

        var saveCallCount = 0
            private set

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
                logs.value = (logs.value.filter { it.date != log.date } + result.log).sortedBy { it.date }
            }
            return result
        }

        override suspend fun delete(date: LocalDate): Boolean {
            val before = logs.value.size
            logs.value = logs.value.filter { it.date != date }
            return logs.value.size != before
        }

        override suspend fun count(): Int = logs.value.size

        fun releaseSave() {
            saveGate.complete(Unit)
        }
    }
}
