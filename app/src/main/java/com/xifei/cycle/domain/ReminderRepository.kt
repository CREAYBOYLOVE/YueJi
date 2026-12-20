package com.xifei.cycle.domain

import com.xifei.cycle.domain.model.ReminderConfig
import com.xifei.cycle.domain.model.ReminderSaveResult
import com.xifei.cycle.domain.model.ReminderType
import kotlinx.coroutines.flow.Flow

/**
 * 提醒配置仓库。UI 与调度器只依赖本接口，不直接接触 Room / SQLCipher。
 *
 * ## 核心不变量（实现必须全部满足）
 * 1. **每种类型最多一行**：主键是 [ReminderType] 的 name，[save] 是整行覆盖，
 *    不可能出现「同一类型两条配置」而让调度器不知道该用哪个。
 * 2. **[save] 先校验后写入**：返回 [ReminderSaveResult.Rejected] 时**零写入**。
 *    [ReminderConfig.updatedAtEpochMillis] 由实现覆盖为写盘时刻，调用方传 `0L` 即可。
 * 3. **本仓库绝不修改经期历史或每日记录**：三张表在同一个加密库文件里，
 *    但没有业务需要跨表写，任何跨表写都是 bug。
 * 4. **不注入默认配置**：[observe] 发出的就是数据库真实内容，`null` 就是「用户从未设置」，
 *    不允许为了让界面好看而凭空补一条默认值（那会让「未配置」与「已配置」永远无法区分）。
 *
 * ## 与调度器的关系
 * 提醒的「什么时候响」不在这里算：[ReminderRepository] 只负责**存配置**，
 * 预测与日期推算在 `com.xifei.cycle.domain.impl.ReminderPlanner`（纯函数），
 * 系统闹钟的注册/取消在 `com.xifei.cycle.data.reminder.ReminderScheduler`。
 * 这样配置的持久化可以独立测试，日期逻辑也可以完全在 JVM 上测试。
 */
interface ReminderRepository {

    /**
     * 观察某一类型的配置。未配置时发出 `null`（**不是**发一条 `enabled = false` 的默认配置）。
     */
    fun observe(type: ReminderType = ReminderType.PERIOD_START): Flow<ReminderConfig?>

    /** 读取某一类型的配置；不存在返回 `null`。 */
    suspend fun get(type: ReminderType = ReminderType.PERIOD_START): ReminderConfig?

    /**
     * 保存配置（按类型整行覆盖）。
     *
     * 校验项见 [com.xifei.cycle.domain.model.ReminderValidationError]；
     * [ReminderSaveResult.Rejected] 一定带非空 `errors`，且不产生任何写入。
     */
    suspend fun save(config: ReminderConfig): ReminderSaveResult

    /**
     * 删除某一类型的配置（回到「用户从未设置」）。
     *
     * `true` = 确实删掉了一行；`false` = 本来就没有配置（不是失败）。
     * 与 [ReminderConfig.enabled] = false 的区别：关闭只是「暂不提醒」，删除是「忘掉这个设置」。
     */
    suspend fun clear(type: ReminderType = ReminderType.PERIOD_START): Boolean
}
