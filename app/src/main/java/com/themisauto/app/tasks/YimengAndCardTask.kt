package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 2. 逸梦：收集花露 -> 若满 100% 自动遍历拖拽填词 -> 若梦笺集齐则自动换下一张梦笺（当前男主全满时自动切换男主）
 */
class YimengTask : DailyTask {
    override val id: String = "yimeng"
    override val title: String = "逸梦（收花露 / 满100%填词 / 自动换卡换男主）"
    override val description: String = "收花露；若满 100% 遍历填词解锁；当前梦笺完成自动换卡或切换下一位男主"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        ctx.status("进入「逸梦」")
        if (!ctx.waitAndTapText("逸梦", roi = NormalizedRoi(0f, 0.85f, 0.30f, 1f), timeoutMs = 4000L, postDelayMs = 2000L)) {
            return
        }

        // 等待逸梦花园场景真正加载完成（出现「珍藏」或「建筑」）并等花露气泡浮出
        ctx.waitForAnyText(listOf("珍藏", "建筑", "选择梦笺"), timeoutMs = 6000L)
        ctx.pause(3000L)

        // 情况 A：进门就已经处于「选择梦笺」状态（上次已完成）
        val initFrame = ctx.captureAndOcr()
        if (initFrame?.findContains("选择梦笺") != null) {
            selectNextDreamCardOrLead(ctx)
            ctx.pause(2000L)
        }

        // 情况 B：高速交替滑屏扫完花丛全部花露（7 行涵盖最底排花，单次 280ms 约 3 秒扫完）
        ctx.status("高速滑屏收集全部花露")
        val sweepYs = listOf(0.375f, 0.420f, 0.465f, 0.510f, 0.555f, 0.600f, 0.645f)
        for ((idx, sy) in sweepYs.withIndex()) {
            val leftToRight = idx % 2 == 0
            val x1 = if (leftToRight) 0.13f else 0.87f
            val x2 = if (leftToRight) 0.87f else 0.13f
            ctx.swipeRelative(x1, sy, x2, sy, durationMs = 280L, postDelayMs = 120L)
        }
        ctx.pause(900L)

        // 检查是否有「加花露 / 加入花露」按钮
        val finalCheck = ctx.captureAndOcr()
        val addBtn = finalCheck?.findContains("加花露") ?: finalCheck?.findContains("加入花露")
        if (addBtn != null) {
            ctx.status("点击「${addBtn.text}」")
            ctx.tapItem(addBtn, postDelayMs = 2200L)
            handleFullDewPuzzleIfTriggered(ctx)
        } else {
            ctx.log("扫完花丛未出现「加花露」，当前无花露可注入")
        }

        // 情况 C：收集左上角 / 右上角 / 右下角「捕梦」建筑产出物
        val dreamCatcherCorners = listOf(
            "左上角" to (0.222f to 0.265f),
            "右上角" to (0.778f to 0.265f),
            "右下角" to (0.736f to 0.773f)
        )
        for ((label, pt) in dreamCatcherCorners) {
            ctx.status("检查并收取$label 捕梦")
            ctx.tapRelative(pt.first, pt.second, postDelayMs = 750L)
            CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
        }

        // 填词完成返回地图后，如果底部出现「选择梦笺」，自动换新卡（必要时换男主）
        val endFrame = ctx.captureAndOcr()
        if (endFrame?.findContains("选择梦笺") != null) {
            selectNextDreamCardOrLead(ctx)
        }

