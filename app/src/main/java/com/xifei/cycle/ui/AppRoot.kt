package com.xifei.cycle.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xifei.cycle.R
import com.xifei.cycle.data.AppContainer
import com.xifei.cycle.data.CareTipsState
import com.xifei.cycle.data.StorageFailure
import com.xifei.cycle.data.StorageState
import com.xifei.cycle.data.reminder.ReminderPlanState
import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.DailyLogRepository
import com.xifei.cycle.ui.calendar.CalendarScreen
import com.xifei.cycle.ui.calendar.CalendarViewModel
import com.xifei.cycle.ui.backup.BackupHubScreen
import com.xifei.cycle.ui.caretips.CareTipsScreen
import com.xifei.cycle.ui.components.EmptyState
import com.xifei.cycle.ui.dailylog.DailyLogScreen
import com.xifei.cycle.ui.dailylog.DailyLogViewModel
import com.xifei.cycle.ui.home.HomeScreen
import com.xifei.cycle.ui.home.HomeUiState
import com.xifei.cycle.ui.home.HomeViewModel
import com.xifei.cycle.ui.labels.hintRes
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.record.RecordScreen
import com.xifei.cycle.ui.record.RecordViewModel
import com.xifei.cycle.ui.reminder.ReminderSettingsScreen
import com.xifei.cycle.ui.reminder.ReminderSettingsViewModel
import com.xifei.cycle.ui.settings.LanguageSettingsScreen
import com.xifei.cycle.ui.theme.Dimens
import com.xifei.cycle.ui.trends.TrendsScreen
import com.xifei.cycle.ui.trends.TrendsViewModel
import kotlinx.datetime.LocalDate

private const val TAB_HOME = 0
private const val TAB_CALENDAR = 1
private const val TAB_TRENDS = 2

/**
 * 手写路由的目的地。
 *
 * 刻意不引入 navigation 库（阶段 1 的约定延续到阶段 2/3）：全应用只有 3 个底部 tab 与
 * 6 个全屏目的地，用「一个枚举 + 一个 ISO 日期字符串」就足够，而且状态保存的行为
 * 完全可预期——不依赖任何第三方库的 SavedStateHandle 语义。
 */
private enum class Destination {
    TABS,
    RECORDS,
    DAILY_LOG,
    CARE_TIPS,
    REMINDER_SETTINGS,
    BACKUP,
    LANGUAGE_SETTINGS,
}

/**
 * 应用骨架。
 *
 * - 底部 tab：首页 / 日历 / 趋势，用 `rememberSaveable` 的 Int 保存；
 * - 全屏目的地：经期记录、每日记录、注意事项。目的地用**枚举的名字字符串**保存
 *   （String 是 Bundle 的天然友好类型，不依赖枚举的 Serializable 行为），
 *   附带的日期用 ISO 字符串保存，进程重建后回到同一目的地、同一日期；
 * - 系统返回键由各全屏目的地自己的 `BackHandler` 处理（页面拥有自己的返回语义），
 *   底部 tab 位置保存在 [ReadyRoot] 里，返回后仍在原来的 tab。
 *
 * 启动时只在这里触发一次 `ensureStorage()` / `ensureCareTips()`，
 * 其余页面拿到的一定是已经就绪的仓库。
 */
@Composable
fun AppRoot(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val storageState by container.storage.collectAsStateWithLifecycle()
    val careTipsState by container.careTips.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { container.ensureStorage() }
    LaunchedEffect(Unit) { container.ensureCareTips() }

    when (val storage = storageState) {
        null -> StorageLoading(modifier)
        is StorageState.Unavailable -> StorageUnavailable(failure = storage.failure, modifier = modifier)
        is StorageState.Ready -> ReadyRoot(
            container = container,
            repository = storage.repository,
            dailyLogs = storage.dailyLogs,
            careTips = careTipsState,
            modifier = modifier,
        )
    }
}

