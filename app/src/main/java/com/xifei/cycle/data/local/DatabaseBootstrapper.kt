package com.xifei.cycle.data.local

import android.content.Context
import androidx.room.Room
import com.xifei.cycle.data.CycleRepositoryImpl
import com.xifei.cycle.data.DailyLogRepositoryImpl
import com.xifei.cycle.data.StorageFailure
import com.xifei.cycle.data.StorageState
import com.xifei.cycle.data.SystemNowProvider
import com.xifei.cycle.data.security.DbKeyManager
import com.xifei.cycle.domain.impl.DefaultDailyLogValidator
import com.xifei.cycle.domain.impl.RecordValidator
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * [DatabaseBootstrapper.open] 的结果。
 *
 * [state] 就是原来那个 [StorageState]（界面侧的契约不变：`Ready(repository, dailyLogs)`）。
 * [reminderDao] 只是**给 `AppContainer` 组装提醒仓库用的**：提醒仓库不属于
 * [StorageState.Ready]，因为界面已经按两字段解构了 `Ready`，为了一个「通知设置」
 * 去改那个已验收的形状得不偿失。`state` 不是 `Ready` 时 [reminderDao] 一定为 null ——
 * 打不开库就没有任何 DAO 可用，两者不可能不一致。
 *
 * [database] 同理是**给 `AppContainer` 组装备份服务用的**：备份需要在同一个
 * [CycleDatabase] 实例上对三张表开事务，必须复用已打开的这个连接池，
 * 绝不能为了备份再 `Room.databaseBuilder` 一次。`state` 不是 `Ready` 时也为 null。
 */
class OpenedStorage internal constructor(
    val state: StorageState,
    val reminderDao: ReminderConfigDao?,
    val database: CycleDatabase?,
)

/**
 * 打开加密数据库并把结果翻译成 [StorageState]。由 `AppContainer` 在 IO 线程调用。
 *
 * 关键原则（**不要为了「让它能跑起来」而破坏**）：
 * - 失败时**绝不**删除数据库文件、绝不重建空库、绝不 fallbackToDestructiveMigration。
 *   经期历史是用户长期积累且无法重建的数据，任何「自愈式清库」都是数据丢失。
 * - 打开后必须做一次真实查询自检：Room 是惰性打开的，只 build 不查询的话，
 *   口令错误要到用户第一次点保存才会暴露，那时错误上下文已经丢失。
 *
 * 失败映射：
 * - 口令解不开（密文/密钥不匹配，或库文件在而口令已丢）→ [StorageFailure.KEY_UNWRAP_FAILED]
 * - Keystore 不可用             → [StorageFailure.KEYSTORE_UNAVAILABLE]
 * - 其它（SQLCipher 加载失败、数据库损坏、**迁移失败**、文件被降级等）→ [StorageFailure.DATABASE_OPEN_FAILED]
 *
 * 关于迁移失败：`MIGRATION_1_2` / `MIGRATION_2_3` 或 Room 的 schema 校验
 * （"Migration didn't properly handle..."）抛出的异常会落到最后那个 catch，
 * 被翻译成 [StorageFailure.DATABASE_OPEN_FAILED]。
 * 这是**有意**的：迁移失败时绝不能删库重建。库文件必须原样留在磁盘上，
 * 用户升级到修复版后才能继续用同一份数据；删掉就再也拿不回来了。
 *
 * ## [onRecordsChanged]：经期记录变化的联动回调
 * 经期记录一变，预测就变，提醒日期也跟着变。仓库写成功后回调本函数，
 * 由 `AppContainer` 触发「重建提醒计划」。约定：**不得抛异常、必须快速返回**
 * （仓库侧已用 runCatching 兜住，避免「提醒重建失败」反过来让保存失败）。
 * 之所以做成参数而不是让仓库去拿容器：仓库不该认识 `AppContainer`，
 * 否则 data 层的两个实现会互相引用成环，也无法在测试里单独构造。
 *
 * [onDailyLogsChanged] 同理：每日记录变化只影响小部件的「今日状态/今日流量」，
 * 由回调转发到 `AppContainer.requestWidgetRefresh()`；仓库侧同样用 runCatching 兜住。
 *
 * 口令生命周期：成功返回后，口令 byte[] 归 SQLCipher 工厂所有（连接池会反复读它），
 * 本类**不再清零**；只有失败路径才 `fill(0)`。
 */
object DatabaseBootstrapper {

    /** 数据库文件名。固定不变，改名等于丢数据。 */
    private const val DATABASE_NAME = "xifei_cycle.db"

    /** SQLCipher 的 native 库名，必须在任何 SQLCipher 调用之前加载。 */
    private const val SQLCIPHER_LIBRARY = "sqlcipher"

