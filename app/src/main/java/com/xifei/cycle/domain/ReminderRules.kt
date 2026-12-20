package com.xifei.cycle.domain

/**
 * 经期提醒的可调参数与系统标识集中在这里。
 *
 * ## 为什么是 `object` + `const val`（与 [DailyLogRules] 同风格）
 * 这些值是**输入合法性的护栏 + 系统资源标识**，不是会随产品策略调整的算法参数：
 * 「最多提前 7 天」「0..23 点」是硬边界；[notificationId] / [alarmRequestCode] 一旦变化，
 * 旧版本已经注册的闹钟就再也取消不掉（cancel 依赖 PendingIntent 三要素完全一致）。
 * UI 需要读 [maxAdvanceDays] 画天数选择器，调度器需要读 [alarmWindowMillis]，
 * 校验器需要读同一份边界，因此做成无状态常量对象，读写双方共享同一个事实源。
 *
 * ## 命名约定（不要「规范化」成 MAX_ADVANCE_DAYS）
 * 成员名是小驼峰，因为它们是对外契约的一部分（UI 会直接写 `ReminderRules.maxAdvanceDays`），
 * 改名等于改公共 API —— 与 [DailyLogRules] 的理由完全相同。
 */
object ReminderRules {

    /** 提前天数下限。0 = 预测开始日当天提醒。 */
    const val minAdvanceDays: Int = 0

    /**
     * 提前天数上限。7 天的理由：预测本身是估算，提前太多天提醒只是在放大误差，
     * 而且「提前 7 天」已经足够覆盖大多数人的准备时间。超过 7 天按非法输入拒绝。
     */
    const val maxAdvanceDays: Int = 7

    /** 默认提醒小时：早上 9 点（不打扰睡眠，也不至于错过一整天）。 */
    const val defaultHour: Int = 9

    /** 默认提醒分钟。 */
    const val defaultMinute: Int = 0

    /**
     * 通知 id。固定单值：同一时刻只应存在一条经期提醒通知，
     * 重复 `notify` 是「替换」而不是「叠加」。改成按配置生成 id 会让旧通知永远留在栏里。
     */
    const val notificationId: Int = 1001

    /**
     * 闹钟 PendingIntent 的 requestCode。固定单值，**cancel 依赖它与 action、组件完全一致**，
     * 所以不要在调用点临时拼别的数字。
     */
    const val alarmRequestCode: Int = 2001

    /**
     * 非精确闹钟的允许窗口（毫秒）。15 分钟。
     *
     * 为什么要窗口而不是精确时刻：
     * - 「经期预计开始」不是秒级事件，晚 15 分钟提醒没有任何损失；
     * - 精确闹钟在 Android 12+ 起是一项**独立的系统特权权限**，需要用户在设置里单独授权，
     *   与「不联网、不索取额外权限」的产品约束直接冲突；
     * - 系统在省电模式下会把非精确闹钟批量对齐，窗口给了它合并的空间。
     */
    const val alarmWindowMillis: Long = 15 * 60 * 1000L
}
