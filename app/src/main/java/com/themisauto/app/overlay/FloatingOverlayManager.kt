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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 游戏内极简可拖动悬浮控制条：
 * 1. 待机时仅保留「开始 / × / 简短状态」，精简不挡视野；
 * 2. 运行任务时自动收起为顶部状态栏下方居中的超薄胶囊，避开摄像头与全部游戏按钮；
 * 3. 提供自动点击穿透保护：若脚本触控坐标与悬浮窗重叠，瞬间开启 FLAG_NOT_TOUCHABLE 放行本次触控。
 */
object FloatingOverlayManager {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var observeJob: Job? = null
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var savedIdleX: Int = 24
    private var savedIdleY: Int = 220
    private var isCompactRunning: Boolean = false

    val isShowing: Boolean
        get() = overlayView != null

    fun getOverlayScreenRect(): Rect? {
        val view = overlayView ?: return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        if (view.width <= 0 || view.height <= 0) return null
        return Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
    }

    suspend fun <T> withTouchPassThroughIfNeeded(
        vararg points: Pair<Float, Float>,
        block: suspend () -> T
    ): T {
        val rect = getOverlayScreenRect() ?: return block()
        val padded = Rect(rect.left - 36, rect.top - 36, rect.right + 36, rect.bottom + 36)
        val intersects = points.any { (px, py) -> padded.contains(px.toInt(), py.toInt()) }
        if (!intersects) return block()

        setTouchPassThrough(true)
        delay(35L)
        return try {
            block()
        } finally {
            delay(25L)
            setTouchPassThrough(false)
        }
    }

    private suspend fun setTouchPassThrough(passThrough: Boolean) {
        withContext(Dispatchers.Main.immediate) {
            val view = overlayView ?: return@withContext
            val wm = windowManager ?: return@withContext
            val params = layoutParams ?: return@withContext
            val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            val newFlags = if (passThrough) params.flags or flag else params.flags and flag.inv()
            if (newFlags != params.flags) {
                params.flags = newFlags
                view.alpha = if (passThrough) 0.25f else if (isCompactRunning) 0.80f else 1.0f
                runCatching { wm.updateViewLayout(view, params) }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    fun show(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (!Settings.canDrawOverlays(appCtx)) return false
        if (overlayView != null) return true

        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val themedCtx = ContextThemeWrapper(appCtx, R.style.Theme_ThemisAuto)
        val view = LayoutInflater.from(themedCtx).inflate(R.layout.view_floating_overlay, null)

        val dm = appCtx.resources.displayMetrics
        savedIdleX = (dm.widthPixels - (195 * dm.density).toInt()).coerceAtLeast(16)
        savedIdleY = (dm.heightPixels * 0.14f).toInt().coerceAtLeast(120)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedIdleX
            y = savedIdleY
        }

        val root = view.findViewById<View>(R.id.floatingRoot)
        val tvDrag = view.findViewById<TextView>(R.id.tvDragHandle)
        val btnRun = view.findViewById<Button>(R.id.btnOverlayRun)
        val tvCompactStatus = view.findViewById<TextView>(R.id.tvCompactStatus)
        val btnClose = view.findViewById<Button>(R.id.btnOverlayClose)
        val tvStatus = view.findViewById<TextView>(R.id.tvOverlayStatus)

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        val dragListener = View.OnTouchListener { _, event ->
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
                    if (!isCompactRunning) {
                        savedIdleX = params.x
                        savedIdleY = params.y
                    }
                    runCatching { wm.updateViewLayout(view, params) }
                    true
                }
                else -> false
            }
        }
        tvDrag.setOnTouchListener(dragListener)
        tvCompactStatus.setOnTouchListener(dragListener)

        btnRun.setOnClickListener {
            if (AutomationRunner.isRunning.value) {
                AutomationRunner.stop()
            } else {
                AutomationRunner.startSelectedTasks()
            }
        }

        btnClose.setOnClickListener {
            AutomationRunner.stop()
            hide()
        }

        wm.addView(view, params)
        windowManager = wm
        overlayView = view
        layoutParams = params
        isCompactRunning = false

        val density = dm.density
        val statusBarResId = appCtx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarPx = if (statusBarResId > 0) {
            appCtx.resources.getDimensionPixelSize(statusBarResId)
        } else {
            (32 * density).toInt()
        }

        observeJob = uiScope.launch {
            launch {
                AutomationRunner.isRunning.collect { running ->
                    isCompactRunning = running
                    if (running) {
                        btnRun.text = "停止"
                        tvDrag.visibility = View.GONE
                        btnClose.visibility = View.GONE
                        tvStatus.visibility = View.GONE
                        tvCompactStatus.visibility = View.VISIBLE
                        val padH = (6 * density).toInt()
                        val padV = (3 * density).toInt()
                        root.setPadding(padH, padV, padH, padV)
                        view.alpha = 0.80f

                        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        params.x = 0
                        params.y = statusBarPx + (2 * density).toInt()
                        runCatching { wm.updateViewLayout(view, params) }
                    } else {
                        btnRun.text = "开始"
                        tvDrag.visibility = View.VISIBLE
                        btnClose.visibility = View.VISIBLE
                        tvStatus.visibility = View.VISIBLE
                        tvCompactStatus.visibility = View.GONE
                        val pad = (8 * density).toInt()
                        root.setPadding(pad, pad, pad, pad)
                        view.alpha = 1.0f

                        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                        params.gravity = Gravity.TOP or Gravity.START
                        params.x = savedIdleX
                        params.y = savedIdleY
                        runCatching { wm.updateViewLayout(view, params) }
                    }
                }
            }
            launch {
                AutomationRunner.statusText.collect { status ->
                    tvStatus.text = status
                    tvCompactStatus.text = status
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
        isCompactRunning = false
    }
}
