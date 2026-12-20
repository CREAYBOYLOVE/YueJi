package com.xifei.cycle.data

import com.xifei.cycle.data.local.CycleRecordDao
import com.xifei.cycle.data.local.toDomain
import com.xifei.cycle.data.local.toEntity
import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.NowProvider
import com.xifei.cycle.domain.impl.RecordValidator
import com.xifei.cycle.domain.model.CycleRecord
import com.xifei.cycle.domain.model.SaveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [CycleRepository] 的 Room 实现。负责把「校验 + 写入」编排成一个不可分割的动作。
 *
 * ## 并发模型：为什么用 Mutex 就够了
 * 「不能写入两条重叠记录」是跨行约束，无法用单行唯一索引表达（区间重叠约束），
 * 所以只能在应用层把「读全部 → 校验 → 写」串行化。
 * - 本应用是单进程、单 [androidx.room.RoomDatabase] 实例、单仓库实例（见 `AppContainer`），
 *   不会有两份代码各自持有不同连接池；
 * - 因此一把进程内 [Mutex] 已经覆盖了所有可能的重叠写入口，比手写事务更简单，
 *   也不会因为 `@Transaction` 在 IO 线程嵌套时产生难以排查的锁等待；
 * - 校验用的 `getAll()` 与 `insert()` 都在同一把锁内完成，不存在「校验通过后别人插了一条」的窗口。
 *
 * 若将来出现多进程（如 widget/前台服务独立进程）或第二个仓库实例，
 * 必须改成数据库级串行化（自定义 `RoomDatabase` + 事务内 `BEGIN IMMEDIATE`），
 * 而不是删掉这把锁。
 *
 * ## Rejected 的语义（唯一事实源在接口）
 * 空列表 Rejected 的成因清单以接口 [CycleRepository.update] 的 KDoc 为**唯一事实源**，
 * 本类不重复抄写，只记录实现侧的两条专属事实，避免同一份约定在两处漂移。
 *
 * 一条能同时覆盖两个写方法的真等式：空列表 = 「未写入、且没有可归因的校验错误」——
 * 对 [update] 是「目标记录不存在」，对 [create] 是「插入未拿到自增 id」。
 * 两者 UI 文案不同，**不要互相复用**（新建态没有「取消编辑」按钮）。
 *
 * 实现侧的两条专属事实：
 * 1. 第三条成因（`dao.update` 影响 0 行）在本类「单进程 + 单仓库实例 + 一把 [Mutex]」的
 *    前提下**不可达**；前提一旦被破坏（出现第二个写者），它立刻成为必然可能的竞态 ——
 *    那时必须升级串行化方式（事务内 `BEGIN IMMEDIATE`），而不是改契约或调文案。
 * 2. [create] 另有一条接口未覆盖的**防御分支**：插入未拿到自增 id 时同样返回空列表。
 *
 * ## 事实源是分裂的，通知义务覆盖两处
 * `update` 的成因清单在接口 [CycleRepository.update]，`create` 的防御分支在本类的 [create]，
 * UI 的 KDoc 相应地链接了**两个位置**。因此下列任一变化都必须同步通知 UI 负责人，
 * 否则其链接会指向虚空或描述过期事实：
 * - `update` 的成因清单或并发前提有任何改动（接口不会随实现自动更新）；
 * - [create] 的防御分支被移除，**或上移到接口**（位置一变就要改链接）；
 * - 本类被重命名、拆包，或 [create] 不再是 `override suspend fun`（链接断裂同样算变更）。
 */
