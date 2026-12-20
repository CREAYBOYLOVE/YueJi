package com.xifei.cycle

import android.app.Application
import com.xifei.cycle.data.AppContainer
import com.xifei.cycle.data.reminder.ReminderNotifications

/**
 * 应用入口。
 *
 * 依赖容器在 Application 上懒加载并且是唯一实例：
 * 数据库只可能被打开一次，Activity 重建（旋转/深色切换）不会重复初始化加密存储。
 * 阶段 1 不引入 DI 框架，避免给单模块应用增加编译期复杂度。
 *
 * ## onCreate 里的两件与提醒有关的事（顺序有意）
 * 1. [ReminderNotifications.ensureChannel]：**先**建通知渠道。
 *    渠道必须在任何 `notify` 之前存在（Android 8+ 对不存在的渠道会静默丢弃通知），
 *    而且它是幂等的，放在这里保证「即使界面从没打开过，提醒也能发出声」。
 * 2. [AppContainer.requestReminderReschedule]：异步重建提醒计划。
 *    覆盖「设备重启后第一次冷启动」「应用升级后第一次启动」这类场景 ——
 *    系统在这些时刻已经把之前注册的闹钟清掉了（升级还会换掉旧的调度逻辑）。
 *
 * 两件事都**不在主线程做 IO**：渠道创建是系统服务的轻量调用；
 * 重建计划由容器丢进自己的协程作用域，`openStorage = true` 让它自己负责先打开加密库。
 */
class CycleApp : Application() {

    val container: AppContainer by lazy(LazyThreadSafetyMode.NONE) {
        AppContainer(this)
    }

    override fun onCreate() {
        super.onCreate()

        ReminderNotifications.ensureChannel(this)

        // 存储可能还没打开（首次冷启动 / 进程被广播拉起）→ 由容器自己 ensureStorage，
        // 打开成功后再按最新配置与预测重建一次计划。整个过程与界面加载并行，互不阻塞。
        container.requestReminderReschedule(openStorage = true)
    }
}
