package com.xifei.cycle.data

import com.xifei.cycle.data.content.CareTipsLoader
import com.xifei.cycle.domain.model.CareTipsFallbackReason
import com.xifei.cycle.domain.model.CyclePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * [CareTipsLoader] 的内容解析 / 降级测试。
 *
 * ## 为什么要 Robolectric（而不是纯 JUnit）
 * 解析器用的是 Android 内置的 `org.json`。普通 JVM 单测里 `org.json` 来自 android.jar，
 * 在 `isReturnDefaultValues = true` 下每个方法都返回默认值（`JSONObject(text)` 会返回
 * 一个空实现），解析结果没有意义。Robolectric 提供真实的 `org.json` 实现，
 * 这才是「内容文件解析」的真实验证环境。
 *
 * ## 为什么可以完全脱机
 * 构造参数是 `(String) -> InputStream`，测试直接喂字符串 / 抛异常的 lambda，
 * 不需要真实 asset 文件，也不需要 AssetManager。
 *
 * 最后一组用例仍然读**真实 asset**（`src/main/assets/care_tips.json`）：
 * 这是唯一能守住「发版时别把免责声明弄丢、别把四个阶段漏掉」的测试。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CareTipsLoaderTest {

    // ---------------------------------------------------------------- 正常解析

    @Test
    fun valid_json_is_loaded_with_every_top_level_field() {
        val state = loaderOf(VALID_JSON).load()

        val loaded = state as CareTipsState.Loaded
        val content = loaded.content
        assertEquals("2026.11.1", content.contentVersion)
        assertEquals(1, content.schemaVersion)
        assertEquals("zh-CN", content.locale)
        assertEquals("以上为一般健康信息，不构成医疗建议。", content.disclaimer)
        assertEquals(4, content.phases.size)
    }

    @Test
    fun phases_are_parsed_with_titles_and_tips() {
        val content = (loaderOf(VALID_JSON).load() as CareTipsState.Loaded).content

        assertEquals("经期", content.phases.getValue(CyclePhase.MENSTRUAL).title)
        assertEquals(listOf("经期建议一", "经期建议二"), content.phases.getValue(CyclePhase.MENSTRUAL).tips)
        assertEquals("卵泡期", content.phases.getValue(CyclePhase.FOLLICULAR).title)
        assertEquals(listOf("卵泡期建议"), content.phases.getValue(CyclePhase.FOLLICULAR).tips)
    }

    /** 返回的 Map 顺序必须是枚举声明顺序（界面遍历顺序因此与 JSON 书写顺序无关）。 */
    @Test
    fun phases_map_follows_enum_declaration_order_not_json_order() {
        // JSON 里故意倒序书写。
        val json = """
            {
              "content_version": "2026.11.1",
              "phases": {
                "LUTEAL": {"title": "黄体期", "tips": ["a"]},
                "OVULATION": {"title": "排卵期", "tips": ["b"]},
                "FOLLICULAR": {"title": "卵泡期", "tips": ["c"]},
                "MENTRUAL_TYPO": {"title": "拼错的阶段", "tips": ["d"]},
                "MENSTRUAL": {"title": "经期", "tips": ["e"]}
              }
            }
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals(CyclePhase.entries, content.phases.keys.toList())
        assertEquals("拼错的阶段名不得混入（4 个已知阶段 + 1 个未知键）", 4, content.phases.size)
    }

    /** 未知阶段名被忽略，而不是让整份内容失败。 */
    @Test
    fun unknown_phase_names_are_ignored_when_at_least_one_known_phase_exists() {
        val json = """
            {
              "content_version": "2026.11.1",
              "phases": {
                "MENSTRUAL": {"title": "经期", "tips": ["a"]},
                "SOME_FUTURE_PHASE": {"title": "未来阶段", "tips": ["b"]}
              }
            }
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals(1, content.phases.size)
        assertTrue(content.phases.containsKey(CyclePhase.MENSTRUAL))
    }

    /** 空白 tip 项被丢弃（一条空字符串的建议只会渲染成一个空行）。 */
    @Test
    fun blank_tips_are_dropped_from_the_list() {
        val json = """
            {
              "content_version": "2026.11.1",
              "phases": {
                "MENSTRUAL": {"title": "经期", "tips": ["  有内容  ", "", "   ", "第二条"]}
              }
            }
        """.trimIndent()

        val section = (loaderOf(json).load() as CareTipsState.Loaded).content.phases.getValue(CyclePhase.MENSTRUAL)

        assertEquals(listOf("有内容", "第二条"), section.tips)
    }

    // ---------------------------------------------------------------- 读取失败

    @Test
    fun io_failure_while_opening_the_stream_falls_back_to_asset_missing() {
        val state = CareTipsLoader { throw IOException("读不到 asset") }.load()

        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.ASSET_MISSING),
            state,
        )
    }

    @Test
    fun file_not_found_falls_back_to_asset_missing() {
        val state = CareTipsLoader { throw java.io.FileNotFoundException("care_tips.json") }.load()

        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.ASSET_MISSING),
            state,
        )
    }

    /** 读取**中途**失败（流已打开但读到一半抛异常）同样归为 ASSET_MISSING。 */
    @Test
    fun failure_while_reading_the_stream_falls_back_to_asset_missing() {
        val brokenStream = object : InputStream() {
            override fun read(): Int = throw IOException("读一半断了")
        }

        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.ASSET_MISSING),
            CareTipsLoader { brokenStream }.load(),
        )
    }

    /** 加载器请求的路径必须固定是 `care_tips.json`（改名等于所有设备读不到）。 */
    @Test
    fun loader_requests_the_documented_asset_name() {
        var requested: String? = null

        CareTipsLoader { path -> requested = path; ByteArrayInputStream(VALID_JSON.toByteArray()) }.load()

        assertEquals("care_tips.json", CareTipsLoader.ASSET_NAME)
        assertEquals(CareTipsLoader.ASSET_NAME, requested)
    }

    // ---------------------------------------------------------------- JSON 语法 / 根类型

    @Test
    fun truncated_json_falls_back_to_malformed_json() {
        val state = loaderOf("""{"content_version": "2026.11.1", "phases": {""").load()

        assertEquals(CareTipsState.Fallback(CareTipsFallbackReason.MALFORMED_JSON), state)
    }

    @Test
    fun raw_text_that_is_not_json_falls_back_to_malformed_json() {
        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.MALFORMED_JSON),
            loaderOf("这不是 JSON").load(),
        )
    }

    /** 根节点是数组：不是 `JSONObject` → MALFORMED_JSON（而不是「空内容」）。 */
    @Test
    fun json_array_root_falls_back_to_malformed_json() {
        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.MALFORMED_JSON),
            loaderOf("[]").load(),
        )
    }

    @Test
    fun json_string_root_falls_back_to_malformed_json() {
        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.MALFORMED_JSON),
            loaderOf("\"just a string\"").load(),
        )
    }

    @Test
    fun empty_file_falls_back_to_malformed_json() {
        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.MALFORMED_JSON),
            loaderOf("").load(),
        )
    }

    // ---------------------------------------------------------------- 空内容

    @Test
    fun missing_content_version_falls_back_to_empty_content() {
        val json = """{"phases": {"MENSTRUAL": {"title": "经期", "tips": ["a"]}}}"""

        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT),
            loaderOf(json).load(),
        )
    }

    @Test
    fun blank_content_version_falls_back_to_empty_content() {
        val json = """{"content_version": "   ", "phases": {"MENSTRUAL": {"title": "经期", "tips": ["a"]}}}"""

        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT),
            loaderOf(json).load(),
        )
    }

    @Test
    fun missing_phases_falls_back_to_empty_content() {
        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT),
            loaderOf("""{"content_version": "2026.11.1"}""").load(),
        )
    }

    @Test
    fun empty_phases_object_falls_back_to_empty_content() {
        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT),
            loaderOf("""{"content_version": "2026.11.1", "phases": {}}""").load(),
        )
    }

    /** phases 里全是未知阶段名 = 没有任何可展示内容。 */
    @Test
    fun phases_with_only_unknown_names_falls_back_to_empty_content() {
        val json = """
            {
              "content_version": "2026.11.1",
              "phases": {
                "PRE_MENSTRUAL": {"title": "未知", "tips": ["a"]},
                "POSTPARTUM": {"title": "未知", "tips": ["b"]}
              }
            }
        """.trimIndent()

        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT),
            loaderOf(json).load(),
        )
    }

    /** phases 不是对象（数组/字符串）也视为没有内容。 */
    @Test
    fun phases_of_wrong_type_falls_back_to_empty_content() {
        assertEquals(
            CareTipsState.Fallback(CareTipsFallbackReason.EMPTY_CONTENT),
            loaderOf("""{"content_version": "2026.11.1", "phases": ["MENSTRUAL"]}""").load(),
        )
    }

    // ---------------------------------------------------------------- 缺字段（局部降级）

    /** 某阶段缺 `tips` → 该 section 的 tips 为空列表，其余阶段正常，整体仍 Loaded。 */
    @Test
    fun section_without_tips_yields_empty_list_but_content_still_loads() {
        val json = """
            {
              "content_version": "2026.11.1",
              "phases": {
                "MENSTRUAL": {"title": "经期"},
                "FOLLICULAR": {"title": "卵泡期", "tips": ["a"]}
              }
            }
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals(emptyList<String>(), content.phases.getValue(CyclePhase.MENSTRUAL).tips)
        assertEquals(listOf("a"), content.phases.getValue(CyclePhase.FOLLICULAR).tips)
    }

    @Test
    fun section_without_title_yields_empty_title() {
        val json = """
            {"content_version": "2026.11.1", "phases": {"MENSTRUAL": {"tips": ["a"]}}}
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals("", content.phases.getValue(CyclePhase.MENSTRUAL).title)
    }

    /** `tips` 类型不对（不是数组）→ 空列表，不整体失败。 */
    @Test
    fun tips_of_wrong_type_yields_empty_list() {
        val json = """
            {"content_version": "2026.11.1", "phases": {"MENSTRUAL": {"title": "经期", "tips": "一条建议"}}}
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals(emptyList<String>(), content.phases.getValue(CyclePhase.MENSTRUAL).tips)
    }

    @Test
    fun missing_schema_version_defaults_to_zero() {
        val content = (loaderOf(VALID_JSON_WITHOUT_OPTIONALS).load() as CareTipsState.Loaded).content

        assertEquals(0, content.schemaVersion)
    }

    @Test
    fun missing_locale_defaults_to_zh_cn() {
        val content = (loaderOf(VALID_JSON_WITHOUT_OPTIONALS).load() as CareTipsState.Loaded).content

        assertEquals("zh-CN", content.locale)
    }

    @Test
    fun blank_locale_falls_back_to_zh_cn() {
        val json = """
            {"content_version": "2026.11.1", "locale": "   ", "phases": {"MENSTRUAL": {"title": "经期", "tips": ["a"]}}}
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals("zh-CN", content.locale)
    }

    @Test
    fun missing_disclaimer_yields_empty_string() {
        val content = (loaderOf(VALID_JSON_WITHOUT_OPTIONALS).load() as CareTipsState.Loaded).content

        assertEquals("", content.disclaimer)
    }

    // ---------------------------------------------------------------- 向前兼容

    /** 多余字段（顶层与阶段内）必须被忽略：新版本内容能被旧版本 app 读取。 */
    @Test
    fun unknown_extra_fields_are_ignored() {
        val json = """
            {
              "content_version": "2026.11.1",
              "schema_version": 2,
              "future_top_level_key": {"nested": [1, 2, 3]},
              "phases": {
                "MENSTRUAL": {
                  "title": "经期",
                  "tips": ["a"],
                  "future_section_key": "未知字段",
                  "icon": "drop"
                }
              }
            }
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals("2026.11.1", content.contentVersion)
        assertEquals(2, content.schemaVersion)
        assertEquals(listOf("a"), content.phases.getValue(CyclePhase.MENSTRUAL).tips)
    }

    /** 更高的 schema_version 不阻止解析（解析器只认字段名，不按版本分支）。 */
    @Test
    fun higher_schema_version_is_still_parsed() {
        val json = """
            {"content_version": "2027.1.1", "schema_version": 99, "phases": {"LUTEAL": {"title": "黄体期", "tips": ["a"]}}}
        """.trimIndent()

        val content = (loaderOf(json).load() as CareTipsState.Loaded).content

        assertEquals(99, content.schemaVersion)
        assertEquals(1, content.phases.size)
    }

    // ---------------------------------------------------------------- 编码

    /** 带 UTF-8 BOM 的文件必须能解析（某些编辑器/脚本会加 BOM，org.json 不认它）。 */
    @Test
    fun utf8_bom_is_stripped_before_parsing() {
        val withBom = "\uFEFF" + VALID_JSON

        val state = loaderOf(withBom).load()

        val content = (state as CareTipsState.Loaded).content
        assertEquals("2026.11.1", content.contentVersion)
        assertEquals(4, content.phases.size)
    }

    // ---------------------------------------------------------------- 真实 asset

    /**
     * 真实 asset 的内容契约（发版守门）：
     * 4 个阶段齐全、每阶段 ≥ 3 条建议、免责声明非空且含「不构成医疗建议」。
     *
     * 这条同时守住两件事：内容侧误删阶段时界面会少一块；免责声明被删掉是**合规问题**，
     * 不是「文案少一句」。
     */
    @Test
    fun real_asset_has_four_phases_with_tips_and_a_disclaimer() {
        val raw = realAssetFile().readText(Charsets.UTF_8)

        val content = (loaderOf(raw).load() as CareTipsState.Loaded).content

        assertEquals(4, content.phases.size)
        assertEquals(CyclePhase.entries, content.phases.keys.toList())
        content.phases.forEach { (phase, section) ->
            assertTrue("$phase 的 title 不能为空", section.title.isNotBlank())
            assertTrue("$phase 至少要有 3 条建议，实际 ${section.tips.size}", section.tips.size >= 3)
            assertTrue("$phase 的建议不能有空串", section.tips.none { it.isBlank() })
        }
        assertTrue("免责声明不能为空", content.disclaimer.isNotBlank())
        assertTrue(
            "免责声明必须包含「不构成医疗建议」，实际为：${content.disclaimer}",
            content.disclaimer.contains("不构成医疗建议"),
        )
        assertTrue("content_version 不能为空", content.contentVersion.isNotBlank())
    }

    // ---------------------------------------------------------------- 工具

    private fun loaderOf(json: String): CareTipsLoader =
        CareTipsLoader { ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)) }

    /**
     * 定位真实 asset 文件。Gradle 单测的工作目录是模块目录（`app/`），
     * 但也兼容从仓库根目录运行的情况 —— 两种都试，都找不到就明确失败（不静默跳过）。
     */
    private fun realAssetFile(): File {
        val candidates = listOf(
            File("src/main/assets/${CareTipsLoader.ASSET_NAME}"),
            File("app/src/main/assets/${CareTipsLoader.ASSET_NAME}"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "找不到真实 asset，尝试过：" +
                    candidates.joinToString { it.absolutePath },
            )
    }

    private companion object {

        /** 四个阶段齐全的合法内容（字段值刻意与真实 asset 不同，避免「只测了文件名」）。 */
        val VALID_JSON = """
            {
              "content_version": "2026.11.1",
              "schema_version": 1,
              "locale": "zh-CN",
              "disclaimer": "以上为一般健康信息，不构成医疗建议。",
              "phases": {
                "MENSTRUAL": {"title": "经期", "tips": ["经期建议一", "经期建议二"]},
                "FOLLICULAR": {"title": "卵泡期", "tips": ["卵泡期建议"]},
                "OVULATION": {"title": "排卵期", "tips": ["排卵期建议"]},
                "LUTEAL": {"title": "黄体期", "tips": ["黄体期建议"]}
              }
            }
        """.trimIndent()

        /** 只保留必需字段：用来验证 schema_version / locale / disclaimer 的默认值。 */
        val VALID_JSON_WITHOUT_OPTIONALS = """
            {
              "content_version": "2026.11.1",
              "phases": {"MENSTRUAL": {"title": "经期", "tips": ["a"]}}
            }
        """.trimIndent()
    }
}
