package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationAbortException
import com.themisauto.app.engine.AutomationContext
import kotlinx.coroutines.delay

/**
 * 通用异常兜底、弹窗处理、返回主界面与自动辩论等待工具（基于竖屏实录校准）。
 *
 * 兜底策略：
 * 1. 致命异常（异地登录/维护/更新）-> 立刻安全中止全部任务；
 * 2. 体力不足 / 消费提示 -> 绝不自动花晶片购买，强制点「取消」；
 * 3. 网络断线重连 -> 自动点「重新连接/重试」并等待恢复；
 * 4. 登录页 -> 自动点「点击进入」；
 * 5. 普通奖励/公告弹窗 -> 自动关闭；
 * 6. 卡在未知子页 -> 依次尝试顶部 Home 🏠 / 返回 < / 空白区点击，恢复回主界面。
 */
object CommonPopupHandler {

    private val fatalKeywords = listOf(
        "已在其他设备登录",
        "服务器维护",
        "版本更新",
        "账号异常",
        "登录已过期"
    )

    private val dangerPurchaseKeywords = listOf(
        "体力不足",
        "未名晶片",
        "是否消耗",
        "购买体力",
        "补充体力",
        "疲劳值上限",
        "当前关卡可进行次数",
        "该副本今日未开启",
        "下载确认",
        "即将下载动画资源"
    )

    private val reconnectKeywords = listOf(
        "重新连接",
        "网络异常",
        "连接超时",
        "重试"
    )

    private val dismissKeywords = listOf(
        "点击继续",
        "点击空白处继续",
        "点击任意位置继续",
        "点击屏幕继续",
        "今日不再提示",
        "关闭",
        "知道了"
    )

    private val mainScreenAnchors = listOf(
        "女神之影",
        "基地",
        "基址",
        "未名日程",
        "未名口程",
        "事件簿",
        "事伴簿",
        "Story",
        "逸梦",
        "思绪"
    )

    suspend fun clearPopups(ctx: AutomationContext, maxAttempts: Int = 4) {
        repeat(maxAttempts) {
            val frame = ctx.captureAndOcr() ?: return

            // 1. 致命状态：直接中止，绝不死循环
            val fatal = fatalKeywords.firstOrNull { frame.findContains(it) != null }
            if (fatal != null) {
                throw AutomationAbortException("检测到「$fatal」，已安全停止")
            }

            // 2. 防误花钻石/体力不足：强制点取消或关闭，绝不点确定
            val isDanger = dangerPurchaseKeywords.any { frame.findContains(it) != null }
            if (isDanger) {
                ctx.status("检测到体力不足/消费提示，安全取消")
                val cancel = frame.findContains("取消") ?: frame.findContains("关闭")
                if (cancel != null) {
                    ctx.tapItem(cancel, postDelayMs = 900L)
                } else {
                    ctx.tapRelative(0.50f, 0.85f, postDelayMs = 900L)
                }
                return@repeat
            }

            // 3. 网络断线重连
            val reconnect = reconnectKeywords.firstNotNullOfOrNull { frame.findContains(it) }
            if (reconnect != null) {
                ctx.status("检测到网络波动，尝试重连...")
                val retryBtn = frame.findContains("重新连接")
                    ?: frame.findContains("重试")
                    ?: frame.findContains("确定")
                    ?: reconnect
                ctx.tapItem(retryBtn, postDelayMs = 3000L)
                return@repeat
            }

            // 4. 掉回登录封面：自动点「点击进入」
            val enterGame = frame.findContains("点击进入")
            if (enterGame != null) {
                ctx.status("检测到登录封面，重新进入游戏")
                ctx.tapItem(enterGame, postDelayMs = 3500L)
                return@repeat
            }

            // 5. 获得奖励弹窗
            if (frame.findContains("获得奖励") != null) {
                ctx.log("关闭「获得奖励」弹窗")
                ctx.tapRelative(0.50f, 0.85f, postDelayMs = 800L)
                return@repeat
            }

            // 6. 普通提示弹窗
            val matched = dismissKeywords.firstNotNullOfOrNull { kw -> frame.findContains(kw) }
            if (matched != null) {
                ctx.log("处理通用弹窗：${matched.text}")
                ctx.tapItem(matched, postDelayMs = 800L)
            } else {
                return
            }
        }
    }

    suspend fun isOnMainScreen(ctx: AutomationContext): Boolean {
        val frame = ctx.captureAndOcr() ?: return false
        val hits = mainScreenAnchors.count { anchor -> frame.findContains(anchor) != null }
        return hits >= 2
    }

