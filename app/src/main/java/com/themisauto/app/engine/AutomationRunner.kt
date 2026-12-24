package com.themisauto.app.engine

import android.util.Log
import com.themisauto.app.ocr.OcrEngine
import com.themisauto.app.service.AutoAccessibilityService
import com.themisauto.app.service.ScreenCaptureService
import com.themisauto.app.tasks.CommonPopupHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AutomationRunner {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ocrEngine by lazy { OcrEngine() }
    private var currentJob: Job? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _statusText = MutableStateFlow("就绪：切换到游戏后点击开始")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val logLines = ArrayDeque<String>(200)
    private val _logText = MutableStateFlow("等待启动...")
    val logText: StateFlow<String> = _logText.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun appendLog(msg: String) {
        val line = "[${timeFormat.format(Date())}] $msg"
        Log.i("ThemisAuto", line)
        synchronized(logLines) {
            if (logLines.size >= 150) {
                logLines.removeFirst()
            }
            logLines.addLast(line)
            _logText.value = logLines.joinToString("\n")
        }
    }

    fun clearLogs() {
        synchronized(logLines) {
            logLines.clear()
            _logText.value = "日志已清空，等待启动..."
        }
    }

    fun startSelectedTasks() {
        startTasks(TaskRegistry.selectedTasks())
    }

    fun startSingleTaskById(taskId: String) {
        val task = TaskRegistry.allTasks.firstOrNull { it.id == taskId }
        if (task == null) {
            updateStatus("未找到任务：$taskId")
            return
        }
        startTasks(listOf(task))
    }

    private fun startTasks(tasks: List<DailyTask>) {
        if (_isRunning.value) return

        val capture = ScreenCaptureService.instance
        val driver = InputDriver.resolveActive()
        if (capture == null || !ScreenCaptureService.isReady) {
            updateStatus("未授权截屏权限，请先在主界面授权")
            return
        }
        if (driver == null) {
            updateStatus("未开启 Shizuku 或无障碍服务，请先授权")
            return
        }

        if (tasks.isEmpty()) {
            updateStatus("未勾选任何任务")
            return
        }

        // 记录点击「开始」时当前前台游戏包名，防止中途切出游戏误点其他应用
        val lockedGamePkg = driver.currentForegroundPackage()

        val statusBarResId = capture.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarPx = if (statusBarResId > 0) capture.resources.getDimensionPixelSize(statusBarResId) else 0

        _isRunning.value = true
        currentJob = scope.launch {
            val ctx = AutomationContext(
                captureService = capture,
                inputDriver = driver,
                ocrEngine = ocrEngine,
                targetGamePackage = lockedGamePkg,
                statusBarHeightPx = statusBarPx,
                onStatus = { updateStatus(it) },
                onLog = { appendLog(it) }
            )
            var consecutiveRecoveryFailures = 0
            try {
                appendLog("=== 开始执行 ${tasks.size} 个任务（${driver.name} | 锁定前台：$lockedGamePkg）===")
                for (task in tasks) {
                    val timeoutMs = if (task.id == "fieldwork") 10 * 60_000L else 3 * 60_000L
                    updateStatus("执行中：${task.title}")
                    try {
                        withTimeout(timeoutMs) {
                            task.run(ctx)
                        }
                        consecutiveRecoveryFailures = 0
                    } catch (abort: AutomationAbortException) {
                        // 致命异常或切出游戏，直接向外抛出中止全部任务
                        throw abort
                    } catch (_: TimeoutCancellationException) {
                        appendLog("任务「${task.title}」执行超时，尝试恢复主界面后继续下一项")
                        updateStatus("「${task.title}」超时，尝试恢复...")
                        val recovered = CommonPopupHandler.returnToMainScreen(ctx)
                        if (!recovered) {
                            consecutiveRecoveryFailures++
                            if (consecutiveRecoveryFailures >= 2) {
                                throw AutomationAbortException("连续多次无法回到游戏主界面，已安全停止")
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("任务「${task.title}」异常：${e.message}，尝试跳过并恢复")
                        val recovered = CommonPopupHandler.returnToMainScreen(ctx)
                        if (!recovered) {
                            consecutiveRecoveryFailures++
                            if (consecutiveRecoveryFailures >= 2) {
                                throw AutomationAbortException("界面状态异常且无法恢复，已安全停止")
                            }
                        }
                    }
                }
                updateStatus("全部已选任务执行完毕")
                appendLog("=== 执行完成 ===")
            } catch (abort: AutomationAbortException) {
                updateStatus(abort.message ?: "检测到异常状态，已安全停止")
                appendLog("安全中止：${abort.message}")
            } catch (_: CancellationException) {
                updateStatus("已手动停止")
                appendLog("=== 任务已取消 ===")
            } catch (e: Exception) {
                updateStatus("运行出错：${e.message}")
                appendLog("异常：${e.stackTraceToString().take(400)}")
            } finally {
                _isRunning.value = false
            }
        }
    }

    /**
     * 内置 OCR 调试模式：一键抓取当前画面并输出全部文字及屏幕比例坐标。
     */
    fun runOcrDebugOnce() {
        if (_isRunning.value) return

        val capture = ScreenCaptureService.instance
        if (capture == null || !ScreenCaptureService.isReady) {
            updateStatus("未授权截屏权限，无法识字")
            return
        }

        _isRunning.value = true
        currentJob = scope.launch {
            try {
                updateStatus("正在截屏并离线识字...")
                val bitmap = capture.captureBitmap()
                if (bitmap == null) {
                    updateStatus("截屏失败，请重试")
                    return@launch
                }
                val frame = try {
                    ocrEngine.recognize(bitmap)
                } finally {
                    bitmap.recycle()
                }
                val report = frame.formatDebugReport()
                appendLog("--- OCR 调试结果 ---\n$report")
                updateStatus("识字完成：共 ${frame.items.size} 条（已写入日志）")
            } catch (_: CancellationException) {
                updateStatus("已取消识字")
            } catch (e: Exception) {
                updateStatus("识字失败：${e.message}")
                appendLog("OCR 异常：${e.message}")
            } finally {
                _isRunning.value = false
            }
        }
    }

    fun stop() {
        currentJob?.cancel()
        currentJob = null
        _isRunning.value = false
    }

    private fun updateStatus(msg: String) {
        _statusText.value = msg
    }
}
