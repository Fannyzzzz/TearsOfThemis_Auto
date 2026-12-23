package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 4. NXX 基地一条龙（实测校准版）：
 *    基地大厅 -> 资源申请（一键领取）-> 资料室（一键领取 -> 关闭解析结果 -> 一键解析/派发至 5/5）-> 贡献酬谢 -> 返回主界面
 */
class BaseAndAnalysisTask : DailyTask {
    override val id: String = "nxx_base"
    override val title: String = "NXX 基地（资源 / 解析 / 酬谢）"
    override val description: String = "资源申请一键领取、资料室收取与派发解析、基地贡献酬谢领取"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        // 1. 主界面底栏点「基地&沙龙」-> 点弹出栏左侧「基地」
        ctx.status("进入「基地&沙龙」")
        val tappedTab = ctx.waitAndTapAnyAlias(
            listOf("基地&沙龙", "基地沙龙", "沙龙", "基地", "基址"),
            roi = NormalizedRoi(0.62f, 0.89f, 0.83f, 0.99f),
            timeoutMs = 3500L,
            postDelayMs = 1100L
        )
        if (!tappedTab) {
            ctx.tapRelative(0.71f, 0.94f, postDelayMs = 1100L)
        }

        val enteredBase = ctx.waitAndTapAnyAlias(
            listOf("基地", "基址"),
            roi = NormalizedRoi(0.45f, 0.76f, 0.72f, 0.89f),
            timeoutMs = 3000L,
            postDelayMs = 3800L
        )
        if (!enteredBase) {
            val popupCheck = ctx.captureAndOcr()
            if (popupCheck?.findContains("沙龙", NormalizedRoi(0.68f, 0.76f, 0.92f, 0.89f)) != null) {
                ctx.status("点击弹出栏左侧「基地」按钮")
                ctx.tapRelative(0.61f, 0.855f, postDelayMs = 3800L)
            } else {
                ctx.log("未找到弹出的「基地」子入口，返回主界面")
                CommonPopupHandler.returnToMainScreen(ctx)
                return
            }
        }

        // 等待基地大厅加载完成（出现「资料室」/「研修室」/「休闲沙龙」）
        ctx.waitForAnyText(listOf("资料室", "研修室", "休闲沙龙", "资源申请"), timeoutMs = 6000L)

        // 2. 进入「资源申请」：优先 OCR，若因深色玻璃底+叹号角标导致漏认，锚定「资料室」正上方点击
        ctx.status("进入「资源申请」")
        val hallFrame = ctx.captureAndOcr()
        val resBtn = hallFrame?.findContains("资源申请", NormalizedRoi(0.50f, 0.62f, 0.98f, 0.80f))
            ?: hallFrame?.findContains("资源", NormalizedRoi(0.55f, 0.62f, 0.98f, 0.78f))
        if (resBtn != null) {
            ctx.tapItem(resBtn, postDelayMs = 1800L)
        } else {
            val dataBtn = hallFrame?.findContains("资料室", NormalizedRoi(0.50f, 0.72f, 0.98f, 0.86f))
            if (dataBtn != null && hallFrame.height > 0) {
                val targetY = ((dataBtn.centerY / hallFrame.height) - 0.085f).coerceIn(0.66f, 0.76f)
                ctx.log("通过「资料室」锚点点击正上方「资源申请」")
                ctx.tapRelative(0.77f, targetY, postDelayMs = 1800L)
            } else {
                ctx.log("兜底坐标点击「资源申请」")
                ctx.tapRelative(0.77f, 0.715f, postDelayMs = 1800L)
            }
        }

        // 2.1 在「资源申请」页直接点击右下角「一键领取」
        if (ctx.waitForAnyText(listOf("资源变更", "审批通过", "等待审批", "正在审批"), timeoutMs = 4000L) != null) {
            ctx.status("资源申请：点击右下角「一键领取」")
            if (ctx.waitAndTapText("一键领取", roi = NormalizedRoi(0.60f, 0.86f, 0.99f, 0.99f), timeoutMs = 2500L, postDelayMs = 1400L)) {
                CommonPopupHandler.clearPopups(ctx)
            }
        } else {
            ctx.log("未能确认进入「资源申请」页面")
        }

