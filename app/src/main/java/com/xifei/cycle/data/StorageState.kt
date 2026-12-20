package com.xifei.cycle.data

import com.xifei.cycle.domain.CycleRepository
import com.xifei.cycle.domain.DailyLogRepository

/**
 * 本地存储的可用性状态。
 *
 * [Unavailable] 表示**无法解密或打开数据库**。此时应用不会静默清库重建，
 * 也不会自动删除用户数据，而是把状态交给界面显示说明页。
 *
 * 两个仓库要么同时可用、要么同时不可用：它们共用同一个加密库文件与同一个
 * [androidx.room.RoomDatabase] 实例（见 `DatabaseBootstrapper`），
 * 因此不存在「经期记录能读、每日记录读不了」的中间态。
 * **不要**把 [Ready] 拆成两个独立的 StateFlow —— 那会让界面出现「半可用」的
 * 组合状态，而底层根本没有这种状态。
 */
sealed interface StorageState {
    data class Ready(
        /** 经期记录仓库（v1 起）。 */
        val repository: CycleRepository,
        /** 每日记录仓库（v2 起）。与 [repository] 共享同一个数据库实例。 */
        val dailyLogs: DailyLogRepository,
    ) : StorageState

    data class Unavailable(val failure: StorageFailure) : StorageState
}

/** 存储失败的具体原因，用于向用户给出可执行的说明。 */
enum class StorageFailure {
    /** Android Keystore 中的主密钥不可用（被系统吊销/硬件异常）。 */
    KEYSTORE_UNAVAILABLE,

    /** 已有数据库，但保存的加密密钥无法解开（密钥丢失或文件损坏）。 */
    KEY_UNWRAP_FAILED,

    /** 密钥正常但数据库本身无法打开（文件损坏或版本更旧）。 */
    DATABASE_OPEN_FAILED,
}
