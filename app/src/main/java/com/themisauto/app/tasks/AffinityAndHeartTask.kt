package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 1. 主界面快速摸摸好感（18 次留足余量） + 你我之间全套日常：
 *    出行准备 -> 回应动态（全屏等待 NICE/WOW 表情 + 未弹出自动重试） -> 记录心情 -> 习惯打卡打满 -> 点滴日常领奖 -> 返回主界面
 */
class AffinityAndHeartTask : DailyTask {
    override val id: String = "affinity_heart"
    override val title: String = "主界面互动 & 你我之间"
    override val description: String = "摸摸刷满好感、出行物品、回应动态、记录心情、习惯打卡打满、点滴领奖"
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

        val entered = waitForHeartHomeAndSkipTripDialogue(ctx)
        if (!entered) {
            ctx.log("未能进入「你我之间」主界面，返回主界面")
            CommonPopupHandler.returnToMainScreen(ctx)
            return
        }

        val topY = ctx.topBarY

        // 2.1 准备下次出行物品
        prepareTravelItem(ctx)

        // 2.2 回应动态
        replyToLatestFeed(ctx, topY)

        // 2.3 记录今日心情
        recordTodayMood(ctx, topY)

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
     * 回应一条动态：
     * 1) 专门等待「点此回应」渲染完毕并静置 350ms 防止在入场动画期点空；
     * 2) 点击「点此回应」后，在全屏主动轮询点击「NICE / WOW」（不限窄带，兼容弹在行上方或下方）；
     * 3) 若首次点击未弹出表情条则重试点一次「点此回应」，最后兜底点行正上方/下方表情位置。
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
            val replyBtn = feedFrame.findContains("点此回应", NormalizedRoi(0.65f, 0.25f, 1.0f, 0.78f))
                ?: feedFrame.findContains("点此回应")
            if (replyBtn != null) {
                val replyY = (replyBtn.centerY / feedFrame.height).coerceIn(0.15f, 0.85f)
                var replied = false

                for (attempt in 1..2) {
                    ctx.status("点击「点此回应」($attempt/2)")
                    ctx.tapItem(replyBtn, postDelayMs = 850L)

                    val tappedEmoji = ctx.waitAndTapAnyAlias(
                        listOf("NICE", "WOW"),
                        roi = NormalizedRoi(0.05f, 0.12f, 0.96f, 0.90f),
                        timeoutMs = 1800L,
                        postDelayMs = 600L
                    )
                    if (tappedEmoji) {
                        replied = true
                        break
                    }
                }

                if (!replied) {
                    // 兜底：若 NICE/WOW 卡通字被 OCR 漏认，按弹出表情条相对偏移点击 👍 / NICE 区域
                    val emojiY = if (replyY >= 0.24f) (replyY - 0.048f) else (replyY + 0.048f)
                    ctx.status("兜底点击表情栏回应")
                    ctx.tapRelative(0.62f, emojiY, postDelayMs = 500L)
                    ctx.tapRelative(0.35f, emojiY, postDelayMs = 500L)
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

    private suspend fun recordTodayMood(ctx: AutomationContext, topY: Float) {
        ctx.status("记录今日心情")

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
            ctx.log("未能进入「此时此刻」页面，跳过记录心情")
            return
        }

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

    private suspend fun waitForHeartHomeAndSkipTripDialogue(ctx: AutomationContext): Boolean {
        repeat(18) {
            val frame = ctx.captureAndOcr()
            if (frame == null) {
                ctx.pause(400L, jitterMs = 0L)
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
