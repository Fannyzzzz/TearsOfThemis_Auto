package com.themisauto.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.themisauto.app.ocr.NormalizedRoi
import com.themisauto.app.ocr.OcrEngine
import com.themisauto.app.ocr.OcrFrame
import com.themisauto.app.ocr.OcrTextItem
import com.themisauto.app.overlay.FloatingOverlayManager
import com.themisauto.app.service.ScreenCaptureService
import kotlinx.coroutines.delay
import kotlin.random.Random

enum class AttributeColor {
    BLUE,   // 逻辑（蓝）-> 编组1
    RED,    // 共情（红/粉）-> 编组2
    GREEN,  // 直觉（绿）-> 编组3
    UNKNOWN
}

class AutomationAbortException(message: String) : Exception(message)

/**
 * 提供给各个日常任务的高层自动化上下文：
 * 统一封装截屏、离线 OCR、颜色检测、找字点击、拖拽、悬浮窗点击穿透保护、等待与日志输出。
 */
class AutomationContext(
    private val captureService: ScreenCaptureService,
    private val inputDriver: InputDriver,
    private val ocrEngine: OcrEngine,
    private val targetGamePackage: String?,
    private val onStatus: (String) -> Unit,
    private val onLog: (String) -> Unit
) {
    var lastScreenWidth: Int = 0
        private set
    var lastScreenHeight: Int = 0
        private set
    private var consecutiveCaptureFailures: Int = 0

    /**
     * 全面屏比例自适应（如 vivo X200 1260x2800 宽高比 2.22 vs 16:9 模拟器 1.78）。
     */
    val isTallScreen: Boolean
        get() = lastScreenWidth > 0 && (lastScreenHeight.toFloat() / lastScreenWidth.toFloat()) >= 2.02f

    /** 顶部返回 < / 主页 🏠 / 编辑图标的中心 Y 比例（实测 9:20=0.075, 9:16=0.036） */
    val topBarY: Float
        get() = if (isTallScreen) 0.075f else 0.036f

    /** 主界面左上角 4 格菜单（及展开后的 公告/好友/邮箱 图标）Y 比例（实测 9:20=0.165, 9:16=0.135） */
    val mainMenuY: Float
        get() = if (isTallScreen) 0.165f else 0.135f

    /** 主界面底栏（逸梦 / 思绪 / 女神之影 / 基地&沙龙 / 未名日程）图标中心 Y 比例 */
    val bottomTabY: Float
        get() = if (isTallScreen) 0.905f else 0.945f

    /** 任务/好友/邮箱页面右下角「一键领取」兜底 Y 比例（实测 9:20=0.895, 9:16=0.945） */
    val bottomClaimY: Float
        get() = if (isTallScreen) 0.895f else 0.945f

    /**
     * 安全防线：若检测到用户切出了游戏（来电/切到微信/回到桌面），立刻中止防止在其他 App 里误点。
     */
    fun ensureStillInGame() {
        val target = targetGamePackage ?: return
        val current = inputDriver.currentForegroundPackage() ?: return
        if (current != target) {
            throw AutomationAbortException("检测到已离开游戏界面（当前：$current），已自动停止防止误点")
        }
    }

    fun status(message: String) {
        onStatus(message)
        onLog(message)
    }

    fun log(message: String) {
        onLog(message)
    }

    suspend fun pause(baseMs: Long, jitterMs: Long = 50L) {
        val extra = if (jitterMs > 0) Random.nextLong(0L, jitterMs + 1) else 0L
        delay(baseMs + extra)
    }

    suspend fun captureAndOcr(waitLoading: Boolean = true): OcrFrame? {
        ensureStillInGame()
        repeat(if (waitLoading) 6 else 1) { attempt ->
            val bitmap = captureService.captureBitmap()
            if (bitmap == null) {
                consecutiveCaptureFailures++
                if (consecutiveCaptureFailures >= 5) {
                    throw AutomationAbortException("连续多次截屏失败，请重新授权屏幕截图权限")
                }
                return null
            }
            consecutiveCaptureFailures = 0
            val frame = try {
                lastScreenWidth = bitmap.width
                lastScreenHeight = bitmap.height
                ocrEngine.recognize(bitmap)
            } finally {
                bitmap.recycle()
            }

            val isLoading = frame.findContains("LOADING", ignoreCase = true) != null ||
                (frame.findExact("Tips") != null && frame.items.size <= 6)
            if (waitLoading && isLoading && attempt < 5) {
                log("检测到加载中界面，等待渲染完成...")
                delay(700L)
                return@repeat
            }
            return frame
        }
        return null
    }

    suspend fun waitAndTapAnyAlias(
        aliases: List<String>,
        roi: NormalizedRoi = NormalizedRoi.FULL,
        exact: Boolean = false,
        timeoutMs: Long = 6000L,
        intervalMs: Long = 280L,
        postDelayMs: Long = 500L
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val frame = captureAndOcr()
            if (frame != null) {
                val hit = aliases.firstNotNullOfOrNull { kw ->
                    if (exact) frame.findExact(kw, roi) else frame.findContains(kw, roi)
                }
                if (hit != null) {
                    status("点击「${hit.text}」")
                    return tapItem(hit, postDelayMs)
                }
            }
            delay(intervalMs)
        }
        log("超时未找到文本：${aliases.joinToString("/")}")
        return false
    }

    suspend fun tapItem(item: OcrTextItem, postDelayMs: Long = 450L): Boolean {
        ensureStillInGame()
        val ok = FloatingOverlayManager.withTouchPassThroughIfNeeded(item.centerX to item.centerY) {
            inputDriver.tap(item.centerX, item.centerY)
        }
        if (ok && postDelayMs > 0) {
            pause(postDelayMs)
        }
        return ok
    }

    suspend fun tapRelative(xRatio: Float, yRatio: Float, postDelayMs: Long = 450L): Boolean {
        ensureStillInGame()
        if (lastScreenWidth <= 0 || lastScreenHeight <= 0) {
            captureAndOcr()
        }
        if (lastScreenWidth <= 0 || lastScreenHeight <= 0) return false
        val x = lastScreenWidth * xRatio.coerceIn(0.01f, 0.99f)
        val y = lastScreenHeight * yRatio.coerceIn(0.01f, 0.99f)
        val ok = FloatingOverlayManager.withTouchPassThroughIfNeeded(x to y) {
            inputDriver.tap(x, y)
        }
        if (ok && postDelayMs > 0) {
            pause(postDelayMs)
        }
        return ok
    }

    suspend fun swipeRelative(
        x1Ratio: Float,
        y1Ratio: Float,
        x2Ratio: Float,
        y2Ratio: Float,
        durationMs: Long = 320L,
        postDelayMs: Long = 400L
    ): Boolean {
        if (lastScreenWidth <= 0 || lastScreenHeight <= 0) {
            captureAndOcr()
        }
        if (lastScreenWidth <= 0 || lastScreenHeight <= 0) return false
        val x1 = lastScreenWidth * x1Ratio
        val y1 = lastScreenHeight * y1Ratio
        val x2 = lastScreenWidth * x2Ratio
        val y2 = lastScreenHeight * y2Ratio
        val ok = FloatingOverlayManager.withTouchPassThroughIfNeeded(x1 to y1, x2 to y2) {
            inputDriver.swipe(x1, y1, x2, y2, durationMs)
        }
        if (ok && postDelayMs > 0) {
            pause(postDelayMs)
        }
        return ok
    }

    suspend fun waitAndTapText(
        keyword: String,
        roi: NormalizedRoi = NormalizedRoi.FULL,
        timeoutMs: Long = 6000L,
        intervalMs: Long = 280L,
        postDelayMs: Long = 500L
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val frame = captureAndOcr()
            val hit = frame?.findContains(keyword, roi)
            if (hit != null) {
                status("点击「${hit.text}」")
                return tapItem(hit, postDelayMs)
            }
            delay(intervalMs)
        }
        log("超时未找到文本：$keyword")
        return false
    }

    suspend fun tapAnyTextOnce(
        keywords: List<String>,
        roi: NormalizedRoi = NormalizedRoi.FULL,
        postDelayMs: Long = 450L
    ): String? {
        val frame = captureAndOcr() ?: return null
        for (keyword in keywords) {
            val hit = frame.findContains(keyword, roi)
            if (hit != null) {
                status("点击「${hit.text}」")
                tapItem(hit, postDelayMs)
                return hit.text
            }
        }
        return null
    }

    suspend fun waitForAnyText(
        keywords: List<String>,
        timeoutMs: Long = 6000L,
        intervalMs: Long = 280L
    ): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val frame = captureAndOcr()
            if (frame != null) {
                for (keyword in keywords) {
                    val hit = frame.findContains(keyword)
                    if (hit != null) return hit.text
                }
            }
            delay(intervalMs)
        }
        return null
    }

    suspend fun swipeAbsolute(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 340L,
        postDelayMs: Long = 320L
    ): Boolean {
        val ok = FloatingOverlayManager.withTouchPassThroughIfNeeded(x1 to y1, x2 to y2) {
            inputDriver.swipe(x1, y1, x2, y2, durationMs)
        }
        if (ok && postDelayMs > 0) {
            pause(postDelayMs, jitterMs = 40L)
        }
        return ok
    }

    /**
     * 截屏并识别指定锚点文字右侧紧邻图标的主色调（用于识别外勤「BOSS属性」蓝/红/绿）。
     */
    suspend fun detectColorRightOfText(anchorKeyword: String): Pair<OcrFrame?, AttributeColor> {
        val bitmap = captureService.captureBitmap() ?: return Pair(null, AttributeColor.UNKNOWN)
        return try {
            lastScreenWidth = bitmap.width
            lastScreenHeight = bitmap.height
            val frame = ocrEngine.recognize(bitmap)
            val anchor = frame.findContains(anchorKeyword)
            if (anchor == null) {
                Pair(frame, AttributeColor.UNKNOWN)
            } else {
                val color = classifyRegionColor(bitmap, anchor.bounds)
                Pair(frame, color)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun classifyRegionColor(bitmap: Bitmap, anchorBounds: Rect): AttributeColor {
        val padY = (anchorBounds.height() * 0.25f).toInt()
        val left = (anchorBounds.right + 4).coerceIn(0, bitmap.width - 1)
        val right = (anchorBounds.right + (anchorBounds.height() * 2.2f).toInt()).coerceIn(left + 1, bitmap.width)
        val top = (anchorBounds.top - padY).coerceIn(0, bitmap.height - 1)
        val bottom = (anchorBounds.bottom + padY).coerceIn(top + 1, bitmap.height)

        var blueVotes = 0
        var redVotes = 0
        var greenVotes = 0
        val hsv = FloatArray(3)

        for (y in top until bottom step 2) {
            for (x in left until right step 2) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val h = hsv[0]
                val s = hsv[1]
                val v = hsv[2]
                if (s < 0.32f || v < 0.30f) continue

                when {
                    h in 185f..265f -> blueVotes++
                    h >= 305f || h <= 28f -> redVotes++
                    h in 80f..170f -> greenVotes++
                }
            }
        }

        val maxVotes = maxOf(blueVotes, redVotes, greenVotes)
        if (maxVotes < 8) return AttributeColor.UNKNOWN
        return when (maxVotes) {
            blueVotes -> AttributeColor.BLUE
            redVotes -> AttributeColor.RED
            else -> AttributeColor.GREEN
        }
    }

    fun pressBack(): Boolean = inputDriver.pressBack()
}
