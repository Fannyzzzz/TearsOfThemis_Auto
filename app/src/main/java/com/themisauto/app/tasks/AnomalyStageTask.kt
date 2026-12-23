package com.themisauto.app.tasks

import com.themisauto.app.engine.AnomalyConfig
import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 7. 异常关卡（每日 3 次，排在外勤委托之后执行）：
 *    通过「主界面左上头像 -> 背包 -> 找到目标道具 -> 获取途径 -> 异常关卡XX-XX -> 复盘」一键直达，
 *    比手动切主线篇章翻找更稳更快。
 */
class AnomalyStageTask : DailyTask {
    override val id: String = "anomaly_stages"
    override val title: String = "异常关卡（按所选道具自动复盘）"
    override val description: String = "在外勤之后执行：通过背包一键跳转所选道具对应的异常关卡并复盘"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        val preset = AnomalyConfig.currentPreset()
        val targetTimes = AnomalyConfig.getTimes()
        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        // 1. 点击主界面左上角个人头像 (0.10, 0.045) -> 进入个人名片 -> 点击「背包」
        ctx.status("打开个人名片进入「背包」（目标：${preset.label}）")
        ctx.tapRelative(0.10f, 0.045f, postDelayMs = 1500L)

        val tappedBag = ctx.waitAndTapText(
            "背包",
            roi = NormalizedRoi(0.65f, 0.35f, 1f, 0.75f),
            timeoutMs = 3500L,
            postDelayMs = 1500L
        )
        if (!tappedBag) {
            val cardFrame = ctx.captureAndOcr()
            if (cardFrame != null && (cardFrame.findContains("个人名片") != null || cardFrame.findContains("收集度") != null)) {
                ctx.log("OCR 未命中「背包」，按坐标点击右侧背包按钮 (0.90, 0.56)")
                ctx.tapRelative(0.90f, 0.56f, postDelayMs = 1500L)
            } else {
                ctx.log("未找到「背包」按钮，返回主界面")
                CommonPopupHandler.returnToMainScreen(ctx)
                return
            }
        }

        // 等待背包「道具」页加载完成
        ctx.waitForAnyText(listOf("道具", "消耗品", "收藏品"), timeoutMs = 4000L)
        ctx.pause(500L)

        // 2. 在背包「道具」列表缓速翻页查找目标道具（扩大 ROI 至 0.99 防止最底行被截断，缓滑防惯性滑过头）
        var foundItem = false
        for (page in 0 until 10) {
            val frame = ctx.captureAndOcr() ?: break
            val itemRoi = NormalizedRoi(0f, 0.14f, 1f, 0.99f)
            val hit = preset.ocrAliases.firstNotNullOfOrNull { alias -> frame.findContains(alias, itemRoi) }
            if (hit != null) {
                ctx.status("找到道具「${hit.text}」，打开获取途径")
                val tapX = (hit.centerX / frame.width.coerceAtLeast(1)).coerceIn(0.08f, 0.92f)
                val tapY = ((hit.centerY / frame.height.coerceAtLeast(1)) - 0.04f).coerceIn(0.16f, 0.94f)
                ctx.tapRelative(tapX, tapY, postDelayMs = 1200L)
                foundItem = true
                break
            }
            ctx.status("背包翻页寻找「${preset.displayName}」(${page + 1}/10)")
            ctx.swipeRelative(0.50f, 0.72f, 0.50f, 0.42f, durationMs = 550L, postDelayMs = 900L)
        }

        if (!foundItem) {
            ctx.log("背包中未找到「${preset.displayName}」（可能尚未拥有该道具），跳过异常任务")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        // 3. 在道具详情弹窗的「获取途径」中查找对应异常关卡（如 11-22 / 05-18 / 11-06 / 03-12）
        val stageAliases = listOf(
            "异常关卡${preset.stageCode}",
            preset.stageCode,
            preset.stageCode.removePrefix("0") // 兼容 3-12 / 5-18
        )
        var jumped = false
        for (scroll in 0 until 4) {
            val frame = ctx.captureAndOcr() ?: break
            val routeRoi = NormalizedRoi(0.10f, 0.48f, 0.90f, 0.85f)
            val routeHit = stageAliases.firstNotNullOfOrNull { kw -> frame.findContains(kw, routeRoi) }
            if (routeHit != null) {
                ctx.status("跳转「${routeHit.text}」")
                ctx.tapItem(routeHit, postDelayMs = 2200L)
                jumped = true
                break
            }
            // 在获取途径区域内向上滑动查看更多关卡
            ctx.swipeRelative(0.50f, 0.76f, 0.50f, 0.56f, durationMs = 380L, postDelayMs = 700L)
        }

        if (!jumped) {
            ctx.log("获取途径中未找到「${preset.stageCode}」（可能今日 3/3 次数已用完或未解锁）")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        // 4. 在异常关卡详情页点击「复盘」-> 校准次数 -> 确定 -> 结束
        if (ctx.waitAndTapText("复盘", roi = NormalizedRoi(0.10f, 0.65f, 0.65f, 0.92f), timeoutMs = 4500L, postDelayMs = 1100L)) {
            val dialog = ctx.captureAndOcr()
            if (dialog != null && (dialog.findContains("体力不足") != null || dialog.findContains("未名晶片") != null)) {
                ctx.status("体力不足，安全取消异常复盘")
                CommonPopupHandler.clearPopups(ctx)
            } else {
                if (CommonPopupHandler.adjustSweepCountStrict(ctx, targetTimes)) {
                    if (ctx.waitAndTapText("确定", roi = NormalizedRoi(0.45f, 0.50f, 0.90f, 0.82f), timeoutMs = 3000L, postDelayMs = 2500L)) {
                        ctx.waitAndTapAnyAlias(
                            listOf("结束"),
                            exact = true,
                            roi = NormalizedRoi(0.25f, 0.50f, 0.75f, 0.92f),
                            timeoutMs = 15_000L,
                            postDelayMs = 1400L
                        )
                    }
                }
            }
        } else {
            ctx.log("异常关卡 ${preset.stageCode} 今日次数可能已用完或体力不足")
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }
}
