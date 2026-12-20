package com.xifei.cycle.data.content

import android.content.res.AssetManager
import com.xifei.cycle.data.CareTipsState
import com.xifei.cycle.domain.model.CareTipSection
import com.xifei.cycle.domain.model.CareTipsContent
import com.xifei.cycle.domain.model.CareTipsFallbackReason
import com.xifei.cycle.domain.model.CyclePhase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.InputStream

/**
 * `assets/care_tips.json` 的解析器。用 Android 内置的 `org.json`，不引入任何第三方 JSON 依赖。
 *
 * ## 为什么构造参数是「打开 asset 的函数」而不是 `Context`
 * 类里只依赖 `(String) -> InputStream`：JVM 单元测试可以直接喂一个
 * `ByteArrayInputStream`，不需要 Robolectric，也不需要真实 asset 文件。
 * [AssetManager] 的重载构造只是给生产代码用的便利入口。
 *
 * ## 容错优先级（本类的全部职责就是「绝不因为内容文件而崩溃」）
 * 内容文件是随包分发的静态资源，**不参与任何用户数据**，最坏的失败也只是一段提示
 * 显示不出来。因此：
 * - 文件缺失 / 读不出来 → [CareTipsFallbackReason.ASSET_MISSING]；
 * - 不是合法 JSON       → [CareTipsFallbackReason.MALFORMED_JSON]；
 * - JSON 合法但没内容   → [CareTipsFallbackReason.EMPTY_CONTENT]；
 * - 单个阶段缺失       → **跳过该阶段**，其余阶段照常返回（不整体失败）；
 * - 单个字段缺失/类型不对 → 用默认值（`schema_version` = 0、`locale` = "zh-CN"、
 *   `tips` = 空列表、`title` = ""）；
 * - 多余字段           → 忽略（向前兼容：新版本内容可以被旧版本 app 读取）。
 *
 * 任何异常都不允许逃出 [load]。这里只兜 [Exception]（JSON/IO/编码），**不兜**
 * `Throwable`：`OutOfMemoryError` 之类的 `Error` 不该被当成「内容缺失」吞掉，
 * 那会掩盖真正的资源问题。
 *
 * ## 未做的事（有意）
 * - **不内置兜底文案**：降级只给原因枚举，文案由界面决定。内容层自己编一段
 *   「健康建议」当兜底，等于在代码里塞医疗信息，是必须避免的。
 * - **不按 schemaVersion 分支解析**：见 [CareTipsContent.schemaVersion] 的说明。
 */
