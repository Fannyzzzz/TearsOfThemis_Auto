package com.themisauto.app.tasks

import com.themisauto.app.engine.AnomalyConfig
import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 7. 异常关卡（每日 3 次，排在外勤委托之后执行）：
 *    通过「主界面左上头像 -> 背包 -> 慢速无惯性翻页找目标道具（防滑过头） -> 获取途径 -> 异常关卡 -> 复盘」一键直达。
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

        // 1. 点击主界面左上角个人头像 (0.09, topBarY) -> 进入个人名片 -> 点击「背包」
        ctx.status("打开个人名片进入「背包」（目标：${preset.label}）")
        ctx.tapRelative(0.09f, ctx.topBarY, postDelayMs = 800L)

        val tappedBag = ctx.waitAndTapText(
            "背包",
            roi = NormalizedRoi(0.65f, 0.35f, 1f, 0.75f),
            timeoutMs = 2500L,
            postDelayMs = 800L
        )
        if (!tappedBag) {
            val cardFrame = ctx.captureAndOcr()
            if (cardFrame != null && (cardFrame.findContains("个人名片") != null || cardFrame.findContains("收集度") != null)) {
                ctx.log("OCR 未命中「背包」，按坐标点击右侧背包按钮 (0.90, 0.56)")
                ctx.tapRelative(0.90f, 0.56f, postDelayMs = 800L)
            } else {
                ctx.log("未找到「背包」按钮，返回主界面")
                CommonPopupHandler.returnToMainScreen(ctx)
                return
            }
        }

        ctx.waitForAnyText(listOf("道具", "消耗品", "收藏品"), timeoutMs = 3500L)
        // 确保处于「道具」分类页
        ctx.waitAndTapText("道具", roi = NormalizedRoi(0.03f, 0.09f, 0.35f, 0.20f), timeoutMs = 1200L, postDelayMs = 450L)

        // 2. 在背包「道具」列表超慢速短步翻页查找目标道具（每次仅拖 0.24 屏高耗时 720ms，消除惯性飞滑漏行）
        val itemRoi = NormalizedRoi(0f, 0.14f, 1f, 0.98f)
        var foundItem = false
        var lastSignature = ""
        var sameBottomCount = 0

        for (page in 0 until 14) {
            val frame = ctx.captureAndOcr() ?: break
            val hit = preset.ocrAliases.firstNotNullOfOrNull { alias -> frame.findContains(alias, itemRoi) }
            if (hit != null) {
                ctx.status("找到道具「${hit.text}」，打开获取途径")
                val tapX = (hit.centerX / frame.width.coerceAtLeast(1)).coerceIn(0.08f, 0.92f)
                val tapY = ((hit.centerY / frame.height.coerceAtLeast(1)) - 0.045f).coerceIn(0.16f, 0.94f)
                ctx.tapRelative(tapX, tapY, postDelayMs = 650L)
                foundItem = true
                break
            }

            // 检测是否已滑到底部（连续两次底栏文本完全一致）
            val sig = frame.items
                .filter { it.centerY / frame.height.coerceAtLeast(1) in 0.70f..0.95f }
                .joinToString("|") { it.text }
            if (sig.isNotEmpty() && sig == lastSignature) {
                sameBottomCount++
                if (sameBottomCount >= 2) {
                    ctx.log("已翻到背包底部，尝试回扫确认一次")
                    break
                }
            } else {
                sameBottomCount = 0
                lastSignature = sig
            }

            ctx.status("背包翻页寻找「${preset.displayName}」(${page + 1}/14)")
            ctx.swipeRelative(0.50f, 0.68f, 0.50f, 0.44f, durationMs = 720L, postDelayMs = 450L)
        }

        // 若向下扫描偶发漏识别，向上慢速回扫最多 4 步兜底
        if (!foundItem) {
            for (back in 0 until 4) {
                ctx.swipeRelative(0.50f, 0.42f, 0.50f, 0.72f, durationMs = 650L, postDelayMs = 450L)
                val frame = ctx.captureAndOcr() ?: break
                val hit = preset.ocrAliases.firstNotNullOfOrNull { alias -> frame.findContains(alias, itemRoi) }
                if (hit != null) {
                    ctx.status("回扫找到道具「${hit.text}」，打开获取途径")
                    val tapX = (hit.centerX / frame.width.coerceAtLeast(1)).coerceIn(0.08f, 0.92f)
                    val tapY = ((hit.centerY / frame.height.coerceAtLeast(1)) - 0.045f).coerceIn(0.16f, 0.94f)
                    ctx.tapRelative(tapX, tapY, postDelayMs = 650L)
                    foundItem = true
                    break
                }
            }
        }

        if (!foundItem) {
            ctx.log("背包中未找到「${preset.displayName}」（可能尚未拥有该道具），跳过异常任务")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        // 3. 在道具详情弹窗的「获取途径」列表内滑动查找对应异常关卡
        val stageAliases = listOf(
            "异常关卡${preset.stageCode}",
            preset.stageCode,
            preset.stageCode.removePrefix("0")
        )
        var jumped = false
        for (scroll in 0 until 6) {
            val frame = ctx.captureAndOcr() ?: break
            val header = frame.findContains("获取途径")
            val headerY = if (header != null && frame.height > 0) {
                (header.centerY / frame.height).coerceIn(0.42f, 0.58f)
            } else {
                0.50f
            }
            val routeRoi = NormalizedRoi(0.08f, headerY, 0.92f, (headerY + 0.25f).coerceAtMost(0.82f))
            val routeHit = stageAliases.firstNotNullOfOrNull { kw -> frame.findContains(kw, routeRoi) }
            if (routeHit != null) {
                ctx.status("跳转「${routeHit.text}」")
                ctx.tapItem(routeHit, postDelayMs = 1100L)
                jumped = true
                break
            }
            val startY = (headerY + 0.19f).coerceAtMost(0.73f)
            val endY = (headerY + 0.05f).coerceAtLeast(0.50f)
            ctx.log("在获取途径列表内滑动查找 ${preset.stageCode} (${scroll + 1}/6)")
            ctx.swipeRelative(0.50f, startY, 0.50f, endY, durationMs = 450L, postDelayMs = 480L)
        }

        if (!jumped) {
            ctx.log("获取途径中未找到「${preset.stageCode}」（可能今日 3/3 次数已用完或未解锁）")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        // 4. 在异常关卡详情页点击「复盘」-> 严格校准次数 -> 确定 -> 彻底点掉「结束」
        if (ctx.waitAndTapText("复盘", roi = NormalizedRoi(0.10f, 0.65f, 0.65f, 0.92f), timeoutMs = 4000L, postDelayMs = 650L)) {
            val dialog = ctx.captureAndOcr()
            if (dialog != null && (dialog.findContains("体力不足") != null || dialog.findContains("未名晶片") != null)) {
                ctx.status("体力不足，安全取消异常复盘")
                CommonPopupHandler.clearPopups(ctx)
            } else {
                if (CommonPopupHandler.adjustSweepCountStrict(ctx, targetTimes)) {
                    if (ctx.waitAndTapText("确定", roi = NormalizedRoi(0.45f, 0.50f, 0.90f, 0.82f), timeoutMs = 2500L, postDelayMs = 1200L)) {
                        CommonPopupHandler.dismissSweepResult(ctx)
                    }
                }
            }
        } else {
            ctx.log("异常关卡 ${preset.stageCode} 今日次数可能已用完或体力不足")
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }
}
