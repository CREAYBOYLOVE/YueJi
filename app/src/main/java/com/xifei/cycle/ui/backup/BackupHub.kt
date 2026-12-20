package com.xifei.cycle.ui.backup

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xifei.cycle.R
import com.xifei.cycle.data.AppContainer
import com.xifei.cycle.domain.DailyLogRepository

private const val TAB_EXPORT = 0
private const val TAB_IMPORT = 1
private const val TAB_SHARE = 2

/**
 * 「本地备份与分享」全屏目的地：一个 Hub 承载导出 / 导入 / 分享摘要三个分页。
 *
 * ViewModel 在这里统一创建（作用域跟随本目的地），三个分页各自展示自己的界面；
 * 当前页签用 [rememberSaveable] 保存，旋转与进程重建后回到原页签。
 * [BackHandler] 把系统返回键接回首页。
 *
 * 接入点只在 AppRoot 增加一行 `BackupHubScreen(...)`：所有备份相关代码都留在 ui/backup 包，
 * 不侵入阶段 1–3 的既有页面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupHubScreen(
    container: AppContainer,
    dailyLogs: DailyLogRepository,
    appContext: Context,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val backupViewModel: BackupViewModel = viewModel(
        factory = BackupViewModel.factory(container.backupService, appContext),
    )
    val importViewModel: ImportViewModel = viewModel(
        factory = ImportViewModel.factory(container.backupService, appContext),
    )
    val shareViewModel: ShareSummaryViewModel = viewModel(
        factory = ShareSummaryViewModel.factory(dailyLogs, container.nowProvider),
    )

    // 回前台时刷新分享摘要的统计区间右端，避免跨天后仍停留在进入页面那一天的「今天」。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        shareViewModel.refreshToday()
    }

    var tab by rememberSaveable { mutableIntStateOf(TAB_EXPORT) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.backup_hub_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    // 图标 + 文字标签「仅在本机」的语义由首页入口卡承载；这里用云划掉的图标
                    // 做无声强化，contentDescription 明确说明「不联网」。
                    Icon(
                        imageVector = Icons.Filled.CloudOff,
                        contentDescription = stringResource(R.string.home_backup_desc),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == TAB_EXPORT,
                    onClick = { tab = TAB_EXPORT },
                    // 导出=把本机数据取出存成文件 → 向下箭头（FileDownload）；
                    // 导入=把外部文件读进本机 → 向上箭头（FileUpload）。
                    icon = { Icon(Icons.Filled.FileDownload, contentDescription = null) },
                    text = { Text(stringResource(R.string.backup_tab_export)) },
                )
                Tab(
                    selected = tab == TAB_IMPORT,
                    onClick = { tab = TAB_IMPORT },
                    icon = { Icon(Icons.Filled.FileUpload, contentDescription = null) },
                    text = { Text(stringResource(R.string.backup_tab_import)) },
                )
                Tab(
                    selected = tab == TAB_SHARE,
                    onClick = { tab = TAB_SHARE },
                    icon = { Icon(Icons.Filled.CloudOff, contentDescription = null) },
                    text = { Text(stringResource(R.string.backup_tab_share)) },
                )
            }

            when (tab) {
                TAB_IMPORT -> ImportScreen(viewModel = importViewModel, modifier = Modifier.fillMaxSize())
                TAB_SHARE -> ShareSummaryScreen(viewModel = shareViewModel, modifier = Modifier.fillMaxSize())
                else -> BackupScreen(viewModel = backupViewModel, modifier = Modifier.fillMaxSize())
            }
        }
    }
}
