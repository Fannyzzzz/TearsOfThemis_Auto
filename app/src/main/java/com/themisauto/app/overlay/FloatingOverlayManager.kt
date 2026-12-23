package com.themisauto.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.themisauto.app.R
import com.themisauto.app.engine.AutomationRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 游戏内可拖动悬浮控制条：提供 开始/停止、一键离线识字调试、实时状态显示。
 */
object FloatingOverlayManager {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var observeJob: Job? = null
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val isShowing: Boolean
        get() = overlayView != null

    /**
     * 返回当前悬浮窗在屏幕上的像素区域，供 OCR 引擎自动过滤掉悬浮窗自身的文字（「开始」「识字」等）。
     */
    fun getOverlayScreenRect(): Rect? {
        val view = overlayView ?: return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        if (view.width <= 0 || view.height <= 0) return null
        return Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    fun show(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (!Settings.canDrawOverlays(appCtx)) return false
        if (overlayView != null) return true

        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val themedCtx = ContextThemeWrapper(appCtx, R.style.Theme_ThemisAuto)
        val view = LayoutInflater.from(themedCtx).inflate(R.layout.view_floating_overlay, null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 16
            y = 240
        }

        val tvDrag = view.findViewById<TextView>(R.id.tvDragHandle)
        val btnRun = view.findViewById<Button>(R.id.btnOverlayRun)
        val btnOcr = view.findViewById<Button>(R.id.btnOverlayOcr)
        val btnClose = view.findViewById<Button>(R.id.btnOverlayClose)
        val tvStatus = view.findViewById<TextView>(R.id.tvOverlayStatus)

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        tvDrag.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    wm.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }

        btnRun.setOnClickListener {
            if (AutomationRunner.isRunning.value) {
                AutomationRunner.stop()
            } else {
                AutomationRunner.startSelectedTasks()
            }
        }

        btnOcr.setOnClickListener {
            AutomationRunner.runOcrDebugOnce()
        }

        btnClose.setOnClickListener {
            AutomationRunner.stop()
            hide()
        }

        wm.addView(view, params)
        windowManager = wm
        overlayView = view
        layoutParams = params

        observeJob = uiScope.launch {
            launch {
                AutomationRunner.isRunning.collect { running ->
                    btnRun.text = if (running) "停止" else "开始"
                    btnOcr.isEnabled = !running
                }
            }
            launch {
                AutomationRunner.statusText.collect { status ->
                    tvStatus.text = status
                }
            }
        }
        return true
    }

    fun hide() {
        observeJob?.cancel()
        observeJob = null
        val view = overlayView
        val wm = windowManager
        if (view != null && wm != null) {
            runCatching { wm.removeView(view) }
        }
        overlayView = null
        windowManager = null
        layoutParams = null
    }
}
