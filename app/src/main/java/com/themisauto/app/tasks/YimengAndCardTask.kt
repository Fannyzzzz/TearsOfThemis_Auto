package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi
import kotlin.math.abs

/**
 * 2. 逸梦：收集花露 -> 若满 100% 自动遍历拖拽填词 -> 若梦笺集齐则自动换下一张梦笺（当前男主全满时自动切换男主）
 */
class YimengTask : DailyTask {
    override val id: String = "yimeng"
    override val title: String = "逸梦（收花露 / 满100%填词 / 换卡）"
    override val description: String = "收花露；若满 100% 遍历填词解锁；当前梦笺完成自动换卡或切换下一位男主"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        ctx.status("进入「逸梦」")
        val tappedYimeng = ctx.waitAndTapText(
            "逸梦",
            roi = NormalizedRoi(0f, 0.84f, 0.25f, 1f),
            timeoutMs = 2000L,
            postDelayMs = 900L
        )
        if (!tappedYimeng) {
            ctx.log("底栏 OCR 未命中「逸梦」，按坐标点击左下第 1 格")
            ctx.tapRelative(0.10f, ctx.bottomTabY, postDelayMs = 900L)
        }

        if (ctx.waitForAnyText(listOf("珍藏", "建筑", "选择梦笺"), timeoutMs = 5500L) == null) {
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }
        ctx.pause(1300L)

        val initFrame = ctx.captureAndOcr()
        if (initFrame?.findContains("选择梦笺") != null) {
            selectNextDreamCardOrLead(ctx)
            ctx.pause(1000L)
        }

        // 两轮加密高速滑屏（分批监测：若滑动过程中花露自动满 100% 跳转至云朵/选词填字界面，立刻停止滑屏并无缝切入填词！）
        ctx.status("双轮高速滑屏收集全部花露")
        val allSweeps = listOf(
            0.36f to true, 0.40f to false, 0.44f to true, 0.48f to false,
            0.52f to true, 0.56f to false, 0.60f to true, 0.64f to false,
            0.62f to true, 0.58f to false, 0.54f to true, 0.50f to false,
            0.46f to true, 0.42f to false, 0.38f to true
        )
        var enteredPuzzleMidSweep = false
        for ((idx, pair) in allSweeps.withIndex()) {
            val (sy, leftToRight) = pair
            val x1 = if (leftToRight) 0.12f else 0.88f
            val x2 = if (leftToRight) 0.88f else 0.12f
            ctx.swipeRelative(x1, sy, x2, sy, durationMs = 200L, postDelayMs = 45L)

            // 每 4 次滑动检查一次是否仍在逸梦花园，防止中途自动进入选词游戏却继续盲滑导致崩溃
            if ((idx + 1) % 4 == 0 && idx < allSweeps.lastIndex) {
                val midFrame = ctx.captureAndOcr()
                if (midFrame != null && !isOnYimengGarden(midFrame)) {
                    ctx.status("滑动中检测到已触发梦笺填词界面，立刻停止滑屏转入填词")
                    enteredPuzzleMidSweep = true
                    break
                }
            }
        }

        if (enteredPuzzleMidSweep) {
            handleFullDewPuzzleIfTriggered(ctx)
        } else {
            ctx.pause(550L)
            val dropletRoi = NormalizedRoi(0.32f, 0.74f, 0.68f, 0.94f)
            val finalCheck = ctx.captureAndOcr()
            if (finalCheck != null && !isOnYimengGarden(finalCheck)) {
                ctx.status("扫完后已在填词/过渡界面，直接执行梦笺填词")
                handleFullDewPuzzleIfTriggered(ctx)
            } else {
                val addBtn = finalCheck?.findContains("加花露", dropletRoi)
                    ?: finalCheck?.findContains("加入花露", dropletRoi)
                    ?: finalCheck?.findContains("加入", dropletRoi)
                    ?: finalCheck?.findContains("花露", dropletRoi)
                val full100Btn = finalCheck?.findContains("100%", dropletRoi)

                if (addBtn != null) {
                    ctx.status("点击底部水滴「加入花露」")
                    ctx.tapRelative(0.50f, 0.84f, postDelayMs = 1500L)
                    handleFullDewPuzzleIfTriggered(ctx)
                } else if (full100Btn != null) {
                    ctx.status("检测到花露已满 100%，点击底部水滴前往填词")
                    ctx.tapRelative(0.50f, 0.84f, postDelayMs = 1500L)
                    handleFullDewPuzzleIfTriggered(ctx)
                } else {
                    ctx.log("扫完花丛未出现「加入花露」或「100%」，当前无花露可注入")
                }
            }
        }

