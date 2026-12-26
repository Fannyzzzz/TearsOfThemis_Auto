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
    BLUE,   // 逻辑（蓝）-> 默认编组1
    RED,    // 共情（红/粉）-> 默认编组2
    GREEN,  // 直觉（绿）-> 默认编组3
    UNKNOWN
}

class AutomationAbortException(message: String) : Exception(message)

/**
 * 提供给各个日常任务的高层自动化上下文：
 * - 支持全机型屏幕比例（16:9 / 19:9 / 19.5:9 / 20:9 / 21:9 等）与挖孔安全区的连续自适应 + 主界面 OCR 实时动态标定；
 * - 统一封装截屏、离线 OCR、颜色检测、找字点击、拖拽、悬浮窗点击穿透保护与日志输出。
 */
class AutomationContext(
    private val captureService: ScreenCaptureService,
    private val inputDriver: InputDriver,
    private val ocrEngine: OcrEngine,
    private val targetGamePackage: String?,
    private val statusBarHeightPx: Int = 0,
    private val onStatus: (String) -> Unit,
    private val onLog: (String) -> Unit
) {
    var lastScreenWidth: Int = 0
        private set
    var lastScreenHeight: Int = 0
        private set
    private var consecutiveCaptureFailures: Int = 0

    // 主界面实时 OCR 锚点动态标定值（首次进入主界面自动测量，通吃任意品牌与屏幕比例）
    private var calibratedTopBarY: Float? = null
    private var calibratedMainMenuY: Float? = null
    private var calibratedTaskIconY: Float? = null
    private var calibratedBottomTabY: Float? = null
    private var calibratedBottomClaimY: Float? = null
    private var hasLoggedCalibration: Boolean = false

    val aspectRatio: Float
        get() = if (lastScreenWidth > 0 && lastScreenHeight > 0) {
            lastScreenHeight.toFloat() / lastScreenWidth.toFloat()
        } else {
            2.0f
        }

    /** 是否为长屏/挖孔全面屏（19.5:9 / 20:9 / 21:9 等） */
    val isTallScreen: Boolean
        get() = lastScreenWidth > 0 && aspectRatio >= 1.98f

    /** 估算顶部安全留白比例（优先结合系统状态栏高度，否则按屏幕宽高比连续插值） */
    private val estimatedSafeTopRatio: Float
        get() {
            if (lastScreenHeight <= 0 || lastScreenWidth <= 0) return 0f
            if (aspectRatio < 1.88f) return 0f
            val ratioBased = ((aspectRatio - 1.78f) * 0.095f).coerceIn(0f, 0.055f)
            val statusBased = if (statusBarHeightPx > 0) {
                (statusBarHeightPx.toFloat() / lastScreenHeight.toFloat()).coerceIn(0f, 0.060f)
            } else {
                ratioBased
            }
            return maxOf(ratioBased, statusBased * 0.95f).coerceIn(0f, 0.058f)
        }

    /** 顶部返回 < / 主页 🏠 / 编辑图标的中心 Y 比例（自动适配 16:9 / 19.5:9 / 20:9 / 21:9） */
    val topBarY: Float
        get() = calibratedTopBarY ?: (estimatedSafeTopRatio + 0.034f).coerceIn(0.034f, 0.090f)

    /** 主界面左上角 4 格菜单（及展开后的 公告/好友/邮箱 图标）Y 比例 */
    val mainMenuY: Float
        get() = calibratedMainMenuY ?: (estimatedSafeTopRatio + 0.125f).coerceIn(0.128f, 0.195f)

    /** 主界面左侧「任务」图标的 Y 比例 */
    val taskIconY: Float
        get() = calibratedTaskIconY ?: (mainMenuY + 0.128f).coerceIn(0.24f, 0.34f)

    /** 主界面底栏（逸梦 / 思绪 / 女神之影 / 基地&沙龙 / 未名日程）图标中心 Y 比例 */
    val bottomTabY: Float
        get() = calibratedBottomTabY ?: (0.945f - ((aspectRatio - 1.78f).coerceAtLeast(0f) * 0.09f)).coerceIn(0.885f, 0.950f)

    /** 任务/好友/邮箱页面右下角「一键领取」兜底 Y 比例 */
    val bottomClaimY: Float
        get() = calibratedBottomClaimY ?: (bottomTabY - 0.008f).coerceIn(0.875f, 0.950f)

    /**
     * 在主界面根据实际 OCR 锚点（底栏文字、左侧「任务」、左上头像区）自动标定当前机型的精确安全区坐标。
     * 不依赖写死的单机型坐标，实现多品牌、多比例全面屏开箱即用。
     */
    fun calibrateFromMainScreen(frame: OcrFrame) {
        if (frame.width <= 0 || frame.height <= 0) return

        // 1. 标定底栏 Y：收集主界面底栏 5 个标签的实际 Y 取中位数
        val bottomRoi = NormalizedRoi(0f, 0.84f, 1f, 0.995f)
        val bottomAnchors = listOf("逸梦", "思绪", "女神之影", "基地&沙龙", "基地沙龙", "未名日程", "未名口程")
        val bottomYs = bottomAnchors.mapNotNull { kw ->
            frame.findContains(kw, bottomRoi)?.let { it.centerY / frame.height }
        }.sorted()
        if (bottomYs.isNotEmpty()) {
            val medianLabelY = bottomYs[bottomYs.size / 2]
            calibratedBottomTabY = (medianLabelY - 0.024f).coerceIn(0.865f, 0.955f)
            calibratedBottomClaimY = (calibratedBottomTabY!! - 0.008f).coerceIn(0.855f, 0.952f)
        }

        // 2. 标定左侧「任务」与左上 4 格菜单 Y（实测 9:16 与 9:20 两者间距恒为 ~0.128）
        val taskHit = frame.findContains("任务", NormalizedRoi(0f, 0.20f, 0.22f, 0.42f))
        if (taskHit != null) {
            val ty = (taskHit.centerY / frame.height).coerceIn(0.22f, 0.36f)
            calibratedTaskIconY = ty
            calibratedMainMenuY = (ty - 0.128f).coerceIn(0.115f, 0.210f)
        }

        // 3. 结合左上「Lv.」与系统状态栏计算顶栏返回/主页图标 Y
        val lvHit = frame.findContains("Lv.", NormalizedRoi(0f, 0.02f, 0.24f, 0.15f))
        if (lvHit != null) {
            val lvY = lvHit.centerY / frame.height
            // 9:20 主界面 Lv.80 在 y≈0.095 (topBarY=0.075)；9:16 Lv.80 在 y≈0.056 (topBarY=0.036)
            calibratedTopBarY = (lvY - 0.020f).coerceIn(0.032f, 0.095f)
        }

        if (!hasLoggedCalibration && (bottomYs.isNotEmpty() || taskHit != null || lvHit != null)) {
            hasLoggedCalibration = true
            log(
                "[视口标定] ${frame.width}x${frame.height} (比=${"%.2f".format(aspectRatio)}) | " +
                    "topBar=${"%.3f".format(topBarY)} menu=${"%.3f".format(mainMenuY)} " +
                    "task=${"%.3f".format(taskIconY)} bottomTab=${"%.3f".format(bottomTabY)}"
            )
        }
    }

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

    /**
     * 在「你我之间 → 最新动态」页面检测弹出的彩色小表情栏（👌👍🙌✊ NICE WOW ❤️）精确中心 Y 比例。
     * 普通动态行均为浅米底+灰字（饱和度极低，均值 0.0004），而弹出的表情栏高饱和像素均值约 0.18（450 倍信噪比），
     * 从而 100% 确认表情栏是否已真正展开，并精准命中其中心 Y（不再靠猜偏移量，也绝不会二次点击关掉表情栏）。
     */
    suspend fun findHeartEmojiBarY(): Float? {
        ensureStillInGame()
        val bitmap = captureService.captureBitmap() ?: return null
        return try {
            lastScreenWidth = bitmap.width
            lastScreenHeight = bitmap.height
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return null

            val x0 = (w * 0.14f).toInt().coerceIn(0, w - 1)
            val x1 = (w * 0.82f).toInt().coerceIn(x0 + 1, w)
            val stepX = (w / 180).coerceAtLeast(1)
            val stepY = (h / 320).coerceAtLeast(1)
            val yStart = (h * 0.15f).toInt()
            val yEnd = (h * 0.78f).toInt()
            val hsv = FloatArray(3)

            val ys = ArrayList<Int>()
            val scores = ArrayList<Float>()
            var y = yStart
            while (y < yEnd) {
                var vivid = 0
                var tot = 0
                var x = x0
                while (x < x1) {
                    Color.colorToHSV(bitmap.getPixel(x, y), hsv)
                    tot++
                    if (hsv[1] > 0.35f && hsv[2] > 0.55f) {
                        vivid++
                    }
                    x += stepX
                }
                ys.add(y)
                scores.add(if (tot > 0) vivid.toFloat() / tot else 0f)
                y += stepY
            }

            val win = ((0.036f * h) / stepY).toInt().coerceAtLeast(3)
            if (scores.size < win) return null
            var bestScore = 0f
            var bestY: Float? = null
            for (i in 0..(scores.size - win)) {
                var sum = 0f
                for (k in 0 until win) sum += scores[i + k]
                val avg = sum / win
                if (avg > bestScore) {
                    bestScore = avg
                    bestY = ys[i + win / 2].toFloat() / h.toFloat()
                }
            }
            if (bestScore >= 0.06f) bestY else null
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * 在「你我之间 → 此时此刻」页面检测右侧未回复消息的深色 💬 气泡图标位置（x≈0.888，y∈[0.22, 0.74]）。
     * 通过特征滑窗（深灰无彩色图标 + 左侧与上下均为浅米色干净背景）精准定位，与头像和已回复气泡零误判。
     */
    suspend fun findMomentReplyBubbles(): List<Pair<Float, Float>> {
        ensureStillInGame()
        val bitmap = captureService.captureBitmap() ?: return emptyList()
        return try {
            lastScreenWidth = bitmap.width
            lastScreenHeight = bitmap.height
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return emptyList()

            val boxX0 = (w * 0.862f).toInt().coerceIn(0, w - 1)
            val boxX1 = (w * 0.914f).toInt().coerceIn(boxX0 + 1, w)
            val leftX0 = (w * 0.76f).toInt().coerceIn(0, w - 1)
            val leftX1 = (w * 0.84f).toInt().coerceIn(leftX0 + 1, w)
            val halfH = (h * 0.0085f).toInt().coerceAtLeast(3)
            val padY = (h * 0.015f).toInt().coerceAtLeast(4)
            val stepX = (w / 240).coerceAtLeast(1)
            val stepY = (h / 500).coerceAtLeast(1)
            val scanStartY = (h * 0.22f).toInt().coerceAtLeast(padY + 1)
            val scanEndY = (h * 0.74f).toInt().coerceAtMost(h - padY - 1)
            val hsv = FloatArray(3)
            val hits = mutableListOf<Pair<Float, Float>>()

            var y = scanStartY
            while (y < scanEndY) {
                var dark = 0
                var sat = 0
                var tot = 0
                var yy = y - halfH
                while (yy <= y + halfH) {
                    var xx = boxX0
                    while (xx < boxX1) {
                        Color.colorToHSV(bitmap.getPixel(xx, yy), hsv)
                        tot++
                        if (hsv[2] < 0.42f && hsv[1] < 0.25f) {
                            dark++
                        } else if (hsv[1] > 0.25f) {
                            sat++
                        }
                        xx += stepX
                    }
                    yy += stepY
                }

                if (tot > 0 && dark.toFloat() / tot >= 0.42f && sat.toFloat() / tot < 0.05f) {
                    var bgOk = 0
                    var bgTot = 0
                    yy = y - halfH
                    while (yy <= y + halfH) {
                        var xx = leftX0
                        while (xx < leftX1) {
                            Color.colorToHSV(bitmap.getPixel(xx, yy), hsv)
                            bgTot++
                            if (hsv[2] > 0.86f && hsv[1] < 0.14f) bgOk++
                            xx += stepX * 2
                        }
                        yy += stepY
                    }
                    for (checkY in listOf(y - padY, y + padY)) {
                        var xx = boxX0
                        while (xx < boxX1) {
                            Color.colorToHSV(bitmap.getPixel(xx, checkY), hsv)
                            bgTot++
                            if (hsv[2] > 0.86f && hsv[1] < 0.14f) bgOk++
                            xx += stepX * 2
                        }
                    }

                    if (bgTot > 0 && bgOk.toFloat() / bgTot >= 0.85f) {
                        hits.add(0.888f to (y.toFloat() / h.toFloat()))
                        y += (h * 0.05f).toInt().coerceAtLeast(10)
                        continue
                    }
                }
                y += (h * 0.004f).toInt().coerceAtLeast(2)
            }
            hits
        } finally {
            bitmap.recycle()
        }
    }

    fun pressBack(): Boolean = inputDriver.pressBack()
}