class CareTipsLoader(
    private val openAsset: (String) -> InputStream,
) {

    /** 生产代码入口：从 APK 的 assets 读取。 */
    constructor(assets: AssetManager) : this({ path -> assets.open(path) })

    /**
     * 读取并解析。**不抛异常**，失败一律返回 [CareTipsState.Fallback]。
     *
     * 阻塞式 IO：调用方负责放到 IO 线程（见 `AppContainer.ensureCareTips`）。
     */
    fun load(): CareTipsState {
        val raw = try {
            openAsset(ASSET_NAME).use { it.readBytes() }
        } catch (e: Exception) {
            // FileNotFoundException / IOException / 其它读取失败都归为「asset 不可用」。
            // 这里不区分「文件不存在」和「读取中途失败」：对用户而言都是「这段内容没有」。
            return CareTipsState.Fallback(CareTipsFallbackReason.ASSET_MISSING)
        }

        // 去掉 UTF-8 BOM：某些编辑器/脚本生成的 JSON 会带 BOM，org.json 不认它，
        // 会以「不是合法 JSON」失败 —— 而内容其实是好的。这是纯防御，不影响正常文件。
        val text = raw.toString(Charsets.UTF_8).removePrefix("\uFEFF")

        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return CareTipsState.Fallback(CareTipsFallbackReason.MALFORMED_JSON)
        }

        // content_version 是「这份内容存在」的最小证据：空白就当没有内容。
        val contentVersion = root.optString(KEY_CONTENT_VERSION, "").trim()
        if (contentVersion.isEmpty()) {
            return CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT)
        }

        // phases 缺失 / 不是对象 / 空对象 —— 都没有可展示的阶段内容。
        val phasesObject = root.optJSONObject(KEY_PHASES)
        if (phasesObject == null || phasesObject.length() == 0) {
            return CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT)
        }

        val phases = parsePhases(phasesObject)
        // asset 里四个阶段全是未知键（例如内容侧改了阶段名）时，同样等于「没有内容」。
        if (phases.isEmpty()) {
            return CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT)
        }

        return CareTipsState.Loaded(
            CareTipsContent(
                contentVersion = contentVersion,
                // optInt 在缺失或无法解析时返回默认值，不会抛异常。
                schemaVersion = root.optInt(KEY_SCHEMA_VERSION, DEFAULT_SCHEMA_VERSION),
                locale = root.optString(KEY_LOCALE, DEFAULT_LOCALE).trim().ifEmpty { DEFAULT_LOCALE },
                disclaimer = root.optString(KEY_DISCLAIMER, "").trim(),
                phases = phases,
            ),
        )
    }

    /**
     * 只解析**已知枚举项**：遍历 [CyclePhase] 而不是遍历 JSON 的键。
     * 这样新增/未知的阶段键会被自然忽略，且返回的 Map 顺序恒为枚举声明顺序
     * （界面遍历顺序因此稳定，不依赖 JSON 里的书写顺序）。
     */
    private fun parsePhases(phasesObject: JSONObject): Map<CyclePhase, CareTipSection> {
        // 用 LinkedHashMap（而不是 buildMap + lambda）：这里是普通 for 循环，
        // 需要 `continue` 跳过缺失阶段，而 `continue` 在 lambda 里是非局部控制流，
        // Kotlin 2.2 仍需编译期 flag 才能用 —— 不能靠它。
        val result = LinkedHashMap<CyclePhase, CareTipSection>(CyclePhase.entries.size)
        for (phase in CyclePhase.entries) {
            // 该阶段缺失或不是对象 → 不放进 Map（而不是放一个空 Section）。
            // 语义差别很重要：键不存在 = 「这份内容没有这个阶段」，
            // 空 Section = 「有这个阶段但一个字都没有」。前者界面不必渲染卡片。
            val sectionObject = phasesObject.optJSONObject(phase.name) ?: continue
            result[phase] = parseSection(sectionObject)
        }
        return result
    }

    private fun parseSection(sectionObject: JSONObject): CareTipSection {
        val title = sectionObject.optString(KEY_TITLE, "").trim()

        val tipsArray = sectionObject.optJSONArray(KEY_TIPS)
        val tips = if (tipsArray == null) {
            // 缺字段或类型不对：空列表，不是错误。
            emptyList()
        } else {
            parseTips(tipsArray)
        }

        return CareTipSection(title = title, tips = tips)
    }

    /** 逐条取字符串并 trim；空白项丢弃（一条空字符串的「建议」只会渲染成一个空行）。 */
    private fun parseTips(tipsArray: JSONArray): List<String> = buildList {
        for (index in 0 until tipsArray.length()) {
            // optString 对 null 元素/非字符串元素返回默认值，不会抛异常。
            val tip = tipsArray.optString(index, "").trim()
            if (tip.isNotEmpty()) {
                add(tip)
            }
        }
    }

    companion object {
        /** asset 路径。改名等于所有设备上都读不到（会走 ASSET_MISSING），固定不变。 */
        const val ASSET_NAME: String = "care_tips.json"

        private const val KEY_CONTENT_VERSION = "content_version"
        private const val KEY_SCHEMA_VERSION = "schema_version"
        private const val KEY_LOCALE = "locale"
        private const val KEY_DISCLAIMER = "disclaimer"
        private const val KEY_PHASES = "phases"
        private const val KEY_TITLE = "title"
        private const val KEY_TIPS = "tips"

        /** 缺失时的默认结构版本。0 明确表示「文件里没写」，不是「第 0 版结构」。 */
        private const val DEFAULT_SCHEMA_VERSION = 0

        /** 唯一支持的语言。缺失时按它兜底。 */
        private const val DEFAULT_LOCALE = "zh-CN"
    }
}