        // 确认已回到逸梦花园再收 3 个角落捕梦（防止不在花园时误点）
        val beforeCorners = ctx.captureAndOcr()
        if (beforeCorners != null && isOnYimengGarden(beforeCorners)) {
            val dreamCatcherCorners = if (ctx.isTallScreen) {
                listOf(
                    "左上角" to (0.24f to 0.29f),
                    "右上角" to (0.78f to 0.28f),
                    "右下角" to (0.76f to 0.67f)
                )
            } else {
                listOf(
                    "左上角" to (0.222f to 0.265f),
                    "右上角" to (0.778f to 0.265f),
                    "右下角" to (0.736f to 0.740f)
                )
            }
            for ((label, pt) in dreamCatcherCorners) {
                ctx.status("检查并收取$label 捕梦")
                ctx.tapRelative(pt.first, pt.second, postDelayMs = 420L)
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 1)
            }
        }

        val endFrame = ctx.captureAndOcr()
        if (endFrame?.findContains("选择梦笺") != null) {
            selectNextDreamCardOrLead(ctx)
        }

        ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 750L)
        CommonPopupHandler.returnToMainScreen(ctx)
    }

    private fun isOnYimengGarden(frame: com.themisauto.app.ocr.OcrFrame): Boolean {
        return frame.findContains("珍藏") != null || frame.findContains("建筑") != null
    }

    private suspend fun handleFullDewPuzzleIfTriggered(ctx: AutomationContext) {
        val dropletRoi = NormalizedRoi(0.32f, 0.74f, 0.68f, 0.94f)
        for (i in 0 until 7) {
            val frame = ctx.captureAndOcr() ?: continue
            val onGarden = isOnYimengGarden(frame)

            // 情况 1：已经进入填词页面（含「获得完整梦笺后解锁」/ DREAM / 下划线）
            if (frame.findContains("获得完整梦笺后解锁") != null ||
                frame.findContains("DREAM") != null ||
                frame.findContains("____") != null
            ) {
                break
            }

            // 情况 2：花露满 100% 自动弹出的云朵过渡界面（「点击任意区域前往梦笺札记」）或水杯满杯过渡画面
            if (frame.findContains("点击任意区域") != null ||
                (!onGarden && frame.findContains("梦笺札记") != null) ||
                (!onGarden && frame.items.size <= 3)
            ) {
                ctx.status("花露已满 100%，点击进入梦笺填词")
                ctx.tapRelative(0.50f, 0.55f, postDelayMs = 1100L)
                continue
            }

            // 情况 3：仍在逸梦花园，但水滴显示已满 100%（需要手动再点一次底部水滴才会触发填词！）
            if (onGarden && frame.findContains("100%", dropletRoi) != null) {
                ctx.status("水滴已满 100% 未自动跳转，手动点击水滴进入填词")
                ctx.tapRelative(0.50f, 0.84f, postDelayMs = 1300L)
                continue
            }

            // 情况 4：仍在逸梦花园且水滴还有「加入 / 花露」（未注完，再点一次）
            if (onGarden && (frame.findContains("加入", dropletRoi) != null || frame.findContains("花露", dropletRoi) != null)) {
                ctx.status("继续注入剩余花露")
                ctx.tapRelative(0.50f, 0.84f, postDelayMs = 1300L)
                continue
            }

            if (onGarden && i >= 1) {
                ctx.log("花露未满 100%，无需填词")
                return
            }
            ctx.pause(650L, jitterMs = 0L)
        }

        val check = ctx.captureAndOcr() ?: return
        val inPuzzle = !isOnYimengGarden(check)
        if (!inPuzzle) return

        ctx.status("开始遍历填词解锁梦笺...")
        val triedPairs = mutableSetOf<String>()
        var emptyChipRounds = 0

        repeat(32) {
            val frame = ctx.captureAndOcr() ?: return
            if (isOnYimengGarden(frame)) {
                return
            }
            if (frame.findContains("获得奖励") != null) {
                ctx.status("梦笺填词完成，领取奖励")
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
                ctx.pause(450L)
                // 领完奖后可能停在插画页（底部居中 × 在 0.50, 0.85）或完整梦笺页（左上 <）
                ctx.tapRelative(0.50f, 0.85f, postDelayMs = 650L)
                val afterX = ctx.captureAndOcr()
                if (afterX != null && !isOnYimengGarden(afterX)) {
                    ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 750L)
                }
                return
            }
            if (frame.findContains("点击任意区域") != null) {
                ctx.tapRelative(0.50f, 0.55f, postDelayMs = 900L)
                return@repeat
            }

            val chips = frame.items.filter { item ->
                val ry = item.centerY / frame.height.coerceAtLeast(1)
                ry in 0.66f..0.85f &&
                    item.text.length in 1..8 &&
                    !item.text.equals("NEW", ignoreCase = true) &&
                    !item.text.contains("DREAM", ignoreCase = true) &&
                    !item.text.contains("FRAGMENTS", ignoreCase = true)
            }

            val blankLines = frame.items.filter { item ->
                val ry = item.centerY / frame.height.coerceAtLeast(1)
                ry in 0.09f..0.63f && (item.text.contains("_") || item.text.contains("—"))
            }

            // 精确估算下划线「____」在整句内的水平 X 坐标，而不是只拖到整句正中间
            val targetPoints: List<Pair<Float, Float>> = if (blankLines.isNotEmpty()) {
                blankLines.map { item ->
                    val idx = item.text.indexOf('_').takeIf { it >= 0 }
                        ?: item.text.indexOf('—').takeIf { it >= 0 }
                        ?: (item.text.length / 2)
                    val ratio = ((idx + 1.5f) / item.text.length.coerceAtLeast(1)).coerceIn(0.10f, 0.90f)
                    val targetX = item.bounds.left + item.bounds.width() * ratio
                    targetX to item.centerY
                }
            } else {
                listOf(
                    frame.width * 0.50f to frame.height * 0.14f,
                    frame.width * 0.40f to frame.height * 0.28f,
                    frame.width * 0.50f to frame.height * 0.42f,
                    frame.width * 0.50f to frame.height * 0.55f
                )
            }

            // 选完所有词后会出现全屏插画弹窗（底部正中 0.50, 0.85 有白色 ×，无文字词条）或里程碑弹窗
            if (chips.isEmpty()) {
                emptyChipRounds++
                ctx.status("已选完词，点击下方关闭按钮 × ($emptyChipRounds)")
                ctx.tapRelative(0.50f, 0.850f, postDelayMs = 750L)
                if (emptyChipRounds >= 3) {
                    // 若已在完整梦笺正文页（左上角有 <），点左上角 < 退回逸梦花园
                    ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 750L)
                }
                return@repeat
            }
            emptyChipRounds = 0

            var dragged = false
            outer@ for (chip in chips) {
                for ((slotIdx, pt) in targetPoints.withIndex()) {
                    val key = "${chip.text}#$slotIdx"
                    if (key in triedPairs) continue
                    triedPairs.add(key)
                    ctx.log("尝试填词：「${chip.text}」-> 空位 ${slotIdx + 1}")
                    ctx.swipeAbsolute(chip.centerX, chip.centerY, pt.first, pt.second, durationMs = 300L, postDelayMs = 400L)
                    dragged = true
                    break@outer
                }
            }

            if (!dragged) {
                triedPairs.clear()
                ctx.tapRelative(0.50f, 0.850f, postDelayMs = 650L)
            }
        }
    }

    private suspend fun selectNextDreamCardOrLead(ctx: AutomationContext) {
        ctx.status("切换新的逸梦梦笺")
        if (!ctx.waitAndTapText("选择梦笺", timeoutMs = 2500L, postDelayMs = 800L)) {
            return
        }

        val maleLeadXs = listOf(0.20f, 0.40f, 0.60f, 0.80f)

        for (attempt in 0..maleLeadXs.size) {
            val frame = ctx.captureAndOcr() ?: break
            val allDoneForLead = frame.findContains("已完成当前角色的所有梦笺") != null ||
                frame.findContains("请选择其他角色") != null

            if (!allDoneForLead) {
                ctx.status("选择新梦笺卡片")
                ctx.tapRelative(0.22f, 0.22f, postDelayMs = 550L)
                val confirmed = ctx.tapAnyTextOnce(listOf("确认", "确定", "开始收集", "选择"), postDelayMs = 750L)
                if (confirmed == null) {
                    ctx.tapRelative(0.50f, 0.87f, postDelayMs = 750L)
                }
                return
            }

            if (attempt < maleLeadXs.size) {
                ctx.status("当前男主梦笺已全收集，切换下一位男主 (${attempt + 1}/4)")
                ctx.tapRelative(maleLeadXs[attempt], 0.89f, postDelayMs = 650L)
            }
        }

        ctx.log("所有男主梦笺可能均已收集完成")
        ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 650L)
    }
}

