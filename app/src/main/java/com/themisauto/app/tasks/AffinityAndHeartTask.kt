package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 1. 主界面快速摸摸好感（18 次留足余量） + 你我之间全套日常：
 *    自动处理首次进入的「连续签到」弹窗与出差对话 -> 出行准备 -> 回应动态小表情（防二次点击关掉表情条）
 *    -> 进入「此时此刻」自动回复男主消息（点 💬 选下方回复并发送）并记录今日心情 -> 习惯打卡打满 -> 点滴日常领奖 -> 返回主界面
 */
class AffinityAndHeartTask : DailyTask {
    override val id: String = "affinity_heart"
    override val title: String = "主界面互动 & 你我之间"
    override val description: String = "摸摸刷满好感、连续签到、出行物品、回应表情、回复男主消息、记录心情、习惯打卡、点滴领奖"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        if (!CommonPopupHandler.returnToMainScreen(ctx)) {
            ctx.log("未处于主界面，跳过互动任务")
            return
        }

        // 1. 主界面高速摸摸（18 次，间隔 ~220ms，约 4 秒刷满每日 1000 好感并留足余量）
        ctx.status("主界面互动（快速摸摸 18 次刷满好感）")
        val touchPoints = listOf(
            0.50f to 0.30f,
            0.50f to 0.37f,
            0.46f to 0.33f,
            0.54f to 0.33f
        )
        repeat(18) { idx ->
            val (tx, ty) = touchPoints[idx % touchPoints.size]
            ctx.tapRelative(tx, ty, postDelayMs = 200L)
        }
        ctx.pause(350L)

        // 2. 进入左下角粉色「手机 / 你我之间」卡片
        ctx.status("进入「你我之间」")
        ctx.tapRelative(0.095f, if (ctx.isTallScreen) 0.79f else 0.80f, postDelayMs = 950L)

        val phoneFrame = ctx.captureAndOcr()
        if (phoneFrame != null && (phoneFrame.findContains("大数据中心") != null || phoneFrame.findContains("短消息") != null)) {
            ctx.status("在手机界面点击「你我之间」")
            val heartCard = phoneFrame.findContains("你我之间", NormalizedRoi(0f, 0.38f, 0.50f, 0.62f))
            if (heartCard != null) {
                ctx.tapItem(heartCard, postDelayMs = 1100L)
            } else {
                ctx.tapRelative(0.20f, 0.50f, postDelayMs = 1100L)
            }
        }

