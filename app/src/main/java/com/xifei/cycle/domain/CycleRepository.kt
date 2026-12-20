package com.xifei.cycle.domain

import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.SaveResult
import kotlinx.coroutines.flow.Flow

/**
 * 经期记录仓库。UI 只依赖本接口，不直接接触 Room / SQLCipher。
 *
 * 约定：
 * - [create] / [update] 内部必须完成校验（规则见 [CycleRules]）并在同一事务内写入，
 *   返回 [SaveResult.Rejected] 时不产生任何写入。
 * - [observeRecords] 按 [CycleRecord.startDate] 升序发出，且为数据库真实内容，
 *   不允许注入任何示例数据。
 */
interface CycleRepository {

    /** 观察全部记录，升序。数据变化时自动重新发出。 */
    fun observeRecords(): Flow<List<CycleRecord>>

    /** 一次性读取全部记录，升序。 */
    suspend fun records(): List<CycleRecord>

    /** 新增记录。返回 [SaveResult.Rejected] 表示未写入。 */
    suspend fun create(record: CycleRecord): SaveResult

    /**
     * 更新已有记录（按 id）。
     *
     * 返回 [SaveResult.Rejected] 有**两种**情形，调用方两种都必须处理：
     * 1. `errors` 非空：校验失败，原因见 [com.xifei.cycle.domain.model.ValidationError]，
     *    此时未写入任何数据；
     * 2. `errors` **为空**：未写入，且不存在可归因的校验错误。语义是「目标记录不存在」——
     *    id 为 [CycleRecord.NO_ID]、记录已被删除，或读取后到写入前被删。
     *    界面应提示「记录不存在或已被删除」，不能把它当成校验失败，更不能当成成功。
     *
     * 「空列表」是接口层返回契约，不是实现细节：调用方只拿到 [SaveResult]，
     * 无法从其它字段反推，只能依赖这条约定。
     *
     * 并发前提：实现假定「单进程 + 单仓库实例」，写入在应用层串行化以保证
     * 「校验通过后不会被人插入一条重叠记录」。一旦出现第二个写者（多进程、
     * 第二个数据库实例），该前提失效，必须升级为数据库级串行化（事务内
     * `BEGIN IMMEDIATE`），而不是修改本契约或仅调整文案。
     */
    suspend fun update(record: CycleRecord): SaveResult

    /** 删除记录。不存在视为无操作成功。 */
    suspend fun delete(id: Long)
}
