package com.xifei.cycle.data

import com.xifei.cycle.domain.NowProvider
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.datetime.Clock

/**
 * 系统时钟实现。整个应用只有这一处读取真实时间，
 * 其余所有日期计算都通过注入的 [NowProvider] 取得「今天」。
 */
class SystemNowProvider(
    private val timeZone: TimeZone = TimeZone.currentSystemDefault(),
) : NowProvider {
    override fun today() = Clock.System.todayIn(timeZone)
}
