package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 4. NXX 基地一条龙（实测校准版）：
 *    基地大厅 -> 资源申请 -> 资料室 -> 返回基地大厅并等待渲染完成 -> 贡献酬谢（含重试确保进入并领取）-> 返回主界面
 */
class BaseAndAnalysisTask : DailyTask {
    override val id: String = "nxx_base"
    override val title: String = "NXX 基地（资源 / 解析 / 酬谢）"
    override val description: String = "资源申请一键领取、资料室收取与派发解析、基地贡献酬谢领取"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        ctx.status("进入「基地&沙龙」")
        val tappedTab = ctx.waitAndTapAnyAlias(
            listOf("基地&沙龙", "基地沙龙", "沙龙", "基地", "基址"),
            roi = NormalizedRoi(0.62f, 0.84f, 0.84f, 0.99f),
            timeoutMs = 2000L,
            postDelayMs = 600L
        )
        if (!tappedTab) {
            ctx.tapRelative(0.70f, ctx.bottomTabY, postDelayMs = 600L)
        }

        val enteredBase = ctx.waitAndTapAnyAlias(
            listOf("基地", "基址"),
            roi = NormalizedRoi(0.45f, 0.74f, 0.72f, 0.88f),
            timeoutMs = 1500L,
            postDelayMs = 950L
        )
        if (!enteredBase) {
            val popupCheck = ctx.captureAndOcr()
            val salonHit = popupCheck?.findContains("沙龙", NormalizedRoi(0.68f, 0.74f, 0.95f, 0.89f))
            if (salonHit != null && popupCheck.height > 0) {
                val popupY = (salonHit.centerY / popupCheck.height).coerceIn(0.77f, 0.88f)
                ctx.status("锚定弹出栏「沙龙」同行左侧点击「基地」")
                ctx.tapRelative(0.58f, popupY, postDelayMs = 950L)
            } else {
                val fallbackY = if (ctx.isTallScreen) 0.82f else 0.855f
                ctx.status("兜底点击弹出栏「基地」")
                ctx.tapRelative(0.58f, fallbackY, postDelayMs = 950L)
            }
        }

        ctx.waitForAnyText(listOf("资料室", "研修室", "休闲沙龙", "资源申请"), timeoutMs = 6000L)

        // 2. 进入「资源申请」
        ctx.status("进入「资源申请」")
        val hallFrame = ctx.captureAndOcr()
        val resBtn = hallFrame?.findContains("资源申请", NormalizedRoi(0.50f, 0.62f, 0.98f, 0.80f))
            ?: hallFrame?.findContains("资源", NormalizedRoi(0.55f, 0.62f, 0.98f, 0.78f))
        if (resBtn != null) {
            ctx.tapItem(resBtn, postDelayMs = 750L)
        } else {
            val dataBtn = hallFrame?.findContains("资料室", NormalizedRoi(0.50f, 0.72f, 0.98f, 0.86f))
            if (dataBtn != null && hallFrame.height > 0) {
                val targetY = ((dataBtn.centerY / hallFrame.height) - 0.085f).coerceIn(0.66f, 0.76f)
                ctx.log("通过「资料室」锚点点击正上方「资源申请」")
                ctx.tapRelative(0.77f, targetY, postDelayMs = 750L)
            } else {
                ctx.log("兜底坐标点击「资源申请」")
                ctx.tapRelative(0.77f, 0.715f, postDelayMs = 750L)
            }
        }

        if (ctx.waitForAnyText(listOf("资源变更", "审批通过", "等待审批", "正在审批"), timeoutMs = 3500L) != null) {
            ctx.status("资源申请：点击右下角「一键领取」")
            if (ctx.waitAndTapAnyAlias(
                    listOf("一键领取", "-键领取", "键领取"),
                    roi = NormalizedRoi(0.60f, 0.84f, 0.99f, 0.99f),
                    timeoutMs = 1800L,
                    postDelayMs = 750L
                )
            ) {
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
            }
        } else {
            ctx.log("未能确认进入「资源申请」页面")
        }

