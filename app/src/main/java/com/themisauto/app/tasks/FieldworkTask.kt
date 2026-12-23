package com.themisauto.app.tasks

import com.themisauto.app.engine.AttributeColor
import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.engine.FieldworkConfig
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 6. 外勤委托（按主界面自定义「每个区打几个，最多 5 个」执行 + 按 BOSS 属性自动换编组 + 庭审）
 *    蓝色 -> 编组1，红色 -> 编组2，绿色 -> 编组3。
 */
class FieldworkTask : DailyTask {
    override val id: String = "fieldwork"
    override val title: String = "外勤委托（按自定义区分配 + 自动换编组）"
    override val description: String = "按下方各区次数分配执行，蓝→编组1 / 红→编组2 / 绿→编组3"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        val plan = FieldworkConfig.activePlan()
        if (plan.isEmpty()) {
            ctx.log("外勤各区次数均为 0，跳过外勤任务")
            return
        }

        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        ctx.status("进入「未名日程 → 外勤」")
        if (!ctx.waitAndTapAnyAlias(
                listOf("未名日程", "未名口程"),
                roi = NormalizedRoi(0.75f, 0.85f, 1f, 1f),
                timeoutMs = 4500L,
                postDelayMs = 1100L
            )
        ) {
            return
        }
        if (!ctx.waitAndTapText("外勤", roi = NormalizedRoi(0.65f, 0.72f, 1f, 0.88f), timeoutMs = 4000L, postDelayMs = 4000L)) {
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        // 若在大地图（未出现「切换」/「疲劳值」），先点「法律援助」再进入第一个目标区
        val firstDistrict = plan.first().first
        val mapFrame = ctx.captureAndOcr()
        if (mapFrame != null && mapFrame.findContains("切换") == null && mapFrame.findContains("疲劳值") == null) {
            val legalAid = mapFrame.findContains("法律援助")
            if (legalAid != null) {
                ctx.tapItem(legalAid, postDelayMs = 1500L)
            }
            val districtFrame = ctx.captureAndOcr()
            val targetEntry = districtFrame?.findContains(firstDistrict) ?: districtFrame?.findContains("区")
            if (targetEntry != null) {
                ctx.status("进入外勤区域：${targetEntry.text}")
                ctx.tapItem(targetEntry, postDelayMs = 2000L)
            }
        }

        ctx.waitForAnyText(listOf("切换", "疲劳值", "劳值"), timeoutMs = 6000L)

        // 按用户自定义的每个区域次数依次执行
        for ((districtName, targetCount) in plan) {
            ctx.status("准备前往「$districtName」（计划打 $targetCount 次）")
            if (!switchToDistrict(ctx, districtName)) {
                ctx.log("未能切换到「$districtName」，跳过该区域")
                continue
            }

            var doneInDistrict = 0
            var retries = 0
            while (doneInDistrict < targetCount && retries < 4) {
                val frame = ctx.captureAndOcr() ?: break

                // 1. 优先处理庭审委托（带「剩余血量」），不计入普通委托次数
                val lawsuit = frame.findContains("剩余血量", roi = NormalizedRoi(0f, 0.14f, 1f, 0.80f))
                if (lawsuit != null) {
                    ctx.status("发现庭审委托，自动换组并辩论")
                    ctx.tapItem(lawsuit, postDelayMs = 1600L)
                    if (ctx.waitForAnyText(listOf("开始辩论", "BOSS属性"), timeoutMs = 5500L) != null) {
                        selectTeamByBossColor(ctx)
                        if (ctx.waitAndTapText("开始辩论", timeoutMs = 4000L, postDelayMs = 2200L)) {
                            CommonPopupHandler.waitForBattleFinish(ctx)
                        }
                    }
                    continue
                }

                // 2. 疲劳已满 50/50 或「委托搜寻中」 -> 提前结束全部外勤
                if (frame.findContains("50/50") != null || frame.findContains("委托搜寻中") != null) {
                    ctx.status("今日外勤疲劳已满或搜寻中，结束外勤")
                    CommonPopupHandler.returnToMainScreen(ctx)
                    return
                }

                // 3. 查找普通委托气泡
                val mapRoi = NormalizedRoi(0.02f, 0.16f, 0.98f, 0.80f)
                val commission = frame.findContains("疲劳值", mapRoi) ?: frame.findContains("劳值", mapRoi)
                if (commission == null) {
                    retries++
                    ctx.log("「$districtName」暂未识别到委托气泡 ($retries/4)")
                    ctx.pause(1200L)
                    continue
                }

                ctx.status("「$districtName」第 ${doneInDistrict + 1}/$targetCount 次委托")
                ctx.tapItem(commission, postDelayMs = 1300L)

                if (ctx.waitAndTapText("开始处理", timeoutMs = 4500L, postDelayMs = 1600L)) {
                    CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
                    if (ctx.waitForAnyText(listOf("开始辩论", "BOSS属性"), timeoutMs = 5500L) != null) {
                        selectTeamByBossColor(ctx)
                        if (ctx.waitAndTapText("开始辩论", timeoutMs = 4000L, postDelayMs = 2200L)) {
                            CommonPopupHandler.waitForBattleFinish(ctx)
                            doneInDistrict++
                            retries = 0
                        }
                    }
                } else {
                    retries++
                }
            }

            // 打完本区计划次数后，再检查一次是否刚好刷出了庭审委托
            val postFrame = ctx.captureAndOcr()
            val postLawsuit = postFrame?.findContains("剩余血量", roi = NormalizedRoi(0f, 0.14f, 1f, 0.80f))
            if (postLawsuit != null) {
                ctx.status("「$districtName」刷出庭审委托，顺手完成")
                ctx.tapItem(postLawsuit, postDelayMs = 1600L)
                if (ctx.waitForAnyText(listOf("开始辩论", "BOSS属性"), timeoutMs = 5500L) != null) {
                    selectTeamByBossColor(ctx)
                    if (ctx.waitAndTapText("开始辩论", timeoutMs = 4000L, postDelayMs = 2200L)) {
                        CommonPopupHandler.waitForBattleFinish(ctx)
                    }
                }
            }
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }

    /**
     * 通过检查右下角区域名（如「长滩区」「嘉南区」）并点击右侧切区箭头，切换到指定区域。
     */
    private suspend fun switchToDistrict(ctx: AutomationContext, targetDistrict: String): Boolean {
        val labelRoi = NormalizedRoi(0.55f, 0.78f, 0.98f, 0.96f)
        repeat(5) {
            val frame = ctx.captureAndOcr() ?: return false
            if (frame.findContains(targetDistrict, labelRoi) != null ||
                frame.findContains(targetDistrict.removeSuffix("区"), labelRoi) != null
            ) {
                ctx.log("当前已在目标区域：$targetDistrict")
                return true
            }
            ctx.status("切换区域寻找「$targetDistrict」...")
            ctx.tapRelative(0.96f, 0.48f, postDelayMs = 1500L)
        }
        return false
    }

    private suspend fun selectTeamByBossColor(ctx: AutomationContext) {
        val (frame, color) = ctx.detectColorRightOfText("BOSS属性")
        val targetTeam = FieldworkConfig.getTeamForColor(color)
        if (targetTeam == null) {
            ctx.log("未能识别 BOSS 属性颜色，保持当前编组")
            return
        }

        val topRightRoi = NormalizedRoi(0.50f, 0.02f, 0.96f, 0.10f)
        val currentTeamItem = frame?.findContains("编组", roi = topRightRoi)
        if (currentTeamItem != null && currentTeamItem.text.contains(targetTeam)) {
            ctx.status("BOSS属性=${color.name}，当前已是$targetTeam")
            return
        }

        ctx.status("BOSS属性=${color.name}，切换至$targetTeam")
        if (currentTeamItem != null) {
            ctx.tapItem(currentTeamItem, postDelayMs = 800L)
        } else {
            ctx.tapRelative(0.78f, 0.055f, postDelayMs = 800L)
        }

        val switched = ctx.waitAndTapText(
            targetTeam,
            roi = NormalizedRoi(0.45f, 0.08f, 0.96f, 0.45f),
            timeoutMs = 2500L,
            postDelayMs = 900L
        )
        if (!switched) {
            ctx.log("下拉列表未找到「$targetTeam」，请确认编组名称为 编组1/编组2/编组3")
        }
    }
}