    /**
     * 尝试通过异常弹窗清理 + 顶部「主页 🏠」/「返回 <」/ 底部关闭「×」恢复回到游戏主界面。
     */
    suspend fun returnToMainScreen(ctx: AutomationContext, maxSteps: Int = 7): Boolean {
        repeat(maxSteps) { step ->
            if (isOnMainScreen(ctx)) return true
            clearPopups(ctx, maxAttempts = 2)
            if (isOnMainScreen(ctx)) return true

            val curFrame = ctx.captureAndOcr()
            // 特殊页面 1：游戏内「手机」界面，点底部居中电源退出键 (0.50, 0.915)
            if (curFrame != null && (curFrame.findContains("大数据中心") != null || curFrame.findContains("通话记录") != null)) {
                ctx.log("检测到游戏内手机界面，点击底部退出键")
                ctx.tapRelative(0.50f, 0.915f, postDelayMs = 1100L)
                if (isOnMainScreen(ctx)) return true
            }

            // 特殊页面 2：逸梦界面（顶部只有 < 和 ?，没有 Home 键！），只点左上角 < (0.095, 0.045)
            val isYimeng = curFrame != null && (curFrame.findContains("珍藏") != null || curFrame.findContains("建筑") != null || curFrame.findContains("梦笺") != null)
            ctx.log("尝试恢复回主界面 (${step + 1}/$maxSteps)")
            ctx.tapRelative(0.095f, 0.045f, postDelayMs = 1100L)
            if (isOnMainScreen(ctx)) return true

            // 仅在非逸梦页且非帮助弹窗时，尝试点击第二颗 Home 图标 (0.265, 0.045)
            if (!isYimeng && step >= 1) {
                ctx.tapRelative(0.265f, 0.045f, postDelayMs = 1100L)
                if (isOnMainScreen(ctx)) return true
            }
        }
        return isOnMainScreen(ctx)
    }

    /**
     * 严格校准「复盘确认」弹窗中的复盘次数（锚定「复盘次数」同行 Y 坐标精准点「-」/「+」）。
     * 安全红线：只有 OCR 明确确认当前次数 == targetTimes 才返回 true；
     * 若多次调整后仍不一致，立刻点击「取消」并返回 false，绝不盲点「确定」！
     */
    suspend fun adjustSweepCountStrict(ctx: AutomationContext, targetTimes: Int): Boolean {
        repeat(5) {
            val frame = ctx.captureAndOcr() ?: return false
            val prompt = frame.findContains("次复盘")?.text
            val currentTimes = prompt?.let {
                Regex("(\\d+)\\s*次复盘").find(it)?.groupValues?.get(1)?.toIntOrNull()
            }

            if (currentTimes == null) {
                ctx.log("未能读取复盘确认弹窗中的次数，等待重试")
                ctx.pause(400L, jitterMs = 0L)
                return@repeat
            }

            if (currentTimes == targetTimes) {
                ctx.status("复盘次数已严格确认：$currentTimes 次")
                return true
            }

            // 锚定「复盘次数」同一行的 Y 坐标（实测「-」在 x≈0.405，「+」在 x≈0.720）
            val rowLabel = frame.findContains("复盘次数")
            val rowY = if (rowLabel != null && frame.height > 0) {
                (rowLabel.centerY / frame.height).coerceIn(0.45f, 0.62f)
            } else {
                0.535f
            }

            if (currentTimes > targetTimes) {
                ctx.status("调整复盘次数：$currentTimes -> ${currentTimes - 1}")
                ctx.tapRelative(0.405f, rowY, postDelayMs = 600L)
            } else {
                ctx.status("调整复盘次数：$currentTimes -> ${currentTimes + 1}")
                ctx.tapRelative(0.720f, rowY, postDelayMs = 600L)
            }
        }

        // 最后再严格复核一次
        val finalFrame = ctx.captureAndOcr()
        val finalTimes = finalFrame?.findContains("次复盘")?.text?.let {
            Regex("(\\d+)\\s*次复盘").find(it)?.groupValues?.get(1)?.toIntOrNull()
        }
        if (finalTimes == targetTimes) {
            ctx.status("复盘次数已严格确认：$finalTimes 次")
            return true
        }

        ctx.status("复盘次数校准未达目标（当前=$finalTimes，目标=$targetTimes），安全取消不开始")
        ctx.waitAndTapText("取消", timeoutMs = 2000L, postDelayMs = 800L)
        return false
    }

    /**
     * 等待自动辩论/庭审结束并完成结算点击（兼容网络重连与失败弹窗）。
     */
    suspend fun waitForBattleFinish(
        ctx: AutomationContext,
        timeoutMs: Long = 210_000L
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        ctx.status("自动辩论进行中，等待结算...")
        while (System.currentTimeMillis() < deadline) {
            val frame = ctx.captureAndOcr()
            if (frame != null) {
                // 检查网络断线或致命错误
                if (reconnectKeywords.any { frame.findContains(it) != null } ||
                    fatalKeywords.any { frame.findContains(it) != null }
                ) {
                    clearPopups(ctx, maxAttempts = 2)
                    continue
                }

                val endBtn = frame.findExact("结束")
                if (endBtn != null) {
                    ctx.status("辩论结算：点击「结束」")
                    ctx.tapItem(endBtn, postDelayMs = 1400L)
                    return true
                }
                if (frame.findContains("辩论胜利") != null ||
                    frame.findContains("辩论失败") != null ||
                    frame.findContains("点击继续") != null
                ) {
                    ctx.status("辩论结束，点击继续结算")
                    ctx.tapRelative(0.50f, 0.85f, postDelayMs = 1200L)
                    continue
                }
                if (frame.findContains("庭审结束") != null) {
                    val finish = frame.findContains("结束")
                    if (finish != null) {
                        ctx.tapItem(finish, postDelayMs = 1500L)
                    } else {
                        ctx.tapRelative(0.50f, 0.84f, postDelayMs = 1500L)
                    }
                    return true
                }
                if (frame.findContains("疲劳值") != null && frame.findContains("开始处理") == null) {
                    return true
                }
            }
            delay(2500L)
        }
        ctx.log("等待辩论结束超时")
        return false
    }
}