        // 逸梦页顶部只有 < 和 ?，直接点左上角 < 退回主界面
        ctx.tapRelative(0.095f, 0.045f, postDelayMs = 1500L)
        CommonPopupHandler.returnToMainScreen(ctx)
    }

    /**
     * 仅在花露满 100% 触发「梦笺札记 / 填词」时执行：
     * 由于填词错误无惩罚，自动遍历下方词条拖拽到上方空位直至解锁并领奖。
     */
    private suspend fun handleFullDewPuzzleIfTriggered(ctx: AutomationContext) {
        // 先等待可能出现的花露满杯动画 & 云朵界面（「点击任意区域前往梦笺札记」）
        for (i in 0 until 6) {
            val frame = ctx.captureAndOcr() ?: continue
            if (frame.findContains("梦笺札记") != null || frame.findContains("点击任意区域") != null) {
                ctx.status("花露已满 100%，进入梦笺填词")
                ctx.tapRelative(0.50f, 0.55f, postDelayMs = 1500L)
                continue
            }
            if (frame.findContains("获得完整梦笺后解锁") != null || frame.findContains("DREAM") != null) {
                break
            }
            // 若还在逸梦主界面（看到「珍藏」/「建筑」且未触发动画），说明未满 100%，直接退出
            if (frame.findContains("珍藏") != null && frame.findContains("建筑") != null && i >= 1) {
                ctx.log("花露未满 100%，无需填词")
                return
            }
            ctx.pause(1000L, jitterMs = 0L)
        }

        val check = ctx.captureAndOcr() ?: return
        val inPuzzle = check.findContains("获得完整梦笺后解锁") != null ||
            check.findContains("DREAM") != null ||
            check.findContains("____") != null
        if (!inPuzzle) return

        ctx.status("开始遍历填词解锁梦笺...")
        val triedPairs = mutableSetOf<String>()

        repeat(28) {
            val frame = ctx.captureAndOcr() ?: return
            // 已完成解锁或弹出奖励
            if (frame.findContains("获得奖励") != null) {
                ctx.status("梦笺填词完成，领取奖励")
                CommonPopupHandler.clearPopups(ctx)
                ctx.pause(800L)
                // 返回逸梦主界面
                ctx.tapRelative(0.08f, 0.055f, postDelayMs = 1200L)
                return
            }
            // 若已回到逸梦主界面
            if (frame.findContains("珍藏") != null && frame.findContains("建筑") != null) {
                return
            }

            // 1. 提取下方词条区 (y ∈ [0.66, 0.85]) 的候选词
            val chips = frame.items.filter { item ->
                val ry = item.centerY / frame.height.coerceAtLeast(1)
                ry in 0.66f..0.85f &&
                    item.text.length in 1..8 &&
                    !item.text.equals("NEW", ignoreCase = true) &&
                    !item.text.contains("DREAM", ignoreCase = true) &&
                    !item.text.contains("FRAGMENTS", ignoreCase = true)
            }

            // 2. 提取上方正文中的填空位（含下划线 _ 的行，或兜底 4 个段落位置）
            val blankLines = frame.items.filter { item ->
                val ry = item.centerY / frame.height.coerceAtLeast(1)
                ry in 0.09f..0.63f && (item.text.contains("_") || item.text.contains("—"))
            }

            val targetPoints: List<Pair<Float, Float>> = if (blankLines.isNotEmpty()) {
                blankLines.map { it.centerX to it.centerY }
            } else {
                listOf(
                    frame.width * 0.50f to frame.height * 0.12f,
                    frame.width * 0.40f to frame.height * 0.27f,
                    frame.width * 0.50f to frame.height * 0.42f,
                    frame.width * 0.50f to frame.height * 0.56f
                )
            }

            if (chips.isEmpty()) {
                // 可能已全部填完，正在播放解锁立绘，轻点继续
                ctx.tapRelative(0.50f, 0.80f, postDelayMs = 1200L)
                return@repeat
            }

            // 找一个尚未尝试过的 (词条 -> 空位) 组合进行拖拽
            var dragged = false
            outer@ for (chip in chips) {
                for ((slotIdx, pt) in targetPoints.withIndex()) {
                    val key = "${chip.text}#$slotIdx"
                    if (key in triedPairs) continue
                    triedPairs.add(key)
                    ctx.log("尝试填词：「${chip.text}」-> 空位 ${slotIdx + 1}")
                    ctx.swipeAbsolute(chip.centerX, chip.centerY, pt.first, pt.second, durationMs = 360L, postDelayMs = 650L)
                    dragged = true
                    break@outer
                }
            }

            if (!dragged) {
                // 所有组合都试过一轮，清空记录兜底重试一次
                triedPairs.clear()
                ctx.tapRelative(0.50f, 0.80f, postDelayMs = 1000L)
            }
        }
    }

    /**
     * 换一张新梦笺；如果提示「已完成当前角色的所有梦笺」，依次切换底部 4 位男主头像寻找未完成的梦笺。
     */
    private suspend fun selectNextDreamCardOrLead(ctx: AutomationContext) {
        ctx.status("切换新的逸梦梦笺")
        if (!ctx.waitAndTapText("选择梦笺", timeoutMs = 3000L, postDelayMs = 1400L)) {
            return
        }

        // 底部 4 位男主头像的 X 比例（对应实录 sheet_05 最后一格：4 个圆形头像均匀分布）
        val maleLeadXs = listOf(0.20f, 0.40f, 0.60f, 0.80f)

        for (attempt in 0..maleLeadXs.size) {
            val frame = ctx.captureAndOcr() ?: break
            val allDoneForLead = frame.findContains("已完成当前角色的所有梦笺") != null ||
                frame.findContains("请选择其他角色") != null

            if (!allDoneForLead) {
                // 当前角色还有可收集梦笺：点击第一张卡片 (x≈0.22, y≈0.22) 并确认选择
                ctx.status("选择新梦笺卡片")
                ctx.tapRelative(0.22f, 0.22f, postDelayMs = 900L)
                val confirmed = ctx.tapAnyTextOnce(listOf("确认", "确定", "开始收集", "选择"), postDelayMs = 1200L)
                if (confirmed == null) {
                    // 兜底点底部确认按钮区域 (x≈0.50, y≈0.87)
                    ctx.tapRelative(0.50f, 0.87f, postDelayMs = 1200L)
                }
                return
            }

            if (attempt < maleLeadXs.size) {
                ctx.status("当前男主梦笺已全收集，切换下一位男主 (${attempt + 1}/4)")
                ctx.tapRelative(maleLeadXs[attempt], 0.89f, postDelayMs = 1100L)
            }
        }

        ctx.log("所有男主梦笺可能均已收集完成")
        ctx.tapRelative(0.08f, 0.055f, postDelayMs = 1000L)
    }
}