        // 3. 进入「资料室」
        ctx.status("进入「资料室」")
        val enteredData = ctx.waitAndTapText(
            "资料室",
            roi = NormalizedRoi(0.02f, 0.84f, 0.45f, 0.99f),
            timeoutMs = 2000L,
            postDelayMs = 800L
        ) || ctx.waitAndTapText("资料室", timeoutMs = 1800L, postDelayMs = 800L)

        if (enteredData && ctx.waitForAnyText(listOf("进行中的解析数量", "解析完成", "今日可刷新次数", "资料室"), timeoutMs = 3500L) != null) {
            val dataFrame = ctx.captureAndOcr()
            if (dataFrame?.findContains("解析完成") != null ||
                dataFrame?.findContains("一键领取", NormalizedRoi(0.60f, 0.84f, 0.99f, 0.99f)) != null ||
                dataFrame?.findContains("-键领取", NormalizedRoi(0.60f, 0.84f, 0.99f, 0.99f)) != null
            ) {
                ctx.status("资料室：点击右下角「一键领取」")
                if (ctx.waitAndTapAnyAlias(
                        listOf("一键领取", "-键领取", "键领取"),
                        roi = NormalizedRoi(0.60f, 0.84f, 0.99f, 0.99f),
                        timeoutMs = 1800L,
                        postDelayMs = 850L
                    )
                ) {
                    // 循环确认彻底关掉「解析结果」弹窗（避免弹窗未关闭导致后续漏点「一键解析」）
                    repeat(3) {
                        val popFrame = ctx.captureAndOcr() ?: return@repeat
                        if (popFrame.findContains("解析结果") != null || popFrame.findContains("深度解析完成") != null) {
                            ctx.status("关闭「解析结果」弹窗")
                            ctx.tapRelative(0.50f, 0.855f, postDelayMs = 700L)
                        } else if (popFrame.findContains("获得奖励") != null) {
                            ctx.tapRelative(0.50f, 0.80f, postDelayMs = 550L)
                        } else {
                            return@repeat
                        }
                    }
                    CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
                }
            }

            // 3.2 派发新的案件解析：先检查是否已经 5/5；未满则优先点「一键解析」（OCR + 右下角坐标双保险）
            val beforeParse = ctx.captureAndOcr()
            if (beforeParse?.findContains("5/5") == null) {
                val oneKeyParse = ctx.waitAndTapAnyAlias(
                    listOf("一键解析", "-键解析", "键解析", "一键派发"),
                    roi = NormalizedRoi(0.60f, 0.84f, 0.99f, 0.99f),
                    timeoutMs = 1800L,
                    postDelayMs = 800L
                )
                if (!oneKeyParse) {
                    // 浅蓝玻璃底按钮偶发 OCR 漏认 -> 直接点击右下角「一键解析」坐标
                    ctx.status("资料室：点击右下角「一键解析」")
                    ctx.tapRelative(0.84f, ctx.bottomClaimY, postDelayMs = 800L)
                }

                // 验证是否已成功派发满 5/5，未满再逐槽点右侧「+」兜底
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
                        ctx.tapRelative(0.84f, y, postDelayMs = 400L)
                    }
                }
            } else {
                ctx.log("资料室解析已满 (5/5)")
            }

            // 返回基地大厅，并主动等待大厅完全渲染（避免过渡动画期间把点击右上角 Lv.4 吞掉）
            ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 900L)
            ctx.waitForAnyText(listOf("研修室", "休闲沙龙", "资源申请", "Lv."), timeoutMs = 4500L)
            ctx.pause(300L)
        }

        // 4. 领取每日/每周贡献酬谢（最多尝试点右上角 Lv.X 徽章 2 次，确保真正进入酬谢页）
        ctx.status("检查基地贡献酬谢")
        var enteredReward = false
        for (attempt in 1..2) {
            val hallAgain = ctx.captureAndOcr()
            val lvBadge = hallAgain?.findContains("Lv.", NormalizedRoi(0.75f, 0.16f, 0.99f, 0.30f))
            if (lvBadge != null) {
                ctx.tapItem(lvBadge, postDelayMs = 800L)
            } else {
                val badgeY = if (ctx.isTallScreen) 0.230f else 0.220f
                ctx.tapRelative(0.875f, badgeY, postDelayMs = 800L)
            }
            if (ctx.waitForAnyText(listOf("贡献奖励", "每日酬谢", "每周酬谢", "领取奖励", "奖励已领取"), timeoutMs = 2200L) != null) {
                enteredReward = true
                break
            }
            ctx.log("尚未进入贡献酬谢页，重试点击右上角徽章 ($attempt/2)")
        }

        if (enteredReward) {
            ctx.pause(350L)
            claimAllBaseRewardsLoop(ctx)
        } else {
            ctx.log("未能进入基地贡献酬谢页面")
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }

    /**
     * 基地贡献酬谢完整领奖循环：
     * 点「领取奖励」后，若有礼盒会出现「点击开启」及多次「获得奖励」（如每日+每周酬谢同时发放），
     * 持续处理全部「点击开启 / 获得奖励 / 领取奖励」，直到确认界面回到「奖励已领取」才返回！
     */
    private suspend fun claimAllBaseRewardsLoop(ctx: AutomationContext) {
        var clickedAnyClaim = false
        for (step in 0 until 12) {
            val frame = ctx.captureAndOcr() ?: continue

            // 1. 优先处理礼盒「点击开启」：不能只点下方文字，必须点「点击开启」正上方的礼盒本体！
            val openBox = frame.findContains("点击开启") ?: frame.findContains("开启")
            if (openBox != null && frame.findContains("奖励已领取") == null && frame.height > 0) {
                val boxY = if (step % 2 == 0) {
                    ((openBox.centerY / frame.height) - 0.14f).coerceIn(0.36f, 0.56f)
                } else {
                    0.48f
                }
                ctx.status("点击上方酬谢礼盒开启奖励")
                ctx.tapRelative(0.50f, boxY, postDelayMs = 800L)
                clickedAnyClaim = true
                continue
            }

            // 2. 处理「获得奖励」或「点击继续」弹窗
            if (frame.findContains("获得奖励") != null || frame.findContains("点击继续") != null) {
                ctx.log("收下酬谢奖励弹窗")
                ctx.tapRelative(0.50f, 0.80f, postDelayMs = 600L)
                clickedAnyClaim = true
                continue
            }

            // 3. 确认是否已全部领取完毕
            if (frame.findContains("奖励已领取") != null) {
                ctx.log("基地贡献酬谢已全部领取完毕")
                return
            }

            // 4. 在贡献奖励页点击「领取奖励」（OCR + 9:20 实测坐标 (0.50, 0.785) 双保险）
            val onRewardPage = frame.findContains("贡献奖励") != null ||
                frame.findContains("每日酬谢") != null ||
                frame.findContains("每周酬谢") != null
            if (onRewardPage) {
                val claimBtn = listOf("领取奖励", "一键领取", "领取").firstNotNullOfOrNull { kw ->
                    frame.findContains(kw, NormalizedRoi(0.20f, 0.68f, 0.85f, 0.90f))
                }
                if (claimBtn != null) {
                    ctx.status("点击基地酬谢「${claimBtn.text}」")
                    ctx.tapItem(claimBtn, postDelayMs = 850L)
                    clickedAnyClaim = true
                    continue
                }
                if (!clickedAnyClaim) {
                    val claimY = if (ctx.isTallScreen) 0.785f else 0.80f
                    ctx.status("点击基地酬谢「领取奖励」")
                    ctx.tapRelative(0.50f, claimY, postDelayMs = 850L)
                    clickedAnyClaim = true
                    continue
                }
                // 已点过领取且页内既无「领取奖励」也无弹窗，再等一下看是否有后续弹窗
                ctx.pause(450L)
            } else {
                // 处于礼盒开箱过渡画面（尚未看到贡献奖励页），轻点屏幕中下部推进开箱动画
                ctx.log("推进酬谢礼盒开箱动画 (${step + 1}/12)")
                ctx.tapRelative(0.50f, 0.72f, postDelayMs = 650L)
            }
        }
    }
}