        val entered = waitForHeartHomeAndHandleEntryPopups(ctx)
        if (!entered) {
            ctx.log("未能进入「你我之间」主界面，返回主界面")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        val topY = ctx.topBarY

        // 2.1 准备下次出行物品
        prepareTravelItem(ctx)

        // 2.2 回应动态小表情
        replyToLatestFeed(ctx, topY)

        // 2.3 进入「此时此刻」：回复男主发的新消息（如有 💬 气泡）+ 记录今日心情
        handleMomentsAndMood(ctx, topY)

        // 2.4 习惯打卡（确保把一个习惯完整打满：高速连点 8 次）
        ctx.status("完成习惯打卡并打满")
        if (ctx.waitAndTapText("习惯打卡", roi = NormalizedRoi(0f, 0.20f, 1f, 0.36f), timeoutMs = 2500L, postDelayMs = 600L)) {
            val habitFrame = ctx.captureAndOcr()
            val habitCandidates = listOf("睡觉", "吃饭", "学习", "工作", "喝水", "拉粑")
            val targetHabit = habitCandidates.firstNotNullOfOrNull { name ->
                habitFrame?.findContains(name, NormalizedRoi(0f, 0.32f, 1f, 0.85f))
            }
            if (targetHabit != null) {
                ctx.status("连续打卡「${targetHabit.text}」直至打满")
                repeat(8) {
                    ctx.tapItem(targetHabit, postDelayMs = 170L)
                }
                ctx.pause(350L)
            }
        }

        // 2.5 领取点滴日常奖励 -> 返回你我之间首页 -> 顶部 🏠 返回游戏主界面
        ctx.status("检查点滴日常奖励")
        if (ctx.waitAndTapText("点滴日常", timeoutMs = 2500L, postDelayMs = 650L)) {
            ctx.tapAnyTextOnce(listOf("可领取", "领取"), postDelayMs = 600L)
            CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
            ctx.tapRelative(0.10f, topY, postDelayMs = 600L)
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }

    /**
     * 回应一条动态小表情：
     * 关键修复：点击「点此回应」是开关（点 1 次弹出表情条，点 2 次会把它关掉！）。
     * 之前若 OCR 漏认卡通字「NICE/WOW」后重试点第 2 次「点此回应」，反而把表情条关了导致兜底点空。
     * 现在只点 1 次「点此回应」，优先点 OCR 命中的 NICE/WOW，未命中则直接点该行正上方 (replyY - 0.045) 的 👍 图标，
     * 再校验该行「点此回应」是否已消失（变成表情），若未消失才试下方偏移。
     */
    private suspend fun replyToLatestFeed(ctx: AutomationContext, topY: Float) {
        ctx.status("回应一条动态")
        if (!ctx.waitAndTapText("最新动态", timeoutMs = 2500L, postDelayMs = 800L)) return

        if (ctx.waitForAnyText(listOf("点此回应"), timeoutMs = 2800L) == null) {
            ctx.log("未找到「点此回应」（今日可能已全部回应）")
            ctx.tapRelative(0.10f, topY, postDelayMs = 650L)
            return
        }
        ctx.pause(350L)

        val feedFrame = ctx.captureAndOcr()
        if (feedFrame != null && feedFrame.height > 0) {
            // 优先选中间靠下区域 (y ∈ [0.28, 0.78]) 的「点此回应」，保证上方有足够空间稳定向上弹出表情条
            val replyBtn = feedFrame.findContains("点此回应", NormalizedRoi(0.65f, 0.28f, 1.0f, 0.78f))
                ?: feedFrame.findContains("点此回应")
            if (replyBtn != null) {
                val replyY = (replyBtn.centerY / feedFrame.height).coerceIn(0.15f, 0.85f)
                val sameRowRoi = NormalizedRoi(
                    0.65f,
                    (replyY - 0.025f).coerceAtLeast(0.08f),
                    1.0f,
                    (replyY + 0.025f).coerceAtMost(0.92f)
                )

                ctx.status("点击「点此回应」展开表情栏")
                ctx.tapItem(replyBtn, postDelayMs = 750L)

                val emojiFrame = ctx.captureAndOcr()
                val niceOrWow = emojiFrame?.findContains("NICE", NormalizedRoi(0.05f, 0.10f, 0.96f, 0.90f), ignoreCase = true)
                    ?: emojiFrame?.findContains("WOW", NormalizedRoi(0.05f, 0.10f, 0.96f, 0.90f), ignoreCase = true)

                if (niceOrWow != null) {
                    ctx.status("点击表情「${niceOrWow.text}」回应")
                    ctx.tapItem(niceOrWow, postDelayMs = 550L)
                } else {
                    // 实测 9:20 表情条紧贴弹出在被点行正上方 0.045 屏高处（顶部首行则在下方 0.045），👍 在 x=0.26、🙌 在 x=0.37
                    val preferredY = if (replyY >= 0.24f) (replyY - 0.045f) else (replyY + 0.045f)
                    ctx.status("点击弹出表情栏 👍 回应 (y=${"%.3f".format(preferredY)})")
                    ctx.tapRelative(0.26f, preferredY.coerceIn(0.10f, 0.88f), postDelayMs = 550L)

                    // 校验该行的「点此回应」是否已成功变成表情；若仍在，再试一次相反方向偏移
                    val verifyFrame = ctx.captureAndOcr()
                    if (verifyFrame?.findContains("点此回应", sameRowRoi) != null) {
                        val altY = if (replyY >= 0.24f) (replyY + 0.045f) else (replyY - 0.045f)
                        ctx.log("该行仍显示「点此回应」，尝试另一侧表情位置")
                        ctx.tapRelative(0.37f, altY.coerceIn(0.10f, 0.88f), postDelayMs = 500L)
                    }
                }
            }
        }

        ctx.tapRelative(0.10f, topY, postDelayMs = 650L)
    }

    private suspend fun prepareTravelItem(ctx: AutomationContext) {
        ctx.status("准备下次出行物品")
        val homeFrame = ctx.captureAndOcr() ?: return
        val nextOut = homeFrame.findContains("下次外出") ?: return
        if (homeFrame.height <= 0) return

        val boxY = ((nextOut.centerY / homeFrame.height) + 0.045f).coerceIn(0.65f, 0.82f)
        ctx.tapRelative(0.75f, boxY, postDelayMs = 650L)

        if (ctx.waitForAnyText(listOf("下次出行物品", "商城", "确认选择"), timeoutMs = 2500L) == null) {
            return
        }

        val fallbackIconPts = listOf(
            listOf("伞") to (0.155f to 0.310f),
            listOf("电子书") to (0.380f to 0.310f),
            listOf("应急包") to (0.610f to 0.310f)
        )

        var confirmed = false
        for ((names, fallbackPt) in fallbackIconPts) {
            val dlgFrame = ctx.captureAndOcr()
            val labelRoi = NormalizedRoi(0.04f, 0.28f, 0.96f, 0.50f)
            val labelHit = names.firstNotNullOfOrNull { n -> dlgFrame?.findExact(n, labelRoi) ?: dlgFrame?.findContains(n, labelRoi) }
            if (labelHit != null && dlgFrame != null && dlgFrame.width > 0 && dlgFrame.height > 0) {
                val iconX = (labelHit.centerX / dlgFrame.width).coerceIn(0.08f, 0.92f)
                val iconY = ((labelHit.centerY / dlgFrame.height) - 0.052f).coerceIn(0.24f, 0.46f)
                ctx.status("点击出行物品图标「${labelHit.text}」")
                ctx.tapRelative(iconX, iconY, postDelayMs = 500L)
            } else {
                ctx.tapRelative(fallbackPt.first, fallbackPt.second, postDelayMs = 500L)
            }

            if (ctx.waitAndTapText("确认选择", roi = NormalizedRoi(0.50f, 0.65f, 0.96f, 0.82f), timeoutMs = 1300L, postDelayMs = 650L)) {
                confirmed = true
                break
            }
        }

        if (!confirmed) {
            ctx.log("出行物品已准备或未出现「确认选择」，关闭弹窗")
            ctx.tapRelative(0.88f, 0.235f, postDelayMs = 550L)
        }
    }

    /**
     * 进入「此时此刻」：
     * 1) 检查是否有男主发的待回复消息（右侧深色 💬 图标），若有则点开、随便选第 1 个快捷回复选项并发送；
     * 2) 记录今日心情并发布。
     */
    private suspend fun handleMomentsAndMood(ctx: AutomationContext, topY: Float) {
        ctx.status("进入「此时此刻」检查回复并记录心情")

        var inMomentSubpage = false
        repeat(2) {
            val f = ctx.captureAndOcr() ?: return@repeat
            if (f.findContains("共享相册") != null || f.findContains("此时此刻", NormalizedRoi(0f, 0.08f, 0.55f, 0.17f)) != null) {
                inMomentSubpage = true
                return@repeat
            }
            val titleHit = f.findContains("此时此刻", NormalizedRoi(0f, 0.28f, 0.60f, 0.44f))
            val cardY = if (titleHit != null && f.height > 0) {
                ((titleHit.centerY / f.height) + 0.058f).coerceIn(0.36f, 0.46f)
            } else {
                0.405f
            }
            ctx.tapRelative(0.50f, cardY, postDelayMs = 750L)
            if (ctx.waitForAnyText(listOf("共享相册", "记录心情", "条新回复"), timeoutMs = 1800L) != null) {
                inMomentSubpage = true
                return@repeat
            }
        }

        if (!inMomentSubpage) {
            val check = ctx.captureAndOcr()
            inMomentSubpage = check?.findContains("此时此刻", NormalizedRoi(0f, 0.08f, 0.55f, 0.18f)) != null
        }
        if (!inMomentSubpage) {
            ctx.log("未能进入「此时此刻」页面，跳过回复与记录心情")
            return
        }

        // 1. 先检查并回复男主发来的未回复动态（检测右侧深色 💬 图标，最多处理 3 条）
        replyToMaleLeadMoments(ctx)

        // 2. 记录今日心情
        ctx.status("记录今日心情")
        ctx.tapRelative(0.895f, topY, postDelayMs = 550L)
        val tappedMoodMenu = ctx.waitAndTapText("记录心情", timeoutMs = 2000L, postDelayMs = 600L)
        if (!tappedMoodMenu) {
            val menuItemY = if (ctx.isTallScreen) 0.125f else 0.095f
            ctx.tapRelative(0.78f, menuItemY, postDelayMs = 600L)
        }

        if (ctx.waitForAnyText(listOf("发布", "每日仅可发布一次", "心情"), timeoutMs = 2200L) != null) {
            val moodFrame = ctx.captureAndOcr()
            val calmLabel = moodFrame?.findContains("平静", NormalizedRoi(0.20f, 0.28f, 0.65f, 0.45f))
            if (calmLabel != null && moodFrame.width > 0 && moodFrame.height > 0) {
                val iconX = (calmLabel.centerX / moodFrame.width).coerceIn(0.20f, 0.60f)
                val iconY = ((calmLabel.centerY / moodFrame.height) - 0.045f).coerceIn(0.25f, 0.40f)
                ctx.tapRelative(iconX, iconY, postDelayMs = 380L)
            }
            val published = ctx.waitAndTapAnyAlias(
                listOf("发布"),
                exact = true,
                roi = NormalizedRoi(0.25f, 0.62f, 0.75f, 0.90f),
                timeoutMs = 2000L,
                postDelayMs = 750L
            )
            if (!published) {
                ctx.tapRelative(0.50f, 0.735f, postDelayMs = 750L)
            }
            val afterPub = ctx.captureAndOcr()
            if (afterPub?.findContains("每日仅可发布一次") != null) {
                ctx.tapRelative(0.88f, 0.235f, postDelayMs = 450L)
            }
        }

        ctx.tapRelative(0.10f, topY, postDelayMs = 650L)
    }

    /**
     * 自动回复「此时此刻」中男主发来的待回复消息：
     * 点右侧深色 💬 图标 -> 底部弹出「点击回复…… / 发送 + 快捷回复选项」-> 选第 1 个选项 -> 若「发送」仍在则点「发送」。
     */
    private suspend fun replyToMaleLeadMoments(ctx: AutomationContext) {
        repeat(3) {
            val bubbles = ctx.findMomentReplyBubbles()
            if (bubbles.isEmpty()) return

            val (bx, by) = bubbles.first()
            ctx.status("发现男主待回复消息，点击回复图标")
            ctx.tapRelative(bx, by, postDelayMs = 650L)

            if (ctx.waitForAnyText(listOf("点击回复", "发送"), timeoutMs = 2000L) == null) {
                return
            }

            val drawerFrame = ctx.captureAndOcr()
            val sendBtn = drawerFrame?.findExact("发送", NormalizedRoi(0.65f, 0.70f, 0.98f, 0.86f))
            val inputHint = drawerFrame?.findContains("点击回复", NormalizedRoi(0.04f, 0.70f, 0.70f, 0.86f))
            val barY = when {
                sendBtn != null && drawerFrame.height > 0 -> sendBtn.centerY / drawerFrame.height
                inputHint != null && drawerFrame.height > 0 -> inputHint.centerY / drawerFrame.height
                else -> 0.782f
            }

            // 随便选第 1 个快捷回复选项（紧位于「点击回复 / 发送」正下方 +0.055，不依赖固定文案）
            val option1Y = (barY + 0.055f).coerceIn(0.80f, 0.88f)
            ctx.status("选择快捷回复选项")
            ctx.tapRelative(0.50f, option1Y, postDelayMs = 550L)

            // 兼容：若点击选项只是填入输入框，则再点一次「发送」；若已自动发出则直接继续
            val afterPick = ctx.captureAndOcr()
            val stillHasSend = afterPick?.findExact("发送", NormalizedRoi(0.65f, 0.70f, 0.98f, 0.86f))
            if (stillHasSend != null) {
                ctx.status("点击「发送」提交回复")
                ctx.tapItem(stillHasSend, postDelayMs = 650L)
            }
        }
    }

    /**
     * 等待进入「你我之间」主界面，自动处理：
     * 1) 每日首次进入时的「连续签到」弹窗（点击「确认」，若提前进过没有此弹窗则直接跳过）；
     * 2) 前一天出差归来的剧情对话；
     * 3) 「获得奖励」提示弹窗。
     */
    private suspend fun waitForHeartHomeAndHandleEntryPopups(ctx: AutomationContext): Boolean {
        repeat(20) {
            val frame = ctx.captureAndOcr()
            if (frame == null) {
                ctx.pause(400L, jitterMs = 0L)
                return@repeat
            }

            // 必须先处理「连续签到」弹窗！因为弹窗半透明时背景里的「日常记录 / 点滴日常」也能被 OCR 读到
            if (frame.findContains("连续签到") != null || frame.findContains("连续签到可以获得") != null) {
                ctx.status("检测到「连续签到」弹窗，点击确认签到")
                val confirmBtn = frame.findExact("确认", NormalizedRoi(0.25f, 0.44f, 0.75f, 0.62f))
                if (confirmBtn != null) {
                    ctx.tapItem(confirmBtn, postDelayMs = 700L)
                } else {
                    ctx.tapRelative(0.50f, 0.515f, postDelayMs = 700L)
                }
                return@repeat
            }

            if (frame.findContains("获得奖励") != null) {
                ctx.log("关闭签到奖励弹窗")
                ctx.tapRelative(0.50f, 0.80f, postDelayMs = 550L)
                return@repeat
            }

            if (frame.findContains("日常记录") != null || frame.findContains("点滴日常") != null) {
                return true
            }

            if (frame.findContains("约会待办") != null || frame.items.isEmpty()) {
                ctx.pause(550L, jitterMs = 0L)
                return@repeat
            }

            val inDialogue = frame.findContains("自动") != null ||
                frame.findContains("剧情回顾") != null ||
                frame.findContains("回来了") != null ||
                frame.findExact("家") != null

            if (inDialogue) {
                ctx.status("检测到出差归来对话，自动推进...")
                ctx.tapRelative(0.50f, 0.65f, postDelayMs = 600L)
            } else {
                ctx.tapRelative(0.50f, 0.72f, postDelayMs = 550L)
            }
        }
        return false
    }
}
