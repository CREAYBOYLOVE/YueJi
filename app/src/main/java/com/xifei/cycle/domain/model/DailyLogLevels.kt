package com.xifei.cycle.domain.model

/**
 * 经量等级。声明顺序即「由轻到重」的展示顺序，UI 可直接按 `entries` 渲染选择器，
 * 不要在界面层另写一份排序（两份顺序一旦漂移，用户看到的光标位置就会跳）。
 *
 * 注意：`null`（未记录）**不等于** `SPOTTING`（记录了「点滴出血」），两者在统计与
 * 展示上完全不同，见 [DailyLog] 的说明。
 */
enum class FlowLevel {
    /** 点滴出血。 */
    SPOTTING,

    /** 少量。 */
    LIGHT,

    /** 中等。 */
    MEDIUM,

    /** 大量。 */
    HEAVY,
}

/**
 * 疼痛等级。声明顺序由轻到重，理由同 [FlowLevel]。
 *
 * [NONE] 是**用户明确记录了「不痛」**，与 `null`（未记录）不是一回事：
 * 前者计入 `painCounts` 的样本，后者不计入任何分母。
 */
enum class PainLevel {
    /** 明确记录为不痛。 */
    NONE,

    /** 轻微。 */
    MILD,

    /** 中等。 */
    MODERATE,

    /** 严重。 */
    SEVERE,
}

/**
 * 情绪等级。声明顺序即展示顺序，理由同 [FlowLevel]。
 *
 * 本枚举只描述用户自评的**感受**，不含任何临床含义；`null` 表示当天未记录，
 * 不表示「情绪平稳」。
 */
enum class MoodLevel {
    /** 平静。 */
    CALM,

    /** 愉快。 */
    HAPPY,

    /** 易怒 / 烦躁。 */
    IRRITABLE,

    /** 焦虑。 */
    ANXIOUS,

    /** 低落。 */
    LOW,
}