    /**
     * 阻塞式打开。调用方负责放到 IO 线程（见 `AppContainer.ensureStorage`）。
     */
    fun open(
        context: Context,
        onRecordsChanged: () -> Unit = {},
        /** 每日记录保存/删除后的联动回调（刷新小部件）。默认空实现，既有调用方无需改动。 */
        onDailyLogsChanged: () -> Unit = {},
    ): OpenedStorage {
        val appContext = context.applicationContext

        // loadLibrary 失败抛的是 UnsatisfiedLinkError（Error 而非 Exception），必须 catch Throwable，
        // 否则整个进程会因为一个可降级的问题直接崩溃。
        try {
            System.loadLibrary(SQLCIPHER_LIBRARY)
        } catch (e: Throwable) {
            return unavailable(StorageFailure.DATABASE_OPEN_FAILED)
        }

        val keyManager = DbKeyManager(appContext)

        // 库文件在、但包裹口令不在 → 这是「密钥丢失」，不是「首次安装」。
        // 绝不能在这里生成新口令：新口令开不了旧库（必然 DATABASE_OPEN_FAILED），
        // 而且会把 prefs 里唯一可能残留的线索覆盖掉，把「也许还能救」变成「彻底没救」。
        val databaseFileExists = appContext.getDatabasePath(DATABASE_NAME).exists()
        val hasStoredPassphrase = try {
            keyManager.hasStoredPassphrase()
        } catch (e: Exception) {
            return unavailable(StorageFailure.DATABASE_OPEN_FAILED)
        }
        if (databaseFileExists && !hasStoredPassphrase) {
            return unavailable(StorageFailure.KEY_UNWRAP_FAILED)
        }

        val passphrase = keyManager.loadOrCreatePassphrase().getOrElse { error ->
            return unavailable(error.toStorageFailure())
        }

        val database = try {
            Room.databaseBuilder(appContext, CycleDatabase::class.java, DATABASE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addMigrations(*CycleDatabase.MIGRATIONS)
                .build()
        } catch (e: Exception) {
            passphrase.fill(0)
            return unavailable(StorageFailure.DATABASE_OPEN_FAILED)
        }

        return try {
            val dao = database.dao()
            val dailyLogDao = database.dailyLogDao()
            val reminderConfigDao = database.reminderConfigDao()
            // 这一行才是真正的打开 + 口令校验：SQLCipher 在首次访问时才用口令解密首页。
            // 三张表都查一次：迁移刚跑完时，新表还不存在的话，查它是唯一能证明
            // MIGRATION_2_3 真的生效（列结构与实体一致）的方式 —— Room 的 schema 校验
            // 只在首次访问该表时触发，不查就等于没验证。
            runBlocking {
                dao.count()
                dailyLogDao.count()
                reminderConfigDao.count()
            }
            // 成功路径**不清零** passphrase：工厂持有该数组引用，Room/SQLCipher 是连接池，
            // 每次新开连接（WAL 下多线程读写、二次查询）都会再用它做 key。
            // 在调用方清零会让后续连接拿到全 0 口令，表现为偶发的
            // 「file is not a database」或读不出数据，且只在真机上出现。
            // 该数组的生命周期自此归 SQLCipher/工厂所有（默认 clearPassphrase=true 时由它负责清空）。
            OpenedStorage(
                state = StorageState.Ready(
                    repository = CycleRepositoryImpl(
                        dao = dao,
                        validator = RecordValidator(),
                        nowProvider = SystemNowProvider(),
                        // 经期记录变化 → 预测变化 → 提醒日期变化。见 open() 的 KDoc。
                        onRecordsChanged = onRecordsChanged,
                    ),
                    // 复用同一个 database 实例（同一个 dao 所属的连接池），
                    // 绝不为每日记录再 Room.databaseBuilder 一次：那会绕过迁移与口令复用。
                    dailyLogs = DailyLogRepositoryImpl(
                        dao = dailyLogDao,
                        validator = DefaultDailyLogValidator(),
                        nowProvider = SystemNowProvider(),
                        onDailyLogsChanged = onDailyLogsChanged,
                    ),
                ),
                reminderDao = reminderConfigDao,
                database = database,
            )
        } catch (e: Exception) {
            // 打不开就关掉，避免留下半开状态的连接；但不碰磁盘上的文件。
            runCatching { database.close() }
            // 失败路径清零：连接已关闭，这个口令不会再被使用。
            passphrase.fill(0)
            unavailable(StorageFailure.DATABASE_OPEN_FAILED)
        }
    }

    /** 失败结果的唯一构造点，保证「不可用 ⇔ reminderDao == null」。 */
    private fun unavailable(failure: StorageFailure): OpenedStorage =
        OpenedStorage(state = StorageState.Unavailable(failure), reminderDao = null, database = null)

    private fun Throwable.toStorageFailure(): StorageFailure = when (this) {
        is DbKeyManager.KeystoreUnavailableException -> StorageFailure.KEYSTORE_UNAVAILABLE
        is DbKeyManager.PassphraseUnwrapException -> StorageFailure.KEY_UNWRAP_FAILED
        else -> StorageFailure.DATABASE_OPEN_FAILED
    }
}
