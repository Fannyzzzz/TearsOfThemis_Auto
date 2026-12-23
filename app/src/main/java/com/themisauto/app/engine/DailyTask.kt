package com.themisauto.app.engine

/**
 * 单个日常任务模块的统一接口。
 * 后续根据录屏分析结果，每个日常（基地、外勤、异常、进修、酬谢等）各自实现此接口即可。
 */
interface DailyTask {
    val id: String
    val title: String
    val description: String
    val defaultEnabled: Boolean get() = true

    suspend fun run(ctx: AutomationContext)
}
