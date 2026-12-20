package com.xifei.cycle.ui.record

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.ui.theme.XifeiCycleTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecordScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun restoring_same_entry_keeps_dates() {
        val repo = object : CycleRepository {
            override fun observeRecords() = flowOf(emptyList<CycleRecord>())
            override suspend fun records() = emptyList<CycleRecord>()
            override suspend fun create(record: CycleRecord) = error("unexpected save")
            override suspend fun update(record: CycleRecord) = error("unexpected edit")
            override suspend fun delete(id: Long) = error("unexpected delete")
        }
        val vm = RecordViewModel(repo, object : NowProvider {
            override fun today() = LocalDate(2026, 5, 9)
        })
        val restore = StateRestorationTester(compose)
        restore.setContent { XifeiCycleTheme { RecordScreen(vm, null, {}, {}) } }
        val start = LocalDate(2026, 5, 1)
        val end = LocalDate(2026, 5, 5)
        compose.runOnIdle {
            vm.setStartDate(start)
            vm.setEndDate(end)
        }
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            val form = (vm.uiState.value as RecordUiState.Ready).form
            assertEquals(start, form.startDate)
            assertEquals(end, form.endDate)
        }
    }
}
