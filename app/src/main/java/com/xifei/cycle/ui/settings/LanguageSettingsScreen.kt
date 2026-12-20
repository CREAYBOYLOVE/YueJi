package com.xifei.cycle.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.xifei.cycle.R
import com.xifei.cycle.data.AppLocale
import com.xifei.cycle.data.LocaleRepository
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.theme.Dimens

/**
 * 语言设置页（全屏目的地，从首页「语言」卡进入）。
 *
 * 四个单选项与 [AppLocale] 一一对应。点击选项后：
 * 1. 同步写盘（[LocaleRepository.save] 用 commit）；
 * 2. `activity.recreate()` 让 [MainActivity.attachBaseContext] 用新配置重新创建 Resources，
 *    于是所有 `stringResource` 立刻换成新语言，无需重启进程。
 *
 * 「当前：…」读的是 SharedPreferences 中的持久值而不是 Compose 状态：这样即使
 * `recreate()` 被系统延迟，回到页面时看到的仍是真正生效的偏好。
 * 旋转/进程重建后 destinationName 由 rememberSaveable 保留，仍然停在本页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val repository = remember(context.applicationContext) { LocaleRepository(context) }
    var selected by remember { mutableStateOf(repository.current()) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.language_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(
                    start = Dimens.SpaceLg,
                    end = Dimens.SpaceLg,
                    top = Dimens.SpaceSm,
                    bottom = Dimens.SpaceXl,
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
        ) {
            SectionCard(title = stringResource(R.string.language_settings_title)) {
                Text(
                    text = stringResource(R.string.language_settings_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.language_current, stringResource(selected.labelRes())),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            SectionCard {
                Column(modifier = Modifier.selectableGroup()) {
                    AppLocale.entries.forEach { locale ->
                        val label = stringResource(locale.labelRes())
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Dimens.MinTouchTarget)
                                .selectable(
                                    selected = selected == locale,
                                    onClick = {
                                        repository.save(locale)
                                        selected = locale
                                        context.findActivity()?.recreate()
                                    },
                                    role = Role.RadioButton,
                                )
                                .padding(vertical = Dimens.SpaceXs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
                        ) {
                            RadioButton(selected = selected == locale, onClick = null)
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppLocale.labelRes(): Int = when (this) {
    AppLocale.SYSTEM -> R.string.language_option_system
    AppLocale.ZH_CN -> R.string.language_option_zh_cn
    AppLocale.EN -> R.string.language_option_en
    AppLocale.ZH_TW -> R.string.language_option_zh_tw
}

/** 从 Compose 的 Context 里取宿主 Activity；找不到时只保存偏好，不强行重建。 */
private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