@Composable
private fun StorageLoading(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
        Text(
            text = stringResource(R.string.storage_loading_title),
            modifier = Modifier.padding(top = Dimens.SpaceLg),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.storage_loading_body),
            modifier = Modifier.padding(
                start = Dimens.SpaceXl,
                end = Dimens.SpaceXl,
                top = Dimens.SpaceSm,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 存储不可用页。
 *
 * 明确**不提供**任何「清空数据 / 重置」按钮：数据是用户自己的，
 * 自动删除比打不开危险得多。这里只解释原因并给出可执行的下一步。
 */
@Composable
private fun StorageUnavailable(
    failure: StorageFailure,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyState(
            icon = Icons.Filled.Lock,
            title = stringResource(R.string.storage_unavailable_title),
            description = stringResource(R.string.storage_unavailable_body),
        )
        Text(
            text = stringResource(failure.labelRes()),
            modifier = Modifier.padding(horizontal = Dimens.SpaceXl),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(failure.hintRes()),
            modifier = Modifier.padding(
                start = Dimens.SpaceXl,
                end = Dimens.SpaceXl,
                top = Dimens.SpaceSm,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ReadyRoot(
    container: AppContainer,
    repository: CycleRepository,
    dailyLogs: DailyLogRepository,
    careTips: CareTipsState?,
    modifier: Modifier = Modifier,
) {
    // ViewModel 用无框架的 viewModelFactory 构造，不引入 Hilt；
    // 存储一旦 Ready 其 repository 实例就不再变化，所以这里的工厂参数是稳定的。
    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.factory(
            repository = repository,
            calculator = container.calculator,
            nowProvider = container.nowProvider,
            dailyLogs = dailyLogs,
        ),
    )
    val calendarViewModel: CalendarViewModel = viewModel(
        factory = CalendarViewModel.factory(
            repository = repository,
            calculator = container.calculator,
            nowProvider = container.nowProvider,
            dailyLogs = dailyLogs,
        ),
    )
    val recordViewModel: RecordViewModel = viewModel(
        factory = RecordViewModel.factory(repository, container.nowProvider),
    )
    val dailyLogViewModel: DailyLogViewModel = viewModel(
        factory = DailyLogViewModel.factory(dailyLogs, container.nowProvider),
    )
    val trendsViewModel: TrendsViewModel = viewModel(
        factory = TrendsViewModel.factory(dailyLogs, container.nowProvider),
    )
    // 提醒设置页的 ViewModel：只依赖仓库与调度器，界面不直接碰 AlarmManager。
    //
    // 这里的 requireNotNull 是有依据的：`ReadyRoot` 只在 `StorageState.Ready` 分支里被组合，
    // 而 `AppContainer.ensureStorage` 在把 storage 置为 Ready 之前就把 reminderRepository
    // 赋好了（打不开库时 reminderDao 为 null 且 state 也不会是 Ready）。同理
    // `container.reminderScheduler` 要求存储就绪后才可访问。
    // 万一这条不变量被破坏，宁可当场失败也不要让界面显示一个编出来的「未设置」。
    val reminderRepository = requireNotNull(container.reminderRepository) {
        "存储已就绪，但提醒仓库为空：AppContainer 的契约被破坏"
    }
    val reminderViewModel: ReminderSettingsViewModel = viewModel(
        factory = ReminderSettingsViewModel.factory(
            repository = reminderRepository,
            scheduler = container.reminderScheduler,
        ),
    )

    // 回前台时刷新「今天」：从后台回来 / 解锁屏幕会触发 ON_RESUME，
    // 借此让首页预测 / 日历今天标记 / 趋势区间右端前移到新的日期，不再停在昨天。
    // 各 ViewModel 内部用 isDayChanged() 判断，未跨天时是空操作，不会无谓重订阅。
    // 刻意不引入常驻 timer：纯前台不中断地跨过午夜属于边界情况，不值得为它常驻一个 ticker。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        recordViewModel.refreshToday()
        homeViewModel.refreshToday()
        calendarViewModel.refreshToday()
        trendsViewModel.refreshToday()
    }

    // 备份/分享需要 cacheDir 做文件复制与 FileProvider：用 applicationContext，避免持有 Activity。
    val appContext = LocalContext.current.applicationContext

    var tabIndex by rememberSaveable { mutableStateOf(TAB_HOME) }
    var destinationName by rememberSaveable { mutableStateOf(Destination.TABS.name) }
    // 用 ISO 字符串保存日期，避免为 LocalDate 写自定义 Saver。
    var recordPrefillDate by rememberSaveable { mutableStateOf("") }
    var dailyLogDate by rememberSaveable { mutableStateOf("") }
    // 每日记录页的「入场令牌」：每真正导航一次就 +1，页面据此区分「重新进入」
    // 与「旋转/进程重建后的重放」。详细原因见 DailyLogViewModel.lastEntryToken。
    var dailyLogEntryToken by rememberSaveable { mutableStateOf(0) }

    // 首页状态在这里也要收集：注意事项页需要「当前阶段」，即使首页此刻不在组合里。
    val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val currentPhase = (homeState as? HomeUiState.Ready)?.prediction?.phaseOnReferenceDate

    // 首页「提醒」卡要显示**真实**的计划状态（权限缺失 / 预测不足 / 已开启…），
    // 直接读调度器的 StateFlow：它与提醒设置页看到的是同一个事实源，
    // 不会因为「设置页的仓库读失败」而让首页编一个状态出来。
    val reminderPlan: ReminderPlanState by
        container.reminderScheduler.planState().collectAsStateWithLifecycle()

    val destination = Destination.entries.firstOrNull { it.name == destinationName }
        ?: Destination.TABS

    val backToTabs: () -> Unit = { destinationName = Destination.TABS.name }

    when (destination) {
        Destination.RECORDS -> RecordScreen(
            viewModel = recordViewModel,
            initialStartDate = recordPrefillDate.toIsoLocalDateOrNull(),
            onBack = backToTabs,
            onRetry = recordViewModel::retry,
            modifier = modifier,
        )

        Destination.DAILY_LOG -> DailyLogScreen(
            viewModel = dailyLogViewModel,
            // 空字符串表示「今天」：由 ViewModel 用自己的 NowProvider 解析，
            // 界面层不持有「今天」的判断口径。
            initialDate = dailyLogDate.toIsoLocalDateOrNull(),
            entryToken = dailyLogEntryToken,
            onBack = backToTabs,
            modifier = modifier,
        )

        Destination.CARE_TIPS -> CareTipsScreen(
            state = careTips,
            currentPhase = currentPhase,
            onBack = backToTabs,
            modifier = modifier,
        )

        Destination.REMINDER_SETTINGS -> ReminderSettingsScreen(
            viewModel = reminderViewModel,
            onBack = backToTabs,
            modifier = modifier,
        )

        Destination.BACKUP -> BackupHubScreen(
            container = container,
            dailyLogs = dailyLogs,
            appContext = appContext,
            onBack = backToTabs,
            modifier = modifier,
        )

        Destination.LANGUAGE_SETTINGS -> LanguageSettingsScreen(
            onBack = backToTabs,
            modifier = modifier,
        )

        Destination.TABS -> Scaffold(
            modifier = modifier,
            bottomBar = {
                NavigationBar(containerColor = Color(0xFF072B76)) {
                    val tabColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.White,
                        selectedTextColor = Color.White,
                        indicatorColor = Color(0xFFCE1635),
                        unselectedIconColor = Color(0xFFB6D9FF),
                        unselectedTextColor = Color(0xFFB6D9FF),
                    )
                    NavigationBarItem(
                        colors = tabColors,
                        selected = tabIndex == TAB_HOME,
                        onClick = { tabIndex = TAB_HOME },
                        icon = {
                            Icon(imageVector = Icons.Filled.Home, contentDescription = null)
                        },
                        label = { Text(text = stringResource(R.string.tab_home)) },
                    )
                    NavigationBarItem(
                        colors = tabColors,
                        selected = tabIndex == TAB_CALENDAR,
                        onClick = { tabIndex = TAB_CALENDAR },
                        icon = {
                            Icon(imageVector = Icons.Filled.DateRange, contentDescription = null)
                        },
                        label = { Text(text = stringResource(R.string.tab_calendar)) },
                    )
                    NavigationBarItem(
                        colors = tabColors,
                        selected = tabIndex == TAB_TRENDS,
                        onClick = { tabIndex = TAB_TRENDS },
                        icon = {
                            Icon(imageVector = Icons.Filled.ShowChart, contentDescription = null)
                        },
                        label = { Text(text = stringResource(R.string.tab_trends)) },
                    )
                }
            },
        ) { innerPadding ->
            val contentModifier = Modifier.padding(innerPadding)
            when (tabIndex) {
                TAB_CALENDAR -> CalendarScreen(
                    viewModel = calendarViewModel,
                    onRecordFromDay = { date ->
                        recordPrefillDate = date.toString()
                        destinationName = Destination.RECORDS.name
                    },
                    onOpenDailyLog = { date ->
                        dailyLogDate = date.toString()
                        dailyLogEntryToken += 1
                        destinationName = Destination.DAILY_LOG.name
                    },
                    onRetry = calendarViewModel::retry,
                    modifier = contentModifier,
                )

                TAB_TRENDS -> TrendsScreen(
                    viewModel = trendsViewModel,
                    onRecordToday = {
                        dailyLogDate = ""
                        dailyLogEntryToken += 1
                        destinationName = Destination.DAILY_LOG.name
                    },
                    modifier = contentModifier,
                )

                else -> HomeScreen(
                    viewModel = homeViewModel,
                    onAddRecord = {
                        recordPrefillDate = ""
                        destinationName = Destination.RECORDS.name
                    },
                    onOpenRecords = {
                        recordPrefillDate = ""
                        destinationName = Destination.RECORDS.name
                    },
                    onOpenTodayLog = {
                        dailyLogDate = ""
                        dailyLogEntryToken += 1
                        destinationName = Destination.DAILY_LOG.name
                    },
                    onOpenCareTips = {
                        destinationName = Destination.CARE_TIPS.name
                    },
                    reminderPlan = reminderPlan,
                    onOpenReminder = {
                        destinationName = Destination.REMINDER_SETTINGS.name
                    },
                    onOpenBackup = {
                        destinationName = Destination.BACKUP.name
                    },
                    onOpenLanguage = {
                        destinationName = Destination.LANGUAGE_SETTINGS.name
                    },
                    onRetry = homeViewModel::retry,
                    modifier = contentModifier,
                )
            }
        }
    }
}

/** ISO 字符串 → LocalDate；空串或脏数据一律返回 null（调用方按「今天」处理）。 */
private fun String.toIsoLocalDateOrNull(): LocalDate? =
    takeIf { it.isNotEmpty() }?.let { iso -> runCatching { LocalDate.parse(iso) }.getOrNull() }
