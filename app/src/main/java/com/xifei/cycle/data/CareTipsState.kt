package com.xifei.cycle.data

import com.xifei.cycle.domain.model.CareTipsContent
import com.xifei.cycle.domain.model.CareTipsFallbackReason

/**
 * 「注意事项」内容的加载状态。与 [StorageState] 同一层（`data` 根）：它描述的是
 * **本进程内某个资源是否已就绪**，不是业务数据。
 *
 * 与 [StorageState] 的关键区别：两者**互相独立**。内容 asset 读不出来不该让应用进不去，
 * 存储打不开也不该让注意事项页连兜底文案都无法显示。不要把它们合并成一个
 * 「全部就绪」状态 —— 那会把两个无关的失败面耦合成一个，用户会同时失去两件事。
 *
 * [Loaded] 只表示**成功解析**，不保证内容「丰富」：`tips` 可能为空列表。
 * [Fallback] 携带具体原因，便于界面给出不同说明（而不是笼统的「加载失败」）。
 */
sealed interface CareTipsState {

    /** 解析成功。[content] 里的阶段可能少于四个（asset 里缺的阶段不存在于 Map）。 */
    data class Loaded(val content: CareTipsContent) : CareTipsState

    /** 降级：内容不可用，界面展示兜底说明。[reason] 用于区分具体原因。 */
    data class Fallback(val reason: CareTipsFallbackReason) : CareTipsState
}
