package com.themisauto.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.themisauto.app.databinding.ActivityMainBinding
import com.themisauto.app.engine.AnomalyConfig
import com.themisauto.app.engine.AttributeColor
import com.themisauto.app.engine.AutomationRunner
import com.themisauto.app.engine.FieldworkConfig
import com.themisauto.app.engine.InputDriver
import com.themisauto.app.engine.StudyConfig
import com.themisauto.app.engine.TaskRegistry
import com.themisauto.app.overlay.FloatingOverlayManager
import com.themisauto.app.service.AutoAccessibilityService
import com.themisauto.app.service.ScreenCaptureService
import com.themisauto.app.shizuku.ShizukuController
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var hasAutoCollapsedPermissions = false

    private val capturePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            Toast.makeText(this, "截屏服务已启动", Toast.LENGTH_SHORT).show()
            binding.root.postDelayed({ refreshPermissionStatus() }, 300L)
        } else {
            Toast.makeText(this, "未授予截屏权限", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { reqCode, grantResult ->
        if (reqCode == ShizukuController.REQUEST_CODE && grantResult == PackageManager.PERMISSION_GRANTED) {
            ShizukuController.bindIfAuthorized(this)
            Toast.makeText(this, "Shizuku 已授权，正在连接...", Toast.LENGTH_SHORT).show()
            binding.root.postDelayed({ refreshPermissionStatus() }, 400L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySafeAreaInsets()
        Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        StudyConfig.load(this)
        FieldworkConfig.load(this)
        AnomalyConfig.load(this)
        requestNotificationPermissionIfNeeded()
        setupCollapsibles()
        setupPermissionButtons()
        populateUnifiedTasks()
        setupActionButtons()
        observeLogs()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (ShizukuController.hasPermission && !ShizukuController.isReady) {
            ShizukuController.bindIfAuthorized(this)
        }
        refreshPermissionStatus()
    }

    /**
     * 适配 Android 15 全面屏与顶部挖孔摄像头/状态栏：自动叠加系统安全区留白，避免标题与摄像头/时间重叠。
     */
    private fun applySafeAreaInsets() {
        val container = binding.mainContentContainer
        val baseLeft = container.paddingLeft
        val baseTop = container.paddingTop
        val baseRight = container.paddingRight
        val baseBottom = container.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll) { _, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            container.setPadding(
                baseLeft + safe.left,
                baseTop + safe.top,
                baseRight + safe.right,
                baseBottom + safe.bottom
            )
            insets
        }
    }

    private fun setupCollapsibles() {
        binding.headerPermissions.setOnClickListener {
            val visible = binding.bodyPermissions.visibility == View.VISIBLE
            binding.bodyPermissions.visibility = if (visible) View.GONE else View.VISIBLE
            refreshPermissionStatus()
        }

        binding.headerLogs.setOnClickListener {
            val visible = binding.tvLogOutput.visibility == View.VISIBLE
            binding.tvLogOutput.visibility = if (visible) View.GONE else View.VISIBLE
            binding.tvLogsToggle.text = if (visible) "展开 ▾" else "收起 ▴"
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun setupPermissionButtons() {
        binding.btnShizuku.setOnClickListener {
            if (!ShizukuController.isBinderAlive) {
                Toast.makeText(this, "请先打开 Shizuku App 并启动服务", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (ShizukuController.hasPermission) {
                ShizukuController.bindIfAuthorized(this)
                Toast.makeText(this, "正在连接 Shizuku 服务...", Toast.LENGTH_SHORT).show()
                binding.root.postDelayed({ refreshPermissionStatus() }, 400L)
            } else {
                ShizukuController.requestPermission()
            }
        }

        binding.btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnCapture.setOnClickListener {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            capturePermissionLauncher.launch(mgr.createScreenCaptureIntent())
        }
    }

    /**
     * 将每个任务的开关与该任务专属参数直接合并在一起：
     * 进修副本 / 外勤委托 / 异常关卡 的参数面板直接内嵌在各自开关下方，不再拆开堆叠。
     */
    private fun populateUnifiedTasks() {
        binding.taskListContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val tasks = TaskRegistry.allTasks

        tasks.forEachIndexed { index, task ->
            val row = inflater.inflate(R.layout.item_task_toggle, binding.taskListContainer, false)
            val headerRow = row.findViewById<View>(R.id.taskHeaderRow)
            val tvTitle = row.findViewById<TextView>(R.id.tvTaskTitle)
            val rowSub = row.findViewById<View>(R.id.rowTaskSub)
            val tvSummary = row.findViewById<TextView>(R.id.tvTaskParamSummary)
            val tvToggle = row.findViewById<TextView>(R.id.tvTaskParamToggle)
            val sw = row.findViewById<MaterialSwitch>(R.id.switchTask)
            val paramContainer = row.findViewById<FrameLayout>(R.id.taskParamContainer)
            val divider = row.findViewById<View>(R.id.taskDivider)

            tvTitle.text = task.title
            sw.isChecked = TaskRegistry.isEnabled(task.id)
            if (index == tasks.lastIndex) {
                divider.visibility = View.GONE
            }

            val hasParams = task.id == "study_stages" || task.id == "fieldwork" || task.id == "anomaly_stages"
            if (hasParams) {
                rowSub.visibility = View.VISIBLE
                when (task.id) {
                    "study_stages" -> bindStudyParamPanel(inflater, paramContainer, tvSummary)
                    "fieldwork" -> bindFieldworkParamPanel(inflater, paramContainer, tvSummary)
                    "anomaly_stages" -> bindAnomalyParamPanel(inflater, paramContainer, tvSummary)
                }

                fun setExpanded(expanded: Boolean) {
                    paramContainer.visibility = if (expanded) View.VISIBLE else View.GONE
                    tvToggle.text = if (expanded) "收起 ▴" else "参数 ▾"
                }

                headerRow.setOnClickListener {
                    setExpanded(paramContainer.visibility != View.VISIBLE)
                }
                rowSub.alpha = if (sw.isChecked) 1.0f else 0.45f
            }

            sw.setOnCheckedChangeListener { _, checked ->
                TaskRegistry.setEnabled(task.id, checked)
                if (hasParams) {
                    rowSub.alpha = if (checked) 1.0f else 0.45f
                    if (!checked) {
                        paramContainer.visibility = View.GONE
                        tvToggle.text = "参数 ▾"
                    }
                }
            }

            binding.taskListContainer.addView(row)
        }
    }

    private fun bindStudyParamPanel(
        inflater: LayoutInflater,
        container: FrameLayout,
        tvSummary: TextView
    ) {
        val panel = inflater.inflate(R.layout.panel_study_params, container, false)
        val list = panel.findViewById<LinearLayout>(R.id.studyStageContainer)

        fun refreshSummary() {
            val expo = StudyConfig.getCount("会展顾问")
            val exam = StudyConfig.getCount("业务考核")
            tvSummary.text = "会展顾问 $expo 次 · 业务考核 $exam 次"
        }

        for (stage in StudyConfig.stages) {
            val item = inflater.inflate(R.layout.item_fieldwork_district, list, false)
            item.findViewById<TextView>(R.id.tvDistrictName).text = stage
            val tvCount = item.findViewById<TextView>(R.id.tvDistrictCount)
            tvCount.text = StudyConfig.getCount(stage).toString()

            item.findViewById<View>(R.id.btnDistrictMinus).setOnClickListener {
                if (StudyConfig.decrement(this, stage)) {
                    tvCount.text = StudyConfig.getCount(stage).toString()
                    refreshSummary()
                }
            }
            item.findViewById<View>(R.id.btnDistrictPlus).setOnClickListener {
                if (StudyConfig.increment(this, stage)) {
                    tvCount.text = StudyConfig.getCount(stage).toString()
                    refreshSummary()
                } else {
                    Toast.makeText(this, "每个进修副本每日最多 ${StudyConfig.MAX_PER_STAGE} 次", Toast.LENGTH_SHORT).show()
                }
            }
            list.addView(item)
        }

        refreshSummary()
        container.addView(panel)
    }

    private fun bindFieldworkParamPanel(
        inflater: LayoutInflater,
        container: FrameLayout,
        tvSummary: TextView
    ) {
        val panel = inflater.inflate(R.layout.panel_fieldwork_params, container, false)
        val list = panel.findViewById<LinearLayout>(R.id.fieldworkDistrictContainer)
        val tvTotal = panel.findViewById<TextView>(R.id.tvFieldworkTotal)
        val btnBlue = panel.findViewById<MaterialButton>(R.id.btnTeamBlue)
        val btnRed = panel.findViewById<MaterialButton>(R.id.btnTeamRed)
        val btnGreen = panel.findViewById<MaterialButton>(R.id.btnTeamGreen)
        val countViews = mutableMapOf<String, TextView>()

        fun refreshAll() {
            val total = FieldworkConfig.totalCount()
            tvTotal.text = "总计：$total / ${FieldworkConfig.MAX_TOTAL}"
            for ((district, tv) in countViews) {
                tv.text = FieldworkConfig.getCount(district).toString()
            }
            val b = FieldworkConfig.getTeamForColor(AttributeColor.BLUE) ?: "编组1"
            val r = FieldworkConfig.getTeamForColor(AttributeColor.RED) ?: "编组2"
            val g = FieldworkConfig.getTeamForColor(AttributeColor.GREEN) ?: "编组3"
            btnBlue.text = "🔵 $b"
            btnRed.text = "🔴 $r"
            btnGreen.text = "🟢 $g"
            tvSummary.text = "共 $total/${FieldworkConfig.MAX_TOTAL} 次 · 蓝${b.removePrefix("编组")} 红${r.removePrefix("编组")} 绿${g.removePrefix("编组")}"
        }

        for (district in FieldworkConfig.districts) {
            val item = inflater.inflate(R.layout.item_fieldwork_district, list, false)
            item.findViewById<TextView>(R.id.tvDistrictName).text = district
            val tvCount = item.findViewById<TextView>(R.id.tvDistrictCount)
            countViews[district] = tvCount

            item.findViewById<View>(R.id.btnDistrictMinus).setOnClickListener {
                if (FieldworkConfig.decrement(this, district)) {
                    refreshAll()
                }
            }
            item.findViewById<View>(R.id.btnDistrictPlus).setOnClickListener {
                if (!FieldworkConfig.increment(this, district)) {
                    val msg = if (FieldworkConfig.getCount(district) >= FieldworkConfig.MAX_PER_DISTRICT) {
                        "单个区域每天最多 ${FieldworkConfig.MAX_PER_DISTRICT} 次"
                    } else {
                        "外勤总计最多 ${FieldworkConfig.MAX_TOTAL} 次"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                } else {
                    refreshAll()
                }
            }
            list.addView(item)
        }

        btnBlue.setOnClickListener {
            FieldworkConfig.cycleTeamForColor(this, AttributeColor.BLUE)
            refreshAll()
        }
        btnRed.setOnClickListener {
            FieldworkConfig.cycleTeamForColor(this, AttributeColor.RED)
            refreshAll()
        }
        btnGreen.setOnClickListener {
            FieldworkConfig.cycleTeamForColor(this, AttributeColor.GREEN)
            refreshAll()
        }

        refreshAll()
        container.addView(panel)
    }

    private fun bindAnomalyParamPanel(
        inflater: LayoutInflater,
        container: FrameLayout,
        tvSummary: TextView
    ) {
        val panel = inflater.inflate(R.layout.panel_anomaly_params, container, false)
        val btnMaterial = panel.findViewById<MaterialButton>(R.id.btnAnomalyMaterial)
        val btnMinus = panel.findViewById<View>(R.id.btnAnomalyMinus)
        val btnPlus = panel.findViewById<View>(R.id.btnAnomalyPlus)
        val tvTimes = panel.findViewById<TextView>(R.id.tvAnomalyTimes)

        fun refresh() {
            val preset = AnomalyConfig.currentPreset()
            val times = AnomalyConfig.getTimes()
            btnMaterial.text = preset.label
            tvTimes.text = times.toString()
            tvSummary.text = "${preset.label} × $times 次"
        }

        btnMaterial.setOnClickListener {
            AnomalyConfig.cyclePreset(this)
            refresh()
        }
        btnMinus.setOnClickListener {
            if (AnomalyConfig.decrementTimes(this)) refresh()
        }
        btnPlus.setOnClickListener {
            if (AnomalyConfig.incrementTimes(this)) {
                refresh()
            } else {
                Toast.makeText(this, "异常关卡每日最多 ${AnomalyConfig.MAX_TIMES} 次", Toast.LENGTH_SHORT).show()
            }
        }

        refresh()
        container.addView(panel)
    }

    private fun setupActionButtons() {
        binding.btnStartOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先开启悬浮窗权限", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!InputDriver.isAnyReady) {
                Toast.makeText(this, "请先开启 Shizuku 或无障碍服务（二选一）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!ScreenCaptureService.isReady) {
                Toast.makeText(this, "请先授权屏幕截图权限", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            FloatingOverlayManager.show(this)
            Toast.makeText(this, "悬浮控制条已弹出，请切换到游戏点「开始」", Toast.LENGTH_SHORT).show()
        }

        binding.btnStopAll.setOnClickListener {
            AutomationRunner.stop()
            FloatingOverlayManager.hide()
            stopService(Intent(this, ScreenCaptureService::class.java))
            refreshPermissionStatus()
            Toast.makeText(this, "已停止全部服务", Toast.LENGTH_SHORT).show()
        }

        binding.btnCopyLog.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ThemisAutoLog", AutomationRunner.logText.value))
            Toast.makeText(this, "已复制日志到剪贴板", Toast.LENGTH_SHORT).show()
        }
    }

    private fun observeLogs() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AutomationRunner.logText.collect { text ->
                    binding.tvLogOutput.text = text
                }
            }
        }
    }

    private fun refreshPermissionStatus() {
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val inSystemList = enabledServices.contains(packageName)

        val shizukuReady = ShizukuController.isReady
        val shizukuAlive = ShizukuController.isBinderAlive
        binding.tvShizukuStatus.text = when {
            shizukuReady -> "已连接（优先使用）"
            shizukuAlive && ShizukuController.hasPermission -> "已授权，点击连接"
            shizukuAlive -> "Shizuku 已运行，点击授权"
            else -> "未启动 Shizuku"
        }
        binding.tvShizukuStatus.setTextColor(
            ContextCompat.getColor(
                this,
                when {
                    shizukuReady -> R.color.status_ok
                    shizukuAlive -> R.color.status_warn
                    else -> R.color.text_secondary
                }
            )
        )

        val accOk = AutoAccessibilityService.isReady
        binding.tvAccessibilityStatus.text = if (accOk) "已开启" else "未开启"
        binding.tvAccessibilityStatus.setTextColor(
            ContextCompat.getColor(this, if (accOk) R.color.status_ok else R.color.status_err)
        )

        val overlayOk = Settings.canDrawOverlays(this)
        binding.tvOverlayStatus.text = if (overlayOk) "已开启" else "未开启"
        binding.tvOverlayStatus.setTextColor(
            ContextCompat.getColor(this, if (overlayOk) R.color.status_ok else R.color.status_err)
        )

        val captureOk = ScreenCaptureService.isReady
        binding.tvCaptureStatus.text = if (captureOk) "已授权运行中" else "未授权"
        binding.tvCaptureStatus.setTextColor(
            ContextCompat.getColor(this, if (captureOk) R.color.status_ok else R.color.status_warn)
        )

        val allReady = InputDriver.isAnyReady && overlayOk && captureOk
        if (allReady && !hasAutoCollapsedPermissions) {
            binding.bodyPermissions.visibility = View.GONE
            hasAutoCollapsedPermissions = true
        }
        val expanded = binding.bodyPermissions.visibility == View.VISIBLE
        binding.tvPermissionSummary.text = if (allReady) {
            if (expanded) "全部就绪 ▴" else "全部就绪 ▾"
        } else {
            if (expanded) "待授权 ▴" else "待授权 ▾"
        }
        binding.tvPermissionSummary.setTextColor(
            ContextCompat.getColor(this, if (allReady) R.color.status_ok else R.color.status_warn)
        )

        AutomationRunner.appendLog(
            "[自检] 设备=${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}(API ${Build.VERSION.SDK_INT}) | Shizuku=$shizukuReady | 无障碍=$accOk | 系统列表=$inSystemList"
        )
    }
}
