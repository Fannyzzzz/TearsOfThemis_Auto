package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.engine.StudyConfig
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 5. 进修副本：按主界面自定义次数复盘（会展顾问 / 业务考核，每日每个最多 2 次）
 */
class StudyStageTask : DailyTask {
    override val id: String = "study_stages"
    override val title: String = "进修副本（按自定义次数复盘）"
    override val description: String = "进入事件簿→进修，按下方自定义次数复盘会展顾问与业务考核"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        val expoCount = StudyConfig.getCount("会展顾问")
        val examCount = StudyConfig.getCount("业务考核")
        if (expoCount <= 0 && examCount <= 0) {
            ctx.log("进修副本自定义次数均为 0，跳过进修任务")
            return
        }

        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        ctx.status("进入「事件簿 → 进修」")
        if (!ctx.waitAndTapAnyAlias(
                listOf("事件簿", "事伴簿", "Story"),
                roi = NormalizedRoi(0.55f, 0.65f, 1f, 0.90f),
                timeoutMs = 3500L,
                postDelayMs = 950L
            )
        ) {
            return
        }
        if (!ctx.waitAndTapText("进修", roi = NormalizedRoi(0.25f, 0.84f, 0.75f, 1f), timeoutMs = 3500L, postDelayMs = 950L)) {
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        if (expoCount > 0) {
            runSingleStudy(ctx, stageName = "会展顾问", targetTimes = expoCount)
        }
        if (examCount > 0) {
            runSingleStudy(ctx, stageName = "业务考核", targetTimes = examCount)
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }

    private suspend fun runSingleStudy(
        ctx: AutomationContext,
        stageName: String,
        targetTimes: Int
    ) {
        ctx.status("检查进修：$stageName（目标复盘 ${targetTimes} 次）")
        val frame = ctx.captureAndOcr()
        val entry = frame?.findContains(stageName) ?: return

        ctx.tapItem(entry, postDelayMs = 850L)
        CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)

        // 若进入子关卡地图，找最高关「05」并向右下偏移点关卡方框
        if (ctx.waitForAnyText(listOf("复盘"), timeoutMs = 1500L) == null) {
            val mapFrame = ctx.captureAndOcr()
            val stage05 = mapFrame?.findContains("05", roi = NormalizedRoi(0.10f, 0.12f, 0.92f, 0.85f))
            if (stage05 != null && mapFrame.width > 0 && mapFrame.height > 0) {
                val tapX = ((stage05.centerX / mapFrame.width) + 0.04f).coerceIn(0.10f, 0.92f)
                val tapY = ((stage05.centerY / mapFrame.height) + 0.055f).coerceIn(0.15f, 0.88f)
                ctx.status("点击关卡方框「${stage05.text}」")
                ctx.tapRelative(tapX, tapY, postDelayMs = 800L)
            } else {
                ctx.tapRelative(0.75f, 0.32f, postDelayMs = 800L)
            }
        }

        if (ctx.waitAndTapText("复盘", roi = NormalizedRoi(0.10f, 0.65f, 0.65f, 0.92f), timeoutMs = 2800L, postDelayMs = 650L)) {
            val dialog = ctx.captureAndOcr()
            if (dialog != null && (dialog.findContains("当前关卡可进行次数") != null || dialog.findContains("体力不足") != null)) {
                ctx.log("$stageName 今日免费次数不足或体力不足，取消")
                CommonPopupHandler.clearPopups(ctx)
            } else {
                if (CommonPopupHandler.adjustSweepCountStrict(ctx, targetTimes)) {
                    if (ctx.waitAndTapText("确定", roi = NormalizedRoi(0.45f, 0.50f, 0.90f, 0.82f), timeoutMs = 2500L, postDelayMs = 1200L)) {
                        // 循环确认彻底点掉「通关奖励 -> 结束」，避免动画未播完导致首击失效
                        CommonPopupHandler.dismissSweepResult(ctx)
                    }
                }
            }
        } else {
            ctx.log("$stageName 今日次数可能已用完")
        }

        // 退出关卡详情回到进修列表
        repeat(3) {
            val after = ctx.captureAndOcr() ?: return
            if (after.findContains("进修副本") != null) return
            if (after.findContains("事件概述") != null || after.findContains("推荐战力") != null) {
                ctx.tapRelative(0.50f, 0.885f, postDelayMs = 500L)
            } else {
                ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 650L)
            }
        }
    }
}
