package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 8. 好友一键赠领 -> 邮箱一键领取并清理已读 -> 最后领取每日/每周任务奖励
 *    （将任务奖励放在好友/邮箱之后，可一次性领完「赠送友情徽章」等对应日常任务）
 */
class MailFriendRewardTask : DailyTask {
    override val id: String = "mail_friend_reward"
    override val title: String = "好友 / 邮箱 / 每日每周任务"
    override val description: String = "先好友一键赠领与邮箱领取清已读，最后统一领取每日与每周任务奖励"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        // 1. 好友一键赠领（展开左上 4 格菜单 -> 点纯图标「好友」）
        if (CommonPopupHandler.returnToMainScreen(ctx)) {
            val menuY = ctx.mainMenuY
            ctx.status("展开菜单进入「好友」")
            ctx.tapRelative(0.075f, menuY, postDelayMs = 500L)
            ctx.tapRelative(0.312f, menuY, postDelayMs = 900L)
            if (ctx.waitForAnyText(listOf("好友数", "今日友谊徽章", "列表"), timeoutMs = 3000L) != null) {
                val claimed = ctx.waitAndTapAnyAlias(
                    listOf("一键赠领", "一键领取", "-键赠领", "-键领取", "键赠领", "键领取"),
                    roi = NormalizedRoi(0.55f, 0.80f, 1f, 0.99f),
                    timeoutMs = 1500L,
                    postDelayMs = 700L
                )
                if (!claimed) {
                    ctx.tapRelative(0.84f, ctx.bottomClaimY, postDelayMs = 700L)
                }
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
            }
        }

        // 2. 邮箱一键领取并删除已读（展开左上 4 格菜单 -> 点纯图标「邮箱」）
        if (CommonPopupHandler.returnToMainScreen(ctx)) {
            val menuY = ctx.mainMenuY
            ctx.status("展开菜单进入「邮箱」")
            ctx.tapRelative(0.075f, menuY, postDelayMs = 500L)
            ctx.tapRelative(0.435f, menuY, postDelayMs = 900L)
            if (ctx.waitForAnyText(listOf("邮箱", "邮件数", "普通邮件"), timeoutMs = 3000L) != null) {
                val claimedMail = ctx.waitAndTapAnyAlias(
                    listOf("一键领取", "-键领取", "键领取"),
                    roi = NormalizedRoi(0.55f, 0.80f, 1f, 0.99f),
                    timeoutMs = 1500L,
                    postDelayMs = 700L
                )
                if (!claimedMail) {
                    ctx.tapRelative(0.84f, ctx.bottomClaimY, postDelayMs = 700L)
                }
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
                if (ctx.waitAndTapText("删除已读", roi = NormalizedRoi(0.30f, 0.80f, 0.72f, 0.99f), timeoutMs = 1500L, postDelayMs = 600L)) {
                    CommonPopupHandler.clearPopups(ctx, maxAttempts = 2)
                }
            }
        }

        // 3. 最后领取每日 & 每周任务奖励（确保好友/日常等所有任务活跃度已统计完毕）
        if (CommonPopupHandler.returnToMainScreen(ctx)) {
            ctx.status("进入「每日 / 每周任务」")
            val tappedTask = ctx.waitAndTapText(
                "任务",
                roi = NormalizedRoi(0f, 0.22f, 0.22f, 0.42f),
                timeoutMs = 2000L,
                postDelayMs = 850L
            )
            if (!tappedTask) {
                val taskY = if (ctx.isTallScreen) 0.295f else 0.27f
                ctx.log("OCR 未命中「任务」，按坐标点击左侧任务图标")
                ctx.tapRelative(0.075f, taskY, postDelayMs = 850L)
            }
            if (ctx.waitForAnyText(listOf("每日", "每周", "距离刷新剩余"), timeoutMs = 3000L) != null) {
                val claimedDaily = ctx.waitAndTapAnyAlias(
                    listOf("一键领取", "-键领取", "键领取"),
                    roi = NormalizedRoi(0.55f, 0.80f, 1f, 0.99f),
                    timeoutMs = 1500L,
                    postDelayMs = 700L
                )
                if (!claimedDaily) {
                    ctx.tapRelative(0.84f, ctx.bottomClaimY, postDelayMs = 700L)
                }
                CommonPopupHandler.clearPopups(ctx, maxAttempts = 3)

                if (ctx.waitAndTapText("每周", roi = NormalizedRoi(0.40f, 0.06f, 0.85f, 0.22f), timeoutMs = 2200L, postDelayMs = 650L)) {
                    val claimedWeekly = ctx.waitAndTapAnyAlias(
                        listOf("一键领取", "-键领取", "键领取"),
                        roi = NormalizedRoi(0.55f, 0.80f, 1f, 0.99f),
                        timeoutMs = 1500L,
                        postDelayMs = 700L
                    )
                    if (!claimedWeekly) {
                        ctx.tapRelative(0.84f, ctx.bottomClaimY, postDelayMs = 700L)
                    }
                    CommonPopupHandler.clearPopups(ctx, maxAttempts = 3)
                }
            }
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }
}
