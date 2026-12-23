package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 1. 主界面互动（摸摸好感） + 专属甜心/你我之间
 *    自动兼容「有前一天出差归来剧情对话」与「无出差对话直接进入日常记录」两种情况。
 */
class AffinityAndHeartTask : DailyTask {
    override val id: String = "affinity_heart"
    override val title: String = "主界面互动 & 你我之间"
    override val description: String = "主界面摸摸好感、自动跳过出差对话、出行物品、回应动态、记录心情、习惯打卡"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) {
            ctx.log("未处于主界面，跳过互动任务")
            return
        }

        // 1. 主界面摸摸（每日上限 1000 好感，多点 12 次确保刷满）
        ctx.status("主界面互动（连续摸摸刷满 1000 好感）")
        val touchPoints = listOf(
            0.50f to 0.31f,
            0.50f to 0.38f,
            0.46f to 0.34f,
            0.54f to 0.34f
        )
        repeat(12) { idx ->
            val (tx, ty) = touchPoints[idx % touchPoints.size]
            ctx.tapRelative(tx, ty, postDelayMs = 1050L)
        }

        // 2. 进入左下角「手机 / 你我之间」粉色卡片图标 (x≈0.095, y≈0.80)
        ctx.status("进入「你我之间」")
        ctx.tapRelative(0.095f, 0.80f, postDelayMs = 1800L)

        // 兼容「快捷入口=关」的情况：如果先进入了游戏内手机桌面（看到「大数据中心」/「短消息」），点击「你我之间」卡片进入
        val phoneFrame = ctx.captureAndOcr()
        if (phoneFrame != null && (phoneFrame.findContains("大数据中心") != null || phoneFrame.findContains("短消息") != null)) {
            ctx.status("在手机界面点击「你我之间」")
            val heartCard = phoneFrame.findContains("你我之间", NormalizedRoi(0f, 0.40f, 0.50f, 0.60f))
            if (heartCard != null) {
                ctx.tapItem(heartCard, postDelayMs = 2000L)
            } else {
                ctx.tapRelative(0.20f, 0.50f, postDelayMs = 2000L)
            }
        }

        // 智能区分：加载页等待 / 无出差直接进入 / 有出差归来对话则点击推进
        val entered = waitForHeartHomeAndSkipTripDialogue(ctx)
        if (!entered) {
            ctx.log("未能进入「你我之间」主界面，返回主界面")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        // 2.1 下次出行准备：直接点「下次外出」区域 -> 选第一个物品 -> 确认选择（若已装备则关闭弹窗继续后续任务）
        ctx.status("准备下次出行物品")
        val nextOut = ctx.captureAndOcr()?.findContains("下次外出")
        if (nextOut != null) {
            ctx.tapItem(nextOut, postDelayMs = 1100L)
            if (ctx.waitForAnyText(listOf("确认选择", "下次出行物品", "商城"), timeoutMs = 3000L) != null) {
                ctx.tapAnyTextOnce(listOf("伞", "电子书", "应急包", "充电宝"), postDelayMs = 700L)
                    ?: ctx.tapRelative(0.20f, 0.34f, postDelayMs = 700L)
                val confirmed = ctx.waitAndTapText("确认选择", timeoutMs = 2000L, postDelayMs = 1000L)
                if (!confirmed) {
                    // 该物品可能已装备，点击弹窗右上角 × 关闭，防止遮挡后续页面
                    ctx.log("出行物品可能已选择，关闭弹窗")
                    ctx.tapRelative(0.91f, 0.25f, postDelayMs = 900L)
                }
            }
        }

        // 2.2 回应动态：点击「最新动态」区域 -> 点此回应 -> 选第一个表情 -> 返回
        ctx.status("回应一条动态")
        if (ctx.waitAndTapText("最新动态", timeoutMs = 3000L, postDelayMs = 1300L)) {
            if (ctx.waitAndTapText("点此回应", timeoutMs = 3000L, postDelayMs = 900L)) {
                ctx.tapRelative(0.22f, 0.84f, postDelayMs = 900L)
            }
            ctx.tapRelative(0.08f, 0.055f, postDelayMs = 1100L)
        }

        // 2.3 记录今日心情：点击「此时此刻」-> 右上角编辑图标 -> 记录心情 -> 平静 -> 精确点击「发布」按钮 -> 返回
        ctx.status("记录今日心情")
        if (ctx.waitAndTapText("此时此刻", timeoutMs = 3000L, postDelayMs = 1300L)) {
            ctx.tapRelative(0.92f, 0.055f, postDelayMs = 1000L)
            if (ctx.waitAndTapText("记录心情", timeoutMs = 3000L, postDelayMs = 1000L)) {
                ctx.tapAnyTextOnce(listOf("平静", "开心"), postDelayMs = 700L)
                // 使用精确匹配 exact=true 避开提示文字「每日仅可发布一次」
                ctx.waitAndTapAnyAlias(
                    listOf("发布"),
                    exact = true,
                    roi = NormalizedRoi(0.25f, 0.72f, 0.75f, 0.92f),
                    timeoutMs = 3000L,
                    postDelayMs = 1300L
                )
            }
            ctx.tapRelative(0.08f, 0.055f, postDelayMs = 1100L)
        }

        // 2.4 习惯打卡：切到「习惯打卡」-> 点第一个习惯
        ctx.status("完成一次习惯打卡")
        if (ctx.waitAndTapText("习惯打卡", roi = NormalizedRoi(0f, 0.18f, 1f, 0.32f), timeoutMs = 3000L)) {
            ctx.tapAnyTextOnce(listOf("喝水", "睡觉", "吃饭", "学习"), postDelayMs = 1000L)
        }

        // 2.5 领取点滴日常奖励
        ctx.status("检查点滴日常奖励")
        if (ctx.waitAndTapText("点滴日常", timeoutMs = 3000L, postDelayMs = 1000L)) {
            ctx.tapAnyTextOnce(listOf("可领取", "领取"), postDelayMs = 900L)
            CommonPopupHandler.clearPopups(ctx)
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }

    /**
     * 若没有出差对话，直接识别到「日常记录」立刻返回 true，不做多余点击；
     * 若检测到出差归来剧情对话（「自动」/「剧情回顾」/「家」等），则自动推进直到回到「日常记录」。
     */
    private suspend fun waitForHeartHomeAndSkipTripDialogue(ctx: AutomationContext): Boolean {
        repeat(18) {
            val frame = ctx.captureAndOcr()
            if (frame == null) {
                ctx.pause(700L, jitterMs = 0L)
                return@repeat
            }

            // 已在「你我之间」主页面，无需任何额外点击
            if (frame.findContains("日常记录") != null || frame.findContains("点滴日常") != null) {
                return true
            }

            // 粉色加载页，安静等待加载完成
            if (frame.findContains("约会待办") != null || frame.items.isEmpty()) {
                ctx.pause(900L, jitterMs = 0L)
                return@repeat
            }

            // 检测到出差归来对话界面（右下「自动」或右上「剧情回顾」或地点条「家」）
            val inDialogue = frame.findContains("自动") != null ||
                frame.findContains("剧情回顾") != null ||
                frame.findContains("回来了") != null ||
                frame.findExact("家") != null

            if (inDialogue) {
                ctx.status("检测到出差归来对话，自动推进...")
                ctx.tapRelative(0.50f, 0.65f, postDelayMs = 1000L)
            } else {
                // 过渡动画或弹窗，轻点空白兜底
                ctx.tapRelative(0.50f, 0.72f, postDelayMs = 900L)
            }
        }
        return false
    }
}