        // 3. 点左下角「资料室」切换过去
        ctx.status("进入「资料室」")
        val enteredData = ctx.waitAndTapText(
            "资料室",
            roi = NormalizedRoi(0.02f, 0.86f, 0.45f, 0.99f),
            timeoutMs = 3000L,
            postDelayMs = 1800L
        ) || ctx.waitAndTapText("资料室", timeoutMs = 2500L, postDelayMs = 1800L)

        if (enteredData && ctx.waitForAnyText(listOf("进行中的解析数量", "解析完成", "今日可刷新次数", "资料室"), timeoutMs = 4000L) != null) {
            // 3.1 若有「解析完成」或底部有「一键领取」，直接点右下角「一键领取」
            val dataFrame = ctx.captureAndOcr()
            if (dataFrame?.findContains("解析完成") != null || dataFrame?.findContains("一键领取", NormalizedRoi(0.60f, 0.86f, 0.99f, 0.99f)) != null) {
                ctx.status("资料室：点击右下角「一键领取」")
                if (ctx.waitAndTapText("一键领取", roi = NormalizedRoi(0.60f, 0.86f, 0.99f, 0.99f), timeoutMs = 2500L, postDelayMs = 1500L)) {
                    // 若弹出「解析结果」弹窗，点击底部 × (0.50, 0.85) 关闭
                    if (ctx.waitForAnyText(listOf("解析结果", "深度解析完成"), timeoutMs = 2500L) != null) {
                        ctx.status("关闭「解析结果」弹窗")
                        ctx.tapRelative(0.50f, 0.85f, postDelayMs = 1200L)
                    } else {
                        CommonPopupHandler.clearPopups(ctx)
                    }
                }
            }

            // 3.2 派发新的案件解析：优先点右下角「一键解析」，否则在确认无「解析完成」后逐槽点右侧「+」直到 5/5
            val oneKeyParse = ctx.waitAndTapAnyAlias(
                listOf("一键解析", "键解析"),
                roi = NormalizedRoi(0.60f, 0.86f, 0.99f, 0.99f),
                timeoutMs = 2000L,
                postDelayMs = 1300L
            )
            if (!oneKeyParse) {
                val afterClaim = ctx.captureAndOcr()
                val stillHasUnclaimed = afterClaim?.findContains("解析完成") != null
                if (!stillHasUnclaimed && afterClaim?.findContains("5/5") == null) {
                    ctx.status("资料室：逐槽派发解析至 5/5")
                    val slotYs = listOf(0.24f, 0.39f, 0.54f, 0.69f, 0.81f)
                    for (y in slotYs) {
                        val f = ctx.captureAndOcr()
                        if (f?.findContains("5/5") != null) {
                            ctx.log("解析槽位已满 (5/5)")
                            break
                        }
                        ctx.tapRelative(0.84f, y, postDelayMs = 700L)
                    }
                } else {
                    ctx.log("资料室解析已满 (5/5) 或无需派发")
                }
            }

            // 返回基地大厅
            ctx.tapRelative(0.095f, 0.045f, postDelayMs = 1500L)
        }

        // 4. 领取每日/每周贡献酬谢（基地大厅右上角 Lv.X 徽章）
        ctx.status("检查基地贡献酬谢")
        val hallAgain = ctx.captureAndOcr()
        val lvBadge = hallAgain?.findContains("Lv.", NormalizedRoi(0.75f, 0.16f, 0.99f, 0.30f))
        if (lvBadge != null) {
            ctx.tapItem(lvBadge, postDelayMs = 1400L)
        } else {
            ctx.tapRelative(0.88f, 0.22f, postDelayMs = 1400L)
        }
        val rewardFrame = ctx.captureAndOcr()
        if (rewardFrame != null && (rewardFrame.findContains("贡献奖励") != null || rewardFrame.findContains("每日酬谢") != null)) {
            if (rewardFrame.findContains("奖励已领取") != null) {
                ctx.log("基地贡献酬谢已领取")
            } else {
                ctx.tapAnyTextOnce(
                    listOf("领取奖励", "一键领取", "领取"),
                    roi = NormalizedRoi(0.20f, 0.70f, 0.85f, 0.92f),
                    postDelayMs = 1500L
                )
                CommonPopupHandler.clearPopups(ctx)
            }
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }
}
