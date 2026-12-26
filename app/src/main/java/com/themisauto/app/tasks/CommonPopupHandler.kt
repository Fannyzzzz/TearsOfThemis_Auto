package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationAbortException
import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.ocr.NormalizedRoi
import com.themisauto.app.ocr.OcrFrame
import kotlinx.coroutines.delay

/**
 * 通用异常兜底、弹窗处理、高速单帧返回主界面、复盘次数严格校验、复盘结算彻底关闭与自动辩论等待工具。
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

    private fun isMainScreenFrame(frame: OcrFrame): Boolean {
        val hits = mainScreenAnchors.count { anchor -> frame.findContains(anchor) != null }
        return hits >= 2
    }

    /**
     * 对已抓取的一帧检查并处理弹窗；若处理了弹窗返回 true，否则返回 false（零多余 OCR）。
     */
    private suspend fun handlePopupInFrame(ctx: AutomationContext, frame: OcrFrame): Boolean {
        val fatal = fatalKeywords.firstOrNull { frame.findContains(it) != null }
        if (fatal != null) {
            throw AutomationAbortException("检测到「$fatal」，已安全停止")
        }

        val isDanger = dangerPurchaseKeywords.any { frame.findContains(it) != null }
        if (isDanger) {
            ctx.status("检测到消耗/下载确认提示，安全取消")
            val cancel = frame.findContains("取消") ?: frame.findContains("关闭")
            if (cancel != null) {
                ctx.tapItem(cancel, postDelayMs = 450L)
            } else {
                ctx.tapRelative(0.50f, 0.85f, postDelayMs = 450L)
            }
            return true
        }

        val reconnect = reconnectKeywords.firstNotNullOfOrNull { frame.findContains(it) }
        if (reconnect != null) {
            ctx.status("检测到网络波动，尝试重连...")
            val retryBtn = frame.findContains("重新连接")
                ?: frame.findContains("重试")
                ?: frame.findContains("确定")
                ?: reconnect
            ctx.tapItem(retryBtn, postDelayMs = 2000L)
            return true
        }

        val enterGame = frame.findContains("点击进入")
        if (enterGame != null) {
            ctx.status("检测到登录封面，重新进入游戏")
            ctx.tapItem(enterGame, postDelayMs = 2200L)
            return true
        }

        if (frame.findContains("连续签到") != null || frame.findContains("连续签到可以获得") != null) {
            ctx.log("关闭「连续签到」弹窗")
            val confirmBtn = frame.findExact("确认", NormalizedRoi(0.25f, 0.44f, 0.75f, 0.62f))
            if (confirmBtn != null) {
                ctx.tapItem(confirmBtn, postDelayMs = 550L)
            } else {
                ctx.tapRelative(0.50f, 0.515f, postDelayMs = 550L)
            }
            return true
        }

        val openBox = frame.findContains("点击开启")
        if (openBox != null && frame.height > 0) {
            ctx.log("点击「点击开启」上方的礼盒开启奖励")
            val boxY = ((openBox.centerY / frame.height) - 0.14f).coerceIn(0.36f, 0.58f)
            ctx.tapRelative(0.50f, boxY, postDelayMs = 650L)
            return true
        }

        if (frame.findContains("获得奖励") != null) {
            ctx.log("关闭「获得奖励」弹窗")
            ctx.tapRelative(0.50f, 0.80f, postDelayMs = 420L)
            return true
        }

        // 兜底：若停留在「通关奖励」结算画面（无返回键，只能点底部「结束」）
        if (frame.findContains("通关奖励") != null) {
            val endBtn = frame.findExact("结束", NormalizedRoi(0.20f, 0.55f, 0.80f, 0.96f))
            if (endBtn != null) {
                ctx.log("关闭「通关奖励」结算页面")
                ctx.tapItem(endBtn, postDelayMs = 550L)
            } else {
                val endY = if (ctx.isTallScreen) 0.885f else 0.86f
                ctx.tapRelative(0.50f, endY, postDelayMs = 550L)
            }
            return true
        }

        val matched = dismissKeywords.firstNotNullOfOrNull { kw -> frame.findContains(kw) }
        if (matched != null) {
            ctx.log("处理通用弹窗：${matched.text}")
            ctx.tapItem(matched, postDelayMs = 420L)
            return true
        }
        return false
    }

    suspend fun clearPopups(ctx: AutomationContext, maxAttempts: Int = 3) {
        repeat(maxAttempts) {
            val frame = ctx.captureAndOcr() ?: return
            if (!handlePopupInFrame(ctx, frame)) return
        }
    }

    suspend fun isOnMainScreen(ctx: AutomationContext): Boolean {
        val frame = ctx.captureAndOcr() ?: return false
        val ok = isMainScreenFrame(frame)
        if (ok) ctx.calibrateFromMainScreen(frame)
        return ok
    }

    /**
     * 高速单帧 9:16 / 9:20 自适应返回主界面（每步仅 1 次 OCR，命中主界面时自动执行视口标定）：
     */
    suspend fun returnToMainScreen(ctx: AutomationContext, maxSteps: Int = 7): Boolean {
        repeat(maxSteps) { step ->
            val curFrame = ctx.captureAndOcr() ?: return@repeat
            if (isMainScreenFrame(curFrame)) {
                ctx.calibrateFromMainScreen(curFrame)
                return true
            }
            if (handlePopupInFrame(ctx, curFrame)) return@repeat

            val topY = ctx.topBarY

            // 特殊页面 1：游戏内手机桌面（必须同时匹配「短消息」或「通话记录」，避免误判基地资料室）
            val isPhoneDesktop = curFrame.findContains("大数据中心") != null &&
                (curFrame.findContains("短消息") != null || curFrame.findContains("通话记录") != null)
            if (isPhoneDesktop) {
                ctx.log("检测到游戏内手机界面，点击底部退出键")
                val exitY = if (ctx.isTallScreen) 0.88f else 0.915f
                ctx.tapRelative(0.50f, exitY, postDelayMs = 650L)
                return@repeat
            }

            // 特殊页面 2：「你我之间」主页 -> 直接点顶部 🏠 (0.23, topY) 一步回主界面
            val isHeartHome = curFrame.findContains("日常记录") != null || curFrame.findContains("点滴日常") != null
            if (isHeartHome) {
                ctx.log("你我之间主页 -> 点击顶部 🏠 返回主界面")
                ctx.tapRelative(0.23f, topY, postDelayMs = 750L)
                return@repeat
            }

            // 特殊页面 3：居中模态弹窗（道具详情「获取途径」/ 关卡详情 / 逸梦全屏无字插画带下方 ×）
            val hasCenterModal = curFrame.items.isEmpty() ||
                curFrame.findContains("获取途径") != null ||
                curFrame.findContains("用途描述") != null ||
                curFrame.findContains("事件概述") != null ||
                curFrame.findContains("推荐战力") != null
            if (hasCenterModal) {
                ctx.log("关闭居中详情/插画弹窗")
                val closeY = if (curFrame.findContains("事件概述") != null || curFrame.findContains("推荐战力") != null) {
                    0.885f
                } else {
                    0.850f
                }
                ctx.tapRelative(0.50f, closeY, postDelayMs = 550L)
                return@repeat
            }

            // 特殊页面 4：「逸梦」（顶部只有 < 和 ?，绝不能点 0.255 否则打开 ? 帮助）
            val isYimeng = curFrame.findContains("珍藏") != null ||
                curFrame.findContains("建筑") != null ||
                curFrame.findContains("梦笺") != null

            ctx.log("尝试恢复回主界面 (${step + 1}/$maxSteps)")
            if (isYimeng) {
                ctx.tapRelative(0.10f, topY, postDelayMs = 700L)
            } else if (step % 2 == 0) {
                // 常规子页面：先点 🏠 (0.255, topY) 一步回主界面
                ctx.tapRelative(0.255f, topY, postDelayMs = 700L)
            } else {
                // 若该页没有 🏠，点左上 < (0.10, topY) 退一层
                ctx.tapRelative(0.10f, topY, postDelayMs = 650L)
            }
        }
        return isOnMainScreen(ctx)
    }

    /**
     * 等待复盘「通关奖励」结算页面出现并彻底点掉「结束」按钮。
     * 解决「动画未播完时首击被吞、单次点击后画面未真正关闭」的问题：循环确认直至「通关奖励」与「结束」均消失。
     */
    suspend fun dismissSweepResult(ctx: AutomationContext, timeoutMs: Long = 16_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var sawOrClicked = false
        while (System.currentTimeMillis() < deadline) {
            val frame = ctx.captureAndOcr()
            if (frame != null) {
                val endBtn = frame.findExact("结束", NormalizedRoi(0.20f, 0.55f, 0.80f, 0.96f))
                val isRewardScreen = frame.findContains("通关奖励") != null ||
                    frame.findContains("ROUND", ignoreCase = true) != null

                if (endBtn != null) {
                    ctx.status("复盘结算：点击「结束」")
                    ctx.tapItem(endBtn, postDelayMs = 650L)
                    sawOrClicked = true
                    continue
                }
                if (isRewardScreen) {
                    sawOrClicked = true
                    // 奖励仍在滑入动画，或「结束」字距太宽未认出 -> 点击底部「结束」位置推进/关闭
                    val endY = if (ctx.isTallScreen) 0.885f else 0.86f
                    ctx.tapRelative(0.50f, endY, postDelayMs = 600L)
                    continue
                }
                if (sawOrClicked) {
                    // 确认已经离开通关奖励界面
                    return true
                }
            }
            delay(300L)
        }
        return sawOrClicked
    }

    /**
     * 严格校准「复盘确认」弹窗中的复盘次数（实测 vivo X200：「-」x=0.325，「+」x=0.675，Y 锚定「复盘次数」）。
     * 安全规则：
     * - 绝不允许「实际次数 > 目标次数」（若减不下来强制点「取消」，防止多扣体力）；
     * - 当 allowLessWhenCapped = true 且当前次数在 1..targetTimes 之间，但点「+」后次数不再增加（说明当前体力或剩余次数上限仅够这些次），
     *   直接按当前可打次数执行复盘！
     */
    suspend fun adjustSweepCountStrict(
        ctx: AutomationContext,
        targetTimes: Int,
        allowLessWhenCapped: Boolean = true
    ): Boolean {
        var lastPlusAttemptFrom: Int? = null

        repeat(5) {
            val frame = ctx.captureAndOcr() ?: return false
            val prompt = frame.findContains("次复盘")?.text
            val currentTimes = prompt?.let {
                Regex("(\\d+)\\s*次复盘").find(it)?.groupValues?.get(1)?.toIntOrNull()
            }

            if (currentTimes == null) {
                ctx.log("未能读取复盘确认弹窗中的次数，等待重试")
                ctx.pause(280L, jitterMs = 0L)
                return@repeat
            }

            if (currentTimes == targetTimes) {
                ctx.status("复盘次数已严格确认：$currentTimes 次")
                return true
            }

            // 如果上次尝试点「+」但次数纹丝不动，且允许按当前体力/次数上限少打（1..targetTimes），直接接受！
            if (allowLessWhenCapped &&
                lastPlusAttemptFrom != null &&
                currentTimes == lastPlusAttemptFrom &&
                currentTimes in 1 until targetTimes
            ) {
                ctx.status("当前体力/剩余次数最多支持 $currentTimes 次（≤ 目标 $targetTimes 次），按 $currentTimes 次执行")
                return true
            }

            val rowLabel = frame.findContains("复盘次数")
            val rowY = if (rowLabel != null && frame.height > 0) {
                (rowLabel.centerY / frame.height).coerceIn(0.40f, 0.62f)
            } else {
                if (ctx.isTallScreen) 0.470f else 0.530f
            }

            if (currentTimes > targetTimes) {
                lastPlusAttemptFrom = null
                ctx.status("调整复盘次数：$currentTimes -> ${currentTimes - 1}")
                ctx.tapRelative(0.325f, rowY, postDelayMs = 320L)
            } else {
                lastPlusAttemptFrom = currentTimes
                ctx.status("调整复盘次数：$currentTimes -> ${currentTimes + 1}")
                ctx.tapRelative(0.675f, rowY, postDelayMs = 320L)
            }
        }

        val finalFrame = ctx.captureAndOcr()
        val finalTimes = finalFrame?.findContains("次复盘")?.text?.let {
            Regex("(\\d+)\\s*次复盘").find(it)?.groupValues?.get(1)?.toIntOrNull()
        }
        if (finalTimes == targetTimes) {
            ctx.status("复盘次数已严格确认：$finalTimes 次")
            return true
        }
        if (allowLessWhenCapped && finalTimes != null && finalTimes in 1 until targetTimes) {
            ctx.status("当前体力/剩余次数最多支持 $finalTimes 次（≤ 目标 $targetTimes 次），按 $finalTimes 次执行")
            return true
        }

        ctx.status("复盘次数校准未达目标（当前=$finalTimes，目标=$targetTimes），安全取消不开始")
        ctx.waitAndTapText("取消", timeoutMs = 2000L, postDelayMs = 500L)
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
                if (reconnectKeywords.any { frame.findContains(it) != null } ||
                    fatalKeywords.any { frame.findContains(it) != null }
                ) {
                    handlePopupInFrame(ctx, frame)
                    continue
                }

                val endBtn = frame.findExact("结束", NormalizedRoi(0.20f, 0.55f, 0.80f, 0.96f))
                if (endBtn != null) {
                    ctx.status("辩论结算：点击「结束」")
                    ctx.tapItem(endBtn, postDelayMs = 700L)
                    // 确认确实已退出结算画面
                    val check = ctx.captureAndOcr()
                    if (check?.findExact("结束", NormalizedRoi(0.20f, 0.55f, 0.80f, 0.96f)) != null) {
                        ctx.tapItem(endBtn, postDelayMs = 700L)
                    }
                    return true
                }
                if (frame.findContains("辩论胜利") != null ||
                    frame.findContains("辩论失败") != null ||
                    frame.findContains("点击继续") != null
                ) {
                    ctx.status("辩论结束，点击继续结算")
                    ctx.tapRelative(0.50f, 0.80f, postDelayMs = 650L)
                    continue
                }
                if (frame.findContains("庭审结束") != null) {
                    val finish = frame.findContains("结束")
                    if (finish != null) {
                        ctx.tapItem(finish, postDelayMs = 750L)
                    } else {
                        ctx.tapRelative(0.50f, 0.85f, postDelayMs = 750L)
                    }
                    return true
                }
                if (frame.findContains("疲劳值") != null && frame.findContains("开始处理") == null) {
                    return true
                }
            }
            delay(1200L)
        }
        ctx.log("等待辩论结束超时")
        return false
    }
}
