package com.themisauto.app.tasks

import com.themisauto.app.engine.AutomationContext
import com.themisauto.app.engine.DailyTask
import com.themisauto.app.ocr.NormalizedRoi

/**
 * 7. 每日/每周任务一键领取 + 好友一键赠领 + 邮箱一键领取并清理已读
 *    基于实测校准：左上角 4 格菜单展开后，好友(0.312, 0.135) 与 邮箱(0.435, 0.135) 为纯图标。
 */
class MailFriendRewardTask : DailyTask {
    override val id: String = "mail_friend_reward"
    override val title: String = "邮箱 / 好友 / 每日每周酬谢"
    override val description: String = "领取每日与每周任务奖励、好友一键赠领、邮箱一键领取并清理已读"
    override val defaultEnabled: Boolean = true

    override suspend fun run(ctx: AutomationContext) {
        // 1. 每日 & 每周任务一键领取（直接点击「一键领取」，避免浅色按钮被过滤）
        if (CommonPopupHandler.returnToMainScreen(ctx)) {
            ctx.status("进入「每日 / 每周任务」")
            val tappedTask = ctx.waitAndTapText(
                "任务",
                roi = NormalizedRoi(0f, 0.22f, 0.20f, 0.42f),
                timeoutMs = 3500L,
                postDelayMs = 1500L
            )
            if (tappedTask && ctx.waitForAnyText(listOf("每日", "每周"), timeoutMs = 3500L) != null) {
                if (ctx.waitAndTapText("一键领取", roi = NormalizedRoi(0.55f, 0.82f, 1f, 0.98f), timeoutMs = 2000L, postDelayMs = 1100L)) {
                    CommonPopupHandler.clearPopups(ctx)
                }
                if (ctx.waitAndTapText("每周", roi = NormalizedRoi(0.45f, 0.06f, 0.85f, 0.20f), timeoutMs = 3000L, postDelayMs = 1000L)) {
                    val claimedWeekly = ctx.waitAndTapText("一键领取", roi = NormalizedRoi(0.55f, 0.82f, 1f, 0.99f), timeoutMs = 2000L, postDelayMs = 1100L)
                    if (!claimedWeekly) {
                        ctx.tapRelative(0.84f, 0.945f, postDelayMs = 1100L)
                    }
                    CommonPopupHandler.clearPopups(ctx)
                }
            }
        }

        // 2. 好友一键赠领（展开左上 4 格菜单 -> 点纯图标「好友」(0.312, 0.135)）
        if (CommonPopupHandler.returnToMainScreen(ctx)) {
            ctx.status("展开菜单进入「好友」")
            ctx.tapRelative(0.068f, 0.135f, postDelayMs = 900L)
            ctx.tapRelative(0.312f, 0.135f, postDelayMs = 1600L)
            if (ctx.waitForAnyText(listOf("好友数", "今日友谊徽章", "列表"), timeoutMs = 3500L) != null) {
                val claimed = ctx.waitAndTapAnyAlias(
                    listOf("一键赠领", "一键领取", "键赠领", "键领取"),
                    roi = NormalizedRoi(0.55f, 0.82f, 1f, 0.99f),
                    timeoutMs = 2000L,
                    postDelayMs = 1100L
                )
                if (!claimed) {
                    // 兜底直接点右下角「一键赠领/一键领取」按钮位置
                    ctx.log("OCR 未命中好友右下角按钮，按坐标点击 (0.84, 0.945)")
                    ctx.tapRelative(0.84f, 0.945f, postDelayMs = 1100L)
                }
                CommonPopupHandler.clearPopups(ctx)
            }
        }

        // 3. 邮箱一键领取并删除已读（展开左上 4 格菜单 -> 点纯图标「邮箱」(0.435, 0.135)）
        if (CommonPopupHandler.returnToMainScreen(ctx)) {
            ctx.status("展开菜单进入「邮箱」")
            ctx.tapRelative(0.068f, 0.135f, postDelayMs = 900L)
            ctx.tapRelative(0.435f, 0.135f, postDelayMs = 1600L)
            if (ctx.waitForAnyText(listOf("邮箱", "邮件数", "普通邮件"), timeoutMs = 3500L) != null) {
                val claimedMail = ctx.waitAndTapText("一键领取", roi = NormalizedRoi(0.55f, 0.82f, 1f, 0.99f), timeoutMs = 2000L, postDelayMs = 1100L)
                if (!claimedMail) {
                    ctx.tapRelative(0.84f, 0.945f, postDelayMs = 1100L)
                }
                CommonPopupHandler.clearPopups(ctx)
                if (ctx.waitAndTapText("删除已读", roi = NormalizedRoi(0.30f, 0.82f, 0.72f, 0.99f), timeoutMs = 2000L, postDelayMs = 1000L)) {
                    CommonPopupHandler.clearPopups(ctx)
                }
            }
        }

        CommonPopupHandler.returnToMainScreen(ctx)
    }
}