/**
 * 3. 思绪升级（完成每日任务“升级1次思绪”）
 *    关键修复：
 *    1) 过滤掉一行合并多个等级的 OCR 整行项，避免把点击坐标算到两张卡中间缝隙；
 *    2) 由于「39/40」右对齐在卡片右下角，将 X 吸附到 4 列卡面精确中心 (0.155 / 0.385 / 0.615 / 0.845)，
 *       Y 向上偏移到立绘中心 (labelY - 0.095)，点击后若未进详情页自动补点一次；
 *    3) 校准 9:20 详情页「强化/进化」栏 (y=0.630) 与最左材料 (y=0.710) 坐标，确保稳定选中最左 1 个低级材料。
 */
class CardUpgradeTask : DailyTask {
    override val id: String = "card_upgrade"
    override val title: String = "思绪升级（升序未满级 / 自动进化）"
    override val description: String = "按升序找未满级卡，兼容 R 卡 70 级上限，可进化先进化，再用最左 1 个最低级材料升级"
    override val defaultEnabled: Boolean = true

    private val cardColumnCenters = listOf(0.155f, 0.385f, 0.615f, 0.845f)

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        ctx.status("进入「思绪」列表")
        val tappedCard = ctx.waitAndTapAnyAlias(
            listOf("思绪", "思结", "思堵"),
            roi = NormalizedRoi(0.16f, 0.84f, 0.44f, 0.99f),
            timeoutMs = 1800L,
            postDelayMs = 850L
        )
        if (!tappedCard) {
            ctx.log("OCR 未命中「思绪」，按底栏坐标进入 (0.295, ${"%.3f".format(ctx.bottomTabY)})")
            ctx.tapRelative(0.295f, ctx.bottomTabY, postDelayMs = 950L)
        }

