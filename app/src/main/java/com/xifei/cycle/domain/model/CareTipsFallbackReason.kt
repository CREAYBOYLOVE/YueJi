package com.xifei.cycle.domain.model

/**
 * 读取「注意事项」内容的失败原因。领域层只给枚举，文案由 UI 层翻译
 * （与 [ValidationError]、[DailyLogValidationError] 同一约定）。
 *
 * **失败不等于崩溃**：任何原因都只会让注意事项页显示一段兜底说明，
 * 其它功能（经期记录、每日记录、趋势）完全不受影响。
 */
enum class CareTipsFallbackReason {
    /** 读不到 asset：文件缺失，或读取过程中 IO 失败。 */
    ASSET_MISSING,

    /** 读到了，但不是合法 JSON（语法错误、被截断、根节点不是对象）。 */
    MALFORMED_JSON,

    /** JSON 合法，但没有可展示的内容：`content_version` 为空白、`phases` 缺失/为空、
     *  或 `phases` 里没有任何一个已知阶段。 */
    EMPTY_CONTENT,
}
