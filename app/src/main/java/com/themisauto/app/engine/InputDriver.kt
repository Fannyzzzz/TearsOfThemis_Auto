package com.themisauto.app.engine

import com.themisauto.app.service.AutoAccessibilityService
import com.themisauto.app.shizuku.ShizukuController

/**
 * 统一输入执行驱动：支持 Shizuku 特权模式（优先，vivo/OriginOS 防掉线）与无障碍服务模式自动切换。
 */
interface InputDriver {
    val name: String
    suspend fun tap(x: Float, y: Float, jitterPx: Int = 6): Boolean
    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 350L): Boolean
    fun pressBack(): Boolean
    fun currentForegroundPackage(): String?

    companion object {
        fun resolveActive(): InputDriver? {
            if (ShizukuController.isReady) return ShizukuInputDriver
            val acc = AutoAccessibilityService.instance
            if (acc != null) return AccessibilityInputDriver(acc)
            return null
        }

        val isAnyReady: Boolean
            get() = ShizukuController.isReady || AutoAccessibilityService.isReady
    }
}

private object ShizukuInputDriver : InputDriver {
    override val name: String = "Shizuku 模式"

    override suspend fun tap(x: Float, y: Float, jitterPx: Int): Boolean =
        ShizukuController.tap(x, y, jitterPx)

    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean =
        ShizukuController.swipe(x1, y1, x2, y2, durationMs)

    override fun pressBack(): Boolean = ShizukuController.pressBack()

    override fun currentForegroundPackage(): String? = ShizukuController.getForegroundPackage()
}

private class AccessibilityInputDriver(
    private val service: AutoAccessibilityService
) : InputDriver {
    override val name: String = "无障碍模式"

    override suspend fun tap(x: Float, y: Float, jitterPx: Int): Boolean =
        service.tap(x, y, jitterPx)

    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean =
        service.swipe(x1, y1, x2, y2, durationMs)

    override fun pressBack(): Boolean = service.pressBack()

    override fun currentForegroundPackage(): String? = AutoAccessibilityService.currentForegroundPackage
}