        if (ctx.waitForAnyText(listOf("思绪整理", "稀有度", "思绪残影", "升序"), timeoutMs = 4500L) == null) {
            ctx.log("未能确认进入「思绪」列表，返回主界面")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        if (ctx.waitAndTapText("升序", roi = NormalizedRoi(0.35f, 0.10f, 0.80f, 0.24f), timeoutMs = 1500L, postDelayMs = 700L)) {
            ctx.log("已切换为「升序」排列，优先查找低等级思绪")
        }

        val ratioRegex = Regex("(\\d+)\\s*/\\s*(\\d+)")
        for (page in 0 until 5) {
            val listFrame = ctx.captureAndOcr() ?: break
            val candidates = listFrame.items.mapNotNull { item ->
                val ry = item.centerY / listFrame.height.coerceAtLeast(1)
                if (ry < 0.24f || ry > 0.94f) return@mapNotNull null
                // 跳过同一行合并了多张卡等级的整行文本（只取拆分后的单个词框），防止 centerX 落到卡缝里
                val matches = ratioRegex.findAll(item.text).toList()
                if (matches.size != 1) return@mapNotNull null
                val m = matches.first()
                val cur = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val max = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                val priority = when {
                    cur < max -> 0
                    cur == 40 && max == 40 -> 1
                    else -> return@mapNotNull null
                }
                val rawX = (item.centerX / listFrame.width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
                // 「X/Y」位于卡片右下角，略向左偏 0.03 后吸附到 4 列卡面正中心
                val snappedX = cardColumnCenters.minByOrNull { abs(it - (rawX - 0.03f)) } ?: rawX
                val cardY = (ry - 0.095f).coerceIn(0.24f, 0.86f)
                Triple(priority, snappedX to cardY, "$cur/$max")
            }.distinctBy { (_, pt, _) ->
                "${(pt.first * 10).toInt()}_${(pt.second * 10).toInt()}"
            }.sortedBy { it.first }

            for ((_, cardPt, lvText) in candidates) {
                ctx.status("打开候选思绪 ($lvText)")
                ctx.tapRelative(cardPt.first, cardPt.second, postDelayMs = 850L)
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 1)

                var opened = ctx.waitForAnyText(listOf("强化", "进化", "说服力", "防御力"), timeoutMs = 1800L) != null
                if (!opened) {
                    // 偶尔列表刚排序完首击未响应，向卡面中心再补点一次
                    ctx.tapRelative(cardPt.first, cardPt.second, postDelayMs = 850L)
                    opened = ctx.waitForAnyText(listOf("强化", "进化", "说服力", "防御力"), timeoutMs = 1800L) != null
                }

                if (opened) {
                    if (tryUpgradeOrEvolveCurrentCard(ctx)) {
                        CommonPopupHandler.returnToMainScreen(ctx)
                        return
                    }
                    ctx.tapRelative(0.10f, ctx.topBarY, postDelayMs = 650L)
                }
            }

            ctx.status("当前页无可用思绪，向下翻页 (${page + 1}/5)")
            ctx.swipeRelative(0.50f, 0.78f, 0.50f, 0.30f, durationMs = 450L, postDelayMs = 550L)
        }

        ctx.log("翻页后未找到可升级或可进化的思绪，返回主界面")
        CommonPopupHandler.returnToMainScreen(ctx)
    }

