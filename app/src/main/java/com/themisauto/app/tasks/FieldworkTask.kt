package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.engine.FieldworkConfig
import com.themisauto.app.ocr.NormalizedRoi
import com.themisauto.app.ocr.OcrFrame

/**
 * 6. 外勤委托（按主界面自定义「每个区打几个，最多 5 个」执行 + 按 BOSS 属性自动换编组 + 完整处理新刷出的庭审委托 + 在区域内领右下角成就奖励）
 */
class FieldworkTask : DailyTask {
    override val id: String = "fieldwork"
    override val title: String = "外勤委托（自定义各区次数与编组）"
    override val description: String = "按自定义各区次数执行，自动换编组、打完新刷出的庭审委托，并在区域内领右下角成就奖励"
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
                roi = NormalizedRoi(0.75f, 0.84f, 1f, 1f),
                timeoutMs = 3500L,
                postDelayMs = 650L
            )
        ) {
            return
        }
        if (!ctx.waitAndTapText("外勤", roi = NormalizedRoi(0.65f, 0.72f, 1f, 0.88f), timeoutMs = 3000L, postDelayMs = 1100L)) {
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        val firstDistrict = plan.first().first
        val enteredDistrictMap = enterAnyFieldworkDistrict(ctx, firstDistrict)
        if (!enteredDistrictMap) {
            ctx.log("未能进入外勤区域地图，返回主界面")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        for ((districtName, targetCount) in plan) {
            ctx.status("准备前往「$districtName」（计划打 $targetCount 次）")
            if (!switchToDistrict(ctx, districtName)) {
                ctx.log("未能切换到「$districtName」，跳过该区域")
                continue
            }

            var doneInDistrict = 0
            var retries = 0
            while (doneInDistrict < targetCount && retries < 4) {
                // 优先等待并打完当前区域内出现的新庭审委托（即使刚打满 50/50 也要先打庭审！）
                if (handleSpawnedLawsuits(ctx, districtName)) {
                    retries = 0
                    continue
                }

                val frame = ctx.captureAndOcr() ?: break

                // 疲劳已满 50/50 或「委托搜寻中」-> 确认没有刷出庭审委托后，直接在本区右下角领成就奖励并结束
                if (frame.findContains("50/50") != null || frame.findContains("委托搜寻中") != null) {
                    // 再静候一拍确认没有正在弹出的「出现庭审委托」红幅
                    if (handleSpawnedLawsuits(ctx, districtName, waitForBanner = true)) {
                        continue
                    }
                    ctx.status("今日外勤疲劳已满或搜寻中，检查本区右下角成就奖励")
                    claimFieldworkAchievementsInDistrict(ctx)
                    CommonPopupHandler.returnToMainScreen(ctx)
                    return
                }

                val mapRoi = NormalizedRoi(0.02f, 0.16f, 0.98f, 0.80f)
                val commission = frame.findContains("疲劳值", mapRoi) ?: frame.findContains("劳值", mapRoi)
                if (commission == null) {
                    retries++
                    ctx.log("「$districtName」暂未识别到委托气泡 ($retries/4)")
                    ctx.pause(700L)
                    continue
                }

                ctx.status("「$districtName」第 ${doneInDistrict + 1}/$targetCount 次委托")
                ctx.tapItem(commission, postDelayMs = 750L)

                if (ctx.waitAndTapText("开始处理", timeoutMs = 3500L, postDelayMs = 950L)) {
                    CommonPopupHandler.clearPopups(ctx, maxAttempts = 1)
                    if (ctx.waitForAnyText(listOf("开始辩论", "BOSS属性"), timeoutMs = 4500L) != null) {
                        selectTeamByBossColor(ctx)
                        if (ctx.waitAndTapText("开始辩论", timeoutMs = 3000L, postDelayMs = 1200L)) {
                            CommonPopupHandler.waitForBattleFinish(ctx)
                            doneInDistrict++
                            retries = 0
                            // 打完立刻检查是否新刷出了「出现庭审委托」新任务并顺手打完
                            handleSpawnedLawsuits(ctx, districtName, waitForBanner = true)
                        }
                    }
                } else {
                    retries++
                }
            }

            // 本区计划次数打完后，最后再确认一次是否刷出了新的庭审委托
            handleSpawnedLawsuits(ctx, districtName, waitForBanner = true)
        }

        // 所有区域打完后，确认当前仍在单个区域地图内（而非四区总览页），点击右下角 Lv.XX 徽章领成就奖励
        claimFieldworkAchievementsInDistrict(ctx)
        CommonPopupHandler.returnToMainScreen(ctx)
    }

    /**
     * 检查并完成当前区域内刷出的庭审委托（包括刚打完第 5 次时先弹出「出现庭审委托」横幅、2 秒后才浮现「剩余血量」卡片的情况）。
     * 返回 true 表示确实打完了一场庭审。
     */
    private suspend fun handleSpawnedLawsuits(
        ctx: AutomationContext,
        districtName: String,
        waitForBanner: Boolean = false
    ): Boolean {
        var foughtAny = false
        if (waitForBanner) {
            ctx.pause(900L)
        }

        repeat(3) {
            val frame = ctx.captureAndOcr() ?: return foughtAny

            // 仅当屏幕正中 (y ∈ [0.34, 0.58]) 出现红色横幅「出现庭审委托」时才等待刷新！
            // （彻底避开左上角常驻的「完成此地区5次委托后出现庭审委托 (0/5)」，防止平时误判！）
            val centerBanner = frame.findExact("出现庭审委托", NormalizedRoi(0.20f, 0.34f, 0.80f, 0.58f))
            if (centerBanner != null && frame.findContains("剩余血量") == null) {
                ctx.status("检测到中央横幅「出现庭审委托」，等待庭审任务刷新...")
                ctx.waitForAnyText(listOf("剩余血量"), timeoutMs = 3800L)
                ctx.pause(350L)
                return@repeat
            }

            // 真正的庭审委托卡片特征：无论对手是谁、血量多少，地图中区必带「剩余血量」
            val mapRoi = NormalizedRoi(0.02f, 0.17f, 0.98f, 0.78f)
            val lawsuit = frame.findContains("剩余血量", mapRoi)
            if (lawsuit == null) {
                return foughtAny
            }

            ctx.status("「$districtName」发现新刷出的庭审委托，开始处理")
            ctx.tapItem(lawsuit, postDelayMs = 950L)

            // 兼容：有些庭审点卡片后直接进组队页「开始辩论」，有些先弹卡片需点「开始处理 / 前往庭审」
            if (ctx.waitForAnyText(listOf("开始辩论", "BOSS属性"), timeoutMs = 1500L) == null) {
                ctx.waitAndTapAnyAlias(
                    listOf("开始处理", "前往庭审", "开始庭审", "前往"),
                    timeoutMs = 2000L,
                    postDelayMs = 900L
                )
            }

            if (ctx.waitForAnyText(listOf("开始辩论", "BOSS属性"), timeoutMs = 4500L) != null) {
                selectTeamByBossColor(ctx)
                if (ctx.waitAndTapText("开始辩论", timeoutMs = 3000L, postDelayMs = 1200L)) {
                    CommonPopupHandler.waitForBattleFinish(ctx)
                    foughtAny = true
                    ctx.pause(900L)
                } else {
                    return foughtAny
                }
            } else {
                return foughtAny
            }
        }
        return foughtAny
    }

    private fun isInsideDistrictMap(frame: OcrFrame): Boolean {
        return frame.findContains("疲劳值") != null ||
            frame.findContains("劳值") != null ||
            frame.findContains("委托搜寻中") != null ||
            frame.findContains("所有区域疲劳值共用") != null
    }

    private suspend fun enterAnyFieldworkDistrict(ctx: AutomationContext, preferredDistrict: String): Boolean {
        val allDistricts = listOf(preferredDistrict, "长滩区", "嘉南区", "锦兰区", "滨河区").distinct()
        ctx.waitForAnyText(
            listOf("法律援助", "专项咨询", "律所荣誉", "疲劳值", "劳值", "长滩区", "嘉南区", "锦兰区", "滨河区"),
            timeoutMs = 6000L
        )

        repeat(6) {
            val frame = ctx.captureAndOcr() ?: return@repeat
            if (isInsideDistrictMap(frame)) return true

            val districtHit = allDistricts.firstNotNullOfOrNull { name ->
                frame.findContains(name, NormalizedRoi(0f, 0.60f, 0.96f, 0.95f))
            }
            if (districtHit != null) {
                ctx.status("进入外勤区域：${districtHit.text}")
                ctx.tapItem(districtHit, postDelayMs = 1100L)
                return@repeat
            }

            val legalAid = frame.findContains("法律援助", NormalizedRoi(0.45f, 0.78f, 0.99f, 0.96f))
            if (legalAid != null) {
                ctx.status("点击「法律援助」展开四区")
                ctx.tapItem(legalAid, postDelayMs = 950L)
            } else {
                val aidY = if (ctx.isTallScreen) 0.875f else 0.885f
                ctx.status("按坐标点击右下角「法律援助」")
                ctx.tapRelative(0.77f, aidY, postDelayMs = 950L)
            }
        }
        return ctx.waitForAnyText(listOf("疲劳值", "劳值", "委托搜寻中", "所有区域疲劳值共用"), timeoutMs = 3000L) != null
    }

    /**
     * 仅在单个区域地图内部（右下角有 Lv.XX 圆形徽章）点击进入「成就总览」领取可领奖励：
     * 若当前意外处于四区总览页，先进入任一区域后再点右下角 Lv.XX 徽章。
     */
    private suspend fun claimFieldworkAchievementsInDistrict(ctx: AutomationContext) {
        var mapFrame = ctx.captureAndOcr() ?: return

        // 如果当前不在单个区域地图内（例如在四区选择页，没有右下角 Lv.XX 徽章），先进一个区
        if (!isInsideDistrictMap(mapFrame)) {
            ctx.log("当前不在单个区域地图内，先进入区域再检查右下角成就奖励")
            if (!enterAnyFieldworkDistrict(ctx, "长滩区")) return
            mapFrame = ctx.captureAndOcr() ?: return
            if (!isInsideDistrictMap(mapFrame)) return
        }

        ctx.status("检查本区右下角成就奖励")
        val lvBadge = mapFrame.findContains("Lv.", NormalizedRoi(0.72f, 0.78f, 0.99f, 0.96f))
        if (lvBadge != null) {
            ctx.tapItem(lvBadge, postDelayMs = 850L)
        } else {
            // 实测单个区域内右下角 Lv.XX 圆形徽章精确位于 (0.865, 0.875)
            ctx.tapRelative(0.865f, 0.875f, postDelayMs = 850L)
        }

        if (ctx.waitForAnyText(listOf("成就总览", "初级", "高级"), timeoutMs = 2500L) != null) {
            claimAllVisibleAchievementButtons(ctx)

            // 顺手切一下「初级」检查是否有初级成就待领
            if (ctx.waitAndTapText("初级", roi = NormalizedRoi(0.50f, 0.08f, 0.82f, 0.19f), timeoutMs = 1200L, postDelayMs = 550L)) {
                claimAllVisibleAchievementButtons(ctx)
            }

            // 退回区域地图
            ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 650L)
        }
    }

    private suspend fun claimAllVisibleAchievementButtons(ctx: AutomationContext) {
        repeat(6) {
            val frame = ctx.captureAndOcr() ?: return
            val claimBtn = frame.findExact("领取", NormalizedRoi(0.65f, 0.14f, 0.98f, 0.85f))
            if (claimBtn != null) {
                ctx.status("领取外勤成就奖励")
                ctx.tapItem(claimBtn, postDelayMs = 650L)
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
            } else {
                return
            }
        }
    }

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
            ctx.tapRelative(0.96f, 0.48f, postDelayMs = 850L)
        }
        return false
    }

    /**
     * 按 BOSS 属性颜色自动切换编组：
     * 1) 优先按默认名「编组1~5」精确匹配；
     * 2) 兼容已修改自定义编组名（如「逻辑队 / 左然队」）的玩家：若下拉列表未找到「编组X」，
     *    自动按编组下拉列表从上到下的第 N 项位置点击选择！
     */
    private suspend fun selectTeamByBossColor(ctx: AutomationContext) {
        val (frame, color) = ctx.detectColorRightOfText("BOSS属性")
        val targetTeam = FieldworkConfig.getTeamForColor(color)
        val targetIndex = FieldworkConfig.getTeamIndexForColor(color)
        if (targetTeam == null || targetIndex == null) {
            ctx.log("未能识别 BOSS 属性颜色，保持当前编组")
            return
        }

        val topRightRoi = NormalizedRoi(0.50f, 0.02f, 0.96f, 0.13f)
        val currentTeamItem = frame?.findContains("编组", roi = topRightRoi)
        if (currentTeamItem != null && currentTeamItem.text.contains(targetTeam)) {
            ctx.status("BOSS属性=${color.name}，当前已是$targetTeam")
            return
        }

        ctx.status("BOSS属性=${color.name}，切换至第 $targetIndex 编组 ($targetTeam)")
        if (currentTeamItem != null) {
            ctx.tapItem(currentTeamItem, postDelayMs = 550L)
        } else {
            // 玩家改过编组名时顶部下拉框中心固定位于 (0.76, topBarY)
            ctx.tapRelative(0.76f, ctx.topBarY, postDelayMs = 550L)
        }

        val dropdownTop = (ctx.topBarY + 0.022f).coerceIn(0.05f, 0.14f)
        val dropdownBottom = (ctx.topBarY + 0.38f).coerceAtMost(0.54f)
        val dropdownRoi = NormalizedRoi(0.48f, dropdownTop, 0.94f, dropdownBottom)

        // 先按默认名「编组X」匹配
        val switchedByName = ctx.waitAndTapText(
            targetTeam,
            roi = dropdownRoi,
            timeoutMs = 1400L,
            postDelayMs = 550L
        )
        if (switchedByName) return

        // 兼容自定义编组名：读取下拉列表内全部文本项，按 Y 从上到下分组，直接点第 targetIndex 项
        val dropFrame = ctx.captureAndOcr()
        if (dropFrame != null && dropFrame.height > 0) {
            val rowItems = dropFrame.items
                .filter { item ->
                    val rx = item.centerX / dropFrame.width.coerceAtLeast(1)
                    val ry = item.centerY / dropFrame.height
                    rx in 0.52f..0.92f && ry in dropdownTop..dropdownBottom && item.text.length <= 14
                }
                .sortedBy { it.centerY }
            val distinctRows = mutableListOf<com.themisauto.app.ocr.OcrTextItem>()
            for (item in rowItems) {
                val last = distinctRows.lastOrNull()
                if (last == null || (item.centerY - last.centerY) / dropFrame.height > 0.022f) {
                    distinctRows.add(item)
                }
            }
            val slotItem = distinctRows.getOrNull(targetIndex - 1)
            if (slotItem != null) {
                ctx.status("兼容自定义编组名：点击下拉第 $targetIndex 项「${slotItem.text}」")
                ctx.tapItem(slotItem, postDelayMs = 550L)
                return
            }
        }

        // 兜底按等距行高点击第 targetIndex 项
        val fallbackSlotY = (ctx.topBarY + 0.052f + (targetIndex - 1) * 0.046f).coerceIn(0.08f, 0.48f)
        ctx.log("按槽位坐标点击编组第 $targetIndex 项")
        ctx.tapRelative(0.76f, fallbackSlotY, postDelayMs = 550L)
    }
}
