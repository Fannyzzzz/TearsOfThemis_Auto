package com.themisauto.app.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.themisauto.app.overlay.FloatingOverlayManager
import kotlinx.coroutines.tasks.await

/**
 * 本地离线中文 OCR 引擎封装（基于 ML Kit 端侧模型，无需联网）。
 * 优化：
 * 1. 自动过滤掉本助手悬浮控制条区域内的文字，避免「开始」「识字」干扰游戏识别；
 * 2. 当 ML Kit 将相邻两个底栏按钮合并成一行（如「女神之影 基地&沙龙」）时，
 *    自动按空格拆分为独立的子词框并按字符比例精确估算各自边界，彻底解决点偏问题。
 */
class OcrEngine {

    private val recognizer = TextRecognition.getClient(
        ChineseTextRecognizerOptions.Builder().build()
    )

    suspend fun recognize(bitmap: Bitmap): OcrFrame {
        val image = InputImage.fromBitmap(bitmap, 0)
        val result = recognizer.process(image).await()
        val overlayRect = FloatingOverlayManager.getOverlayScreenRect()

        val items = mutableListOf<OcrTextItem>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val rect = line.boundingBox ?: continue
                val cleanText = line.text.trim()
                if (cleanText.isEmpty()) continue

                if (overlayRect != null && overlayRect.contains(rect.centerX(), rect.centerY())) {
                    continue
                }

                // 若一行内包含空格（例如底栏「女神之影 基地&沙龙」被合并），优先拆分出每个词的精确坐标框
                val tokens = cleanText.split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (tokens.size > 1) {
                    val totalLen = cleanText.length.coerceAtLeast(1)
                    var cursor = 0
                    for (token in tokens) {
                        val startIdx = cleanText.indexOf(token, cursor).coerceAtLeast(cursor)
                        val endIdx = (startIdx + token.length).coerceAtMost(totalLen)
                        cursor = endIdx
                        val left = rect.left + (rect.width() * startIdx / totalLen)
                        val right = rect.left + (rect.width() * endIdx / totalLen)
                        val subRect = android.graphics.Rect(left, rect.top, right.coerceAtLeast(left + 2), rect.bottom)
                        items.add(OcrTextItem(token, subRect))
                    }
                }

                items.add(OcrTextItem(cleanText, rect))
            }
        }
        return OcrFrame(
            width = bitmap.width,
            height = bitmap.height,
            items = items
        )
    }

    fun close() {
        recognizer.close()
    }
}
