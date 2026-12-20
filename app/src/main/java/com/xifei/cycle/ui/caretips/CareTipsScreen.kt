package com.xifei.cycle.ui.caretips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.xifei.cycle.R
import com.xifei.cycle.data.CareTipsState
import com.xifei.cycle.domain.model.CareTipSection
import com.xifei.cycle.domain.model.CyclePhase
import com.xifei.cycle.ui.components.PhaseBadge
import com.xifei.cycle.ui.components.SectionCard
import com.xifei.cycle.ui.labels.labelRes
import com.xifei.cycle.ui.theme.Dimens

/**
 * 注意事项页（全屏目的地，从首页进入）。
 *
 * 三种输入状态：
 * - `null`：尚未加载 → 加载态，不白屏；
 * - [CareTipsState.Loaded]：阶段徽标（颜色 + 图标 + 文字三重冗余）+ 条目 + 内容版本号 +
 *   免责声明全文（视觉上与正文区分，且**不可折叠**）；
 * - [CareTipsState.Fallback]：如实说明回退原因 + 版本显示「未知」+ 3 条内置克制提示，
 *   宁可少说也不编造内容。
 *
 * 当前阶段来自首页的预测结果（`CyclePrediction.phaseOnReferenceDate`）。
 * 记录不足时该值为 null，此时改为展示各阶段的全部内容并明确说明原因，
 * 不会假装用户处于某个阶段。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CareTipsScreen(
    state: CareTipsState?,
    currentPhase: CyclePhase?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.caretips_title)) },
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = Dimens.SpaceLg,
                end = Dimens.SpaceLg,
                top = Dimens.SpaceSm,
                bottom = Dimens.SpaceXl,
            ),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
        ) {
            when (state) {
                null -> item(key = "caretips-loading") { LoadingBlock() }

                is CareTipsState.Loaded -> {
                    val content = state.content
                    item(key = "caretips-meta") {
                        MetaBlock(
                            currentPhase = currentPhase,
                            contentVersion = content.contentVersion,
                        )
                    }

                    // 当前阶段已知且内容里就有这一阶段 → 只显示这一阶段；
                    // 否则（阶段未知 / 内容缺这一段）显示全部阶段，并在顶部说明原因。
                    val phases = if (currentPhase != null && content.phases.containsKey(currentPhase)) {
                        listOf(currentPhase)
                    } else {
                        content.phases.keys.toList()
                    }
                    val showPhaseBadge = phases.size > 1
                    phases.forEach { phase ->
                        val section = content.phases[phase] ?: return@forEach
                        item(key = "caretips-section-${phase.name}") {
                            SectionCard(title = sectionTitle(phase = phase, section = section)) {
                                if (showPhaseBadge) {
                                    PhaseBadge(phase = phase)
                                }
                                TipsList(section = section)
                            }
                        }
                    }

                    item(key = "caretips-disclaimer") {
                        // 内容侧没给免责声明时退回应用中已有的同一句兜底文案，绝不显示空白块。
                        DisclaimerBlock(
                            text = content.disclaimer.ifBlank {
                                stringResource(R.string.home_disclaimer)
                            },
                        )
                    }
                }

                is CareTipsState.Fallback -> {
                    item(key = "caretips-fallback") {
                        FallbackBlock(state = state)
                    }
                    item(key = "caretips-builtin") {
                        BuiltinTipsBlock()
                    }
                    item(key = "caretips-fallback-disclaimer") {
                        // 内置内容没有随附声明的正文字段，这里如实使用应用中已有的同一句免责声明。
                        DisclaimerBlock(text = stringResource(R.string.home_disclaimer))
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingBlock() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.SpaceXxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMd),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
        Text(
            text = stringResource(R.string.caretips_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 顶部元信息：当前阶段徽标 + 内容版本号。版本号是「内容可追溯」的唯一凭据，必须显示。 */
@Composable
private fun MetaBlock(
    currentPhase: CyclePhase?,
    contentVersion: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            Text(
                text = stringResource(R.string.caretips_phase_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (currentPhase != null) {
                PhaseBadge(phase = currentPhase)
            }
        }
        if (currentPhase == null) {
            Text(
                text = stringResource(R.string.caretips_no_phase),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(R.string.caretips_version, contentVersion),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 阶段小标题。
 *
 * 内容侧的 `CareTipSection.title` 可能是空字符串（asset 缺字段），此时回退到本地化的
 * 阶段名（[labelRes]），绝不显示一个空标题的卡片。
 */
@Composable
private fun sectionTitle(phase: CyclePhase, section: CareTipSection): String =
    section.title.ifBlank { stringResource(phase.labelRes()) }

@Composable
private fun TipsList(section: CareTipSection) {
    if (section.tips.isEmpty()) {
        Text(
            text = stringResource(R.string.caretips_section_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    section.tips.forEach { tip ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Dimens.SpaceXs),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
        ) {
            // 项目符号用一个小圆点，而不是硬编码的字符，避免把排版符号写进代码或文案。
            Box(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .size(Dimens.SpaceXs)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant),
            )
            Text(
                text = tip,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * 免责声明：实心底色 + 描边 + 独立标题，与正文卡片视觉上区分开。
 *
 * 刻意**不做折叠**：折叠等于把声明藏起来，只有全文常驻才算真正告知。
 */
@Composable
private fun DisclaimerBlock(text: String) {
    val shape = RoundedCornerShape(Dimens.RadiusLg)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(Dimens.CardBorder, MaterialTheme.colorScheme.outline, shape)
            .padding(Dimens.SpaceLg),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        Text(
            text = stringResource(R.string.caretips_disclaimer_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 回退提示：标题 + **具体原因** + 版本「未知」。 */
@Composable
private fun FallbackBlock(state: CareTipsState.Fallback) {
    SectionCard(title = stringResource(R.string.caretips_fallback_title)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm)) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = null,
                modifier = Modifier.size(Dimens.IconSm),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(state.reason.labelRes()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = stringResource(
                R.string.caretips_version,
                stringResource(R.string.caretips_version_unknown),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 回退时的内置通用提示：3 条，措辞克制，不含任何诊断/用药/承诺。 */
@Composable
private fun BuiltinTipsBlock() {
    SectionCard {
        listOf(
            R.string.caretips_builtin_1,
            R.string.caretips_builtin_2,
            R.string.caretips_builtin_3,
        ).forEach { tipRes ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = Dimens.SpaceXs),
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .size(Dimens.SpaceXs)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant),
                )
                Text(
                    text = stringResource(tipRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
