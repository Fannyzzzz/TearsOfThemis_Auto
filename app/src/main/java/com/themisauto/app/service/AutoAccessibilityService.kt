package com.themisauto.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import androidx.core.app.NotificationCompat
import com.themisauto.app.R
import com.themisauto.app.engine.AutomationRunner
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.random.Random

class AutoAccessibilityService : AccessibilityService() {

    companion object {
        private const val KEEP_ALIVE_CHANNEL_ID = "themis_auto_accessibility"
        private const val KEEP_ALIVE_NOTIF_ID = 1002

        @Volatile
        var instance: AutoAccessibilityService? = null
            private set

        @Volatile
        var currentForegroundPackage: String? = null
            private set

        val isReady: Boolean
            get() = instance != null
    }

    override fun onCreate() {
        super.onCreate()
        AutomationRunner.appendLog("[无障碍] onCreate 已调用")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        promoteToForeground()
        AutomationRunner.appendLog("[无障碍] onServiceConnected 已连接成功！")
    }

    private fun promoteToForeground() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                KEEP_ALIVE_CHANNEL_ID,
                "无障碍保活通知",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
            val notification = NotificationCompat.Builder(this, KEEP_ALIVE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("未定日常助手 · 无障碍运行中")
                .setContentText("保持后台存活，防止被系统清理")
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    KEEP_ALIVE_NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(KEEP_ALIVE_NOTIF_ID, notification)
            }
        }.onFailure { e ->
            AutomationRunner.appendLog("[无障碍] 前台保活启动提示：${e.message}")
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AutomationRunner.appendLog("[无障碍] onUnbind 系统解绑了服务")
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (!pkg.isNullOrBlank() && pkg != packageName && pkg != "com.android.systemui") {
                currentForegroundPackage = pkg
            }
        }
    }

    override fun onInterrupt() {
        AutomationRunner.appendLog("[无障碍] onInterrupt 被系统中断")
    }

    override fun onDestroy() {
        AutomationRunner.appendLog("[无障碍] onDestroy 服务已销毁")
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    suspend fun tap(
        x: Float,
        y: Float,
        jitterPx: Int = 6,
        durationMs: Long = 65L
    ): Boolean {
        val dx = if (jitterPx > 0) Random.nextInt(-jitterPx, jitterPx + 1) else 0
        val dy = if (jitterPx > 0) Random.nextInt(-jitterPx, jitterPx + 1) else 0
        val targetX = max(1f, x + dx)
        val targetY = max(1f, y + dy)

        val path = Path().apply { moveTo(targetX, targetY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureSuspend(gesture)
    }

    suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 350L
    ): Boolean {
        val path = Path().apply {
            moveTo(max(1f, startX), max(1f, startY))
            lineTo(max(1f, endX), max(1f, endY))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureSuspend(gesture)
    }

    fun pressBack(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }
}