/**
 * 3. 思绪升级（完成每日任务“升级1次思绪”）
 *    优化逻辑：
 *    1) 进入「思绪」列表后优先点「升序」，把低等级未满级卡排到最前面（不再盲点一排 100/100 满级卡）；
 *    2) 在当前屏 OCR 找「X/Y 且 X < Y」或「40/40」的可升级/可进化卡，找不到则向下滑屏翻页（最多 5 页）；
 *    3) 兼容 R 卡最高 70 级、SR/MR/SSR/SSS 最高 100 级：遇 40/40 或 70/70 时切到「进化」页，
 *       仅当确实存在「进化」按钮时才进化升上限，70/70 已满级 R 卡会自动跳过；
 *    4) 回到「强化」页只点击最左边 1 个最低级升级材料并点「升级」。
 */
class CardUpgradeTask : DailyTask {
    override val id: String = "card_upgrade"
    override val title: String = "思绪升级（升序找未满级 / 自动进化）"
    override val description: String = "按升序找未满级卡，兼容 R 卡 70 级上限，可进化先进化，再用最左 1 个最低级材料升级"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) return

        ctx.status("进入「思绪」列表")
        if (!ctx.waitAndTapText("思绪", roi = NormalizedRoi(0.15f, 0.85f, 0.45f, 1f), timeoutMs = 4500L, postDelayMs = 2000L)) {
            return
        }

        ctx.waitForAnyText(listOf("思绪整理", "稀有度", "思绪残影"), timeoutMs = 5000L)
        ctx.pause(500L)

        // 优先点击排序栏的「升序」，把低等级/未满级思绪直接排到最顶部，避免一张张点 100/100 满级卡
        if (ctx.waitAndTapText("升序", roi = NormalizedRoi(0.35f, 0.10f, 0.80f, 0.22f), timeoutMs = 2000L, postDelayMs = 900L)) {
            ctx.log("已切换为「升序」排列，优先查找低等级思绪")
        }

        // 最多翻 5 页寻找「未满级 (cur < max)」或「可进化 (40/40)」的卡片
        for (page in 0 until 5) {
            val listFrame = ctx.captureAndOcr() ?: break
            val candidates = listFrame.items.mapNotNull { item ->
                val ry = item.centerY / listFrame.height.coerceAtLeast(1)
                if (ry < 0.20f || ry > 0.92f) return@mapNotNull null
                val m = Regex("(\\d+)\\s*/\\s*(\\d+)").find(item.text) ?: return@mapNotNull null
                val cur = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val max = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                // 优先选 cur < max，其次选 40/40（一定可进化），跳过 100/100 和普通 70/70 R卡
                val priority = when {
                    cur < max -> 0
                    cur == 40 && max == 40 -> 1
                    else -> return@mapNotNull null
                }
                Triple(priority, item, "$cur/$max")
            }.sortedBy { it.first }

            for ((_, labelItem, lvText) in candidates) {
                val cx = (labelItem.centerX / listFrame.width.coerceAtLeast(1)).coerceIn(0.10f, 0.90f)
                val cy = ((labelItem.centerY / listFrame.height.coerceAtLeast(1)) - 0.08f).coerceIn(0.20f, 0.88f)
                ctx.status("打开候选思绪 ($lvText)")
                ctx.tapRelative(cx, cy, postDelayMs = 1500L)
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)

                if (ctx.waitForAnyText(listOf("强化", "进化"), timeoutMs = 3000L) != null) {
                    if (tryUpgradeOrEvolveCurrentCard(ctx)) {
                        CommonPopupHandler.returnToMainScreen(ctx)
                        return
                    }
                    // 无法升级/进化（例如 70/70 满级 R 卡），退回列表继续找下一张
                    ctx.tapRelative(0.095f, 0.045f, postDelayMs = 1200L)
                }
            }

            // 本页没有合适的未满级卡，向下滑动翻下一页
            ctx.status("当前页无可用思绪，向下翻页 (${page + 1}/5)")
            ctx.swipeRelative(0.50f, 0.78f, 0.50f, 0.28f, durationMs = 450L, postDelayMs = 1000L)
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

        // 情况 A：已达阶段上限（如 40/40 或 70/70）-> 检查「进化」页是否真正存在可点的「进化」按钮
        if (curLv != null && maxLv != null && curLv >= maxLv) {
            if (maxLv >= 100) {
                ctx.log("该思绪已 100/100 满级，跳过")
                return false
            }
            ctx.status("当前思绪 $curLv/$maxLv，检查是否可进化")
            if (ctx.waitAndTapText("进化", roi = NormalizedRoi(0.25f, 0.65f, 0.55f, 0.78f), timeoutMs = 2500L, postDelayMs = 1100L)) {
                val evolvePage = ctx.captureAndOcr()
                val alreadyMax = evolvePage?.findContains("已达最高") != null ||
                    evolvePage?.findContains("无法进化") != null
                val evolveBtn = evolvePage?.findExact("进化", NormalizedRoi(0.60f, 0.88f, 0.98f, 0.99f))
                if (!alreadyMax && evolveBtn != null) {
                    ctx.status("点击「进化」提升等级上限")
                    ctx.tapItem(evolveBtn, postDelayMs = 2400L)
                    ctx.tapRelative(0.50f, 0.85f, postDelayMs = 1200L)
                    CommonPopupHandler.clearPopups(ctx)
                } else {
                    ctx.log("该思绪（如 R 卡 70/70）已无法继续进化，跳过")
                    return false
                }
            } else {
                return false
            }
        }

        // 切回「强化」页并用最左边的最低级升级材料升级 1 次
        ctx.waitAndTapText("强化", roi = NormalizedRoi(0f, 0.65f, 0.28f, 0.78f), timeoutMs = 2500L, postDelayMs = 900L)
        val enhanceFrame = ctx.captureAndOcr() ?: return false
        if (enhanceFrame.findContains("升级", roi = NormalizedRoi(0.55f, 0.80f, 0.98f, 0.98f)) == null) {
            return false
        }

        ctx.status("选择最左最低级升级材料（1 个）")
        val enhanceTab = enhanceFrame.findContains("强化", roi = NormalizedRoi(0f, 0.60f, 0.35f, 0.78f))
        if (enhanceTab != null && enhanceFrame.height > 0) {
            val matY = (enhanceTab.centerY / enhanceFrame.height + 0.085f).coerceIn(0.74f, 0.84f)
            ctx.tapRelative(0.13f, matY, postDelayMs = 700L)
        } else {
            ctx.tapRelative(0.13f, 0.80f, postDelayMs = 700L)
        }

        ctx.status("点击「升级」")
        ctx.waitAndTapText("升级", roi = NormalizedRoi(0.55f, 0.80f, 0.98f, 0.98f), timeoutMs = 3000L, postDelayMs = 1400L)
        CommonPopupHandler.clearPopups(ctx)
        return true
    }
}