    private suspend fun tryUpgradeOrEvolveCurrentCard(ctx: AutomationContext): Boolean {
        val frame = ctx.captureAndOcr() ?: return false
        val lvMatch = frame.items.firstNotNullOfOrNull { Regex("(\\d+)\\s*/\\s*(\\d+)").find(it.text) }
        val curLv = lvMatch?.groupValues?.get(1)?.toIntOrNull()
        val maxLv = lvMatch?.groupValues?.get(2)?.toIntOrNull()
        ctx.log("当前思绪等级：$curLv/$maxLv")

        // 9:20 实测「强化 / 进化」标签在 y=0.630，9:16 在 y≈0.68，统一放宽 ROI 至 0.58..0.76
        val tabYMin = 0.58f
        val tabYMax = 0.76f

        if (curLv != null && maxLv != null && curLv >= maxLv) {
            if (maxLv >= 100) {
                ctx.log("该思绪已 100/100 满级，跳过")
                return false
            }
            ctx.status("当前思绪 $curLv/$maxLv，检查是否可进化")
            if (ctx.waitAndTapText("进化", roi = NormalizedRoi(0.24f, tabYMin, 0.55f, tabYMax), timeoutMs = 2000L, postDelayMs = 650L)) {
                val evolvePage = ctx.captureAndOcr()
                val alreadyMax = evolvePage?.findContains("已达最高") != null ||
                    evolvePage?.findContains("无法进化") != null
                val evolveBtn = evolvePage?.findExact("进化", NormalizedRoi(0.60f, 0.80f, 0.98f, 0.99f))
                if (!alreadyMax && evolveBtn != null) {
                    ctx.status("点击「进化」提升等级上限")
                    ctx.tapItem(evolveBtn, postDelayMs = 1500L)
                    ctx.tapRelative(0.50f, 0.85f, postDelayMs = 700L)
                    CommonPopupHandler.clearPopups(ctx)
                } else {
                    ctx.log("该思绪（如 R 卡 70/70）已无法继续进化，跳过")
                    return false
                }
            } else {
                return false
            }
        }

        var enhanceFrame = ctx.captureAndOcr() ?: return false
        if (enhanceFrame.findContains("升级", roi = NormalizedRoi(0.55f, 0.78f, 0.98f, 0.98f)) == null) {
            ctx.waitAndTapText("强化", roi = NormalizedRoi(0f, tabYMin, 0.28f, tabYMax), timeoutMs = 1800L, postDelayMs = 550L)
            enhanceFrame = ctx.captureAndOcr() ?: return false
            if (enhanceFrame.findContains("升级", roi = NormalizedRoi(0.55f, 0.78f, 0.98f, 0.98f)) == null) {
                return false
            }
        }

        // 9:20 实测最左「法理之谕 I」中心在 (0.15, 0.71)，位于「强化」(y=0.630) 正下方 +0.080
        ctx.status("选择最左最低级升级材料（1 个）")
        val enhanceTab = enhanceFrame.findContains("强化", roi = NormalizedRoi(0f, tabYMin, 0.35f, tabYMax))
        val matY = if (enhanceTab != null && enhanceFrame.height > 0) {
            (enhanceTab.centerY / enhanceFrame.height + 0.080f).coerceIn(0.66f, 0.84f)
        } else {
            if (ctx.isTallScreen) 0.71f else 0.77f
        }
        ctx.tapRelative(0.15f, matY, postDelayMs = 450L)

        ctx.status("点击「升级」")
        val upgraded = ctx.waitAndTapText("升级", roi = NormalizedRoi(0.55f, 0.78f, 0.98f, 0.98f), timeoutMs = 2000L, postDelayMs = 800L)
        if (!upgraded) {
            ctx.tapRelative(0.83f, if (ctx.isTallScreen) 0.86f else 0.90f, postDelayMs = 800L)
        }
        CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
        return true
    }
}