class CycleRepositoryImpl(
    private val dao: CycleRecordDao,
    private val validator: RecordValidator = RecordValidator(),
    private val nowProvider: NowProvider = SystemNowProvider(),
    /**
     * 经期记录发生变化（新增/修改/删除成功）后的联动回调。
     *
     * 存在的理由：经期记录一变，预测就变，**提醒日期跟着变**。让「写记录」这一处
     * 统一通知外部重建提醒计划，比在每个写入口（UI 的三个按钮 + 将来的批量导入）
     * 各写一遍可靠得多 —— 漏一个入口的表现是「记了新经期，提醒还按旧日期响」。
     *
     * 约定：**不得抛异常、必须快速返回**（实现方是 `AppContainer.requestReminderReschedule`，
     * 它只往协程里丢一个任务）。本类仍然用 [notifyRecordsChanged] 的 `runCatching` 兜底：
     * 提醒重建失败是「闹钟不准」，而让用户看到「保存失败」却是「数据没写」——
     * 两者的严重性完全不同，不能因为前者把后者误报出来。
     */
    private val onRecordsChanged: () -> Unit = {},
) : CycleRepository {

    private val writeLock = Mutex()

    /**
     * 观察全部记录。排序（start_epoch_day ASC, id ASC）由 SQL 保证，
     * 这里只做实体 → 领域模型的映射，不重新排序（避免两处排序规则漂移）。
     */
    override fun observeRecords(): Flow<List<CycleRecord>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun records(): List<CycleRecord> = withContext(Dispatchers.IO) {
        dao.getAll().map { it.toDomain() }
    }

    /**
     * 新增记录。校验通过后由数据库分配 id，[SaveResult.Saved] 里的 id 一定非 0。
     *
     * 这里的空列表 Rejected 是**接口未覆盖的防御分支**（插入未拿到自增 id）：当前 DAO 使用
     * 默认 `onConflict = ABORT`，插入失败会抛异常而不是返回 ≤0，因此实际不可达。
     * 若将来改成 `onConflict = IGNORE` 它就立刻可达 —— 所以 UI 的空列表文案必须按「是否编辑态」
     * 分叉（新建态用「保存未成功，请重试」），因为新建界面上没有「取消编辑」按钮。
     */
    override suspend fun create(record: CycleRecord): SaveResult = writeLock.withLock<SaveResult> {
        withContext<SaveResult>(Dispatchers.IO) {
            // 新增一律由数据库分配 id，忽略调用方传入的 id，避免误覆盖已有记录。
            val candidate = record.copy(id = CycleRecord.NO_ID)
            val existing = dao.getAll().map { it.toDomain() }
            val errors = validator.validate(candidate, existing, nowProvider.today())
            if (errors.isNotEmpty()) {
                return@withContext SaveResult.Rejected(errors)
            }

            val newId = dao.insert(candidate.toEntity())
            if (newId <= CycleRecord.NO_ID) {
                // 自增主键没拿到 = 没写成。当前 DAO 用默认 onConflict=ABORT，插入失败会抛异常
                // 而不是返回 ≤0（只有 onConflict=IGNORE 才返回 -1），所以此分支实际不可达，仅作防御。
                // 返回空列表的理由：这既不是校验失败（没有可展示的 ValidationError），
                // 也不是「记录不存在」——但在现有契约里空列表是唯一的「无理由未写入」表达，
                // 语义与 update 的空列表一致：**没有写入、且没有可归因的校验错误**。
                SaveResult.Rejected(emptyList())
            } else {
                // 只有真的写进去了才通知：被拒绝的保存不改变预测，也就不需要重建提醒。
                notifyRecordsChanged()
                SaveResult.Saved(candidate.copy(id = newId))
            }
        }
    }

    /**
     * 更新已有记录。空列表 Rejected 的三种成因由接口 [CycleRepository.update] 定义
     * （唯一事实源），此处不复述，免得两处清单不一致。
     *
     * 实现侧只多一条事实：第三种成因（`dao.update` 影响 0 行）在本类「单进程 + 单仓库实例 +
     * 一把 [Mutex]」的前提下不可达（写操作全局串行，不存在「读后被删」的窗口）；
     * 只有出现第二个写者才会真的发生，届时必须换成事务内 `BEGIN IMMEDIATE` 而不是删掉这把锁。
     */
    override suspend fun update(record: CycleRecord): SaveResult = writeLock.withLock<SaveResult> {
        withContext<SaveResult>(Dispatchers.IO) {
            if (record.id == CycleRecord.NO_ID) {
                // 没有 id 就无从更新；语义与「记录不存在」一致。
                return@withContext SaveResult.Rejected(emptyList())
            }
            if (dao.getById(record.id) == null) {
                return@withContext SaveResult.Rejected(emptyList())
            }

            val existing = dao.getAll().map { it.toDomain() }
            val errors = validator.validate(record, existing, nowProvider.today())
            if (errors.isNotEmpty()) {
                return@withContext SaveResult.Rejected(errors)
            }

            val affected = dao.update(record.toEntity())
            if (affected == 0) {
                SaveResult.Rejected(emptyList())
            } else {
                notifyRecordsChanged()
                SaveResult.Saved(record)
            }
        }
    }

    /** 删除。记录不存在视为无操作成功（与 [CycleRepository.delete] 约定一致）。 */
    override suspend fun delete(id: Long) {
        withContext(Dispatchers.IO) {
            dao.deleteById(id)
            // 删除同样会改变预测（少了一段历史的平均周期）→ 必须重建提醒计划。
            // 即使这行本来就不存在（受影响 0 行）也无害：重建是幂等的。
            notifyRecordsChanged()
        }
    }

    /**
     * 通知「记录变了」。`runCatching` 有意吞异常，理由见构造参数的 KDoc：
     * 提醒重建是附加效果，绝不能反过来让一次成功的写入看起来失败。
     */
    private fun notifyRecordsChanged() {
        runCatching { onRecordsChanged() }
    }
}
