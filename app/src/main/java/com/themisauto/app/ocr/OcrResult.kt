package com.themisauto.app.ocr

import android.graphics.Rect

/**
 * 归一化感兴趣区域（0f..1f），适配任意屏幕比例。
 */
data class NormalizedRoi(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    fun contains(centerX: Float, centerY: Float, screenW: Int, screenH: Int): Boolean {
        if (screenW <= 0 || screenH <= 0) return false
        val rx = centerX / screenW
        val ry = centerY / screenH
        return rx in left..right && ry in top..bottom
    }

    companion object {
        val FULL = NormalizedRoi(0f, 0f, 1f, 1f)
    }
}

data class OcrTextItem(
    val text: String,
    val bounds: Rect
) {
    val centerX: Float get() = bounds.exactCenterX()
    val centerY: Float get() = bounds.exactCenterY()
}

data class OcrFrame(
    val width: Int,
    val height: Int,
    val items: List<OcrTextItem>
) {
    private fun String.noSpace(): String = replace(Regex("\\s+"), "")

    fun findContains(
        keyword: String,
        roi: NormalizedRoi = NormalizedRoi.FULL,
        ignoreCase: Boolean = true
    ): OcrTextItem? {
        val normKw = keyword.noSpace()
        return items.firstOrNull { item ->
            (item.text.contains(keyword, ignoreCase = ignoreCase) ||
                item.text.noSpace().contains(normKw, ignoreCase = ignoreCase)) &&
                roi.contains(item.centerX, item.centerY, width, height)
        }
    }

    /**
     * 精确匹配（自动忽略字间空格，如游戏里宽字距按钮「结 束」「确 定」「发 布」均能精确命中）。
     */
    fun findExact(
        text: String,
        roi: NormalizedRoi = NormalizedRoi.FULL,
        ignoreCase: Boolean = true
    ): OcrTextItem? {
        val normTarget = text.noSpace()
        return items.firstOrNull { item ->
            item.text.noSpace().equals(normTarget, ignoreCase = ignoreCase) &&
                roi.contains(item.centerX, item.centerY, width, height)
        }
    }

    fun findRegex(
        regex: Regex,
        roi: NormalizedRoi = NormalizedRoi.FULL
    ): OcrTextItem? {
        return items.firstOrNull { item ->
            regex.containsMatchIn(item.text) &&
                roi.contains(item.centerX, item.centerY, width, height)
        }
    }

    fun formatDebugReport(): String {
        val sb = StringBuilder()
        sb.appendLine("画面尺寸: ${width}x${height}，共识别 ${items.size} 条文本")
        items.forEachIndexed { idx, item ->
            val rx = "%.3f".format(item.centerX / width.coerceAtLeast(1))
            val ry = "%.3f".format(item.centerY / height.coerceAtLeast(1))
            sb.appendLine("[${idx + 1}] \"${item.text}\" @ (${item.centerX.toInt()}, ${item.centerY.toInt()}) [比例 $rx, $ry]")
        }
        return sb.toString()
    }
}
