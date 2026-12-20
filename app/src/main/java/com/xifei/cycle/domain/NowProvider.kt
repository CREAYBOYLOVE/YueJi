package com.xifei.cycle.domain

import kotlinx.datetime.LocalDate

/**
 * 唯一的「今天」来源。所有日期计算与测试都通过它注入当前日期，
 * 禁止在领域层直接调用系统时钟。
 */
interface NowProvider {
    fun today(): LocalDate
}
