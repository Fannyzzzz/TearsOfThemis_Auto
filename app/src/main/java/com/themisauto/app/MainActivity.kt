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
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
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
    ) { /* 通知权限仅用于前台服务展示，拒绝也不阻断核心逻辑 */ }

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { reqCode, grantResult ->
        if (reqCode == ShizukuController.REQUEST_CODE && grantResult == PackageManager.PERMISSION_GRANTED) {
            ShizukuController.bindIfAuthorized(this)
            Toast.makeText(this, "Shizuku 已授权，正在连接...", Toast.LENGTH_SHORT).show()
            binding.root.postDelayed({ refreshPermissionStatus() }, 400L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Shizuku.addRequestPermissionResultListener(shizukuPermListener)
        StudyConfig.load(this)
        FieldworkConfig.load(this)
        AnomalyConfig.load(this)
        requestNotificationPermissionIfNeeded()
        setupPermissionButtons()
        populateTaskToggles()
        populateStudyConfig()
        populateFieldworkConfig()
        populateAnomalyConfig()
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

    private fun populateTaskToggles() {
        binding.taskListContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (task in TaskRegistry.allTasks) {
            val row = inflater.inflate(R.layout.item_task_toggle, binding.taskListContainer, false)
            row.findViewById<TextView>(R.id.tvTaskTitle).text = task.title
            row.findViewById<TextView>(R.id.tvTaskDesc).text = task.description
            val sw = row.findViewById<MaterialSwitch>(R.id.switchTask)
            sw.isChecked = TaskRegistry.isEnabled(task.id)
            sw.setOnCheckedChangeListener { _, checked ->
                TaskRegistry.setEnabled(task.id, checked)
            }
            binding.taskListContainer.addView(row)
        }
    }

    private fun populateStudyConfig() {
        binding.studyStageContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (stage in StudyConfig.stages) {
            val row = inflater.inflate(R.layout.item_fieldwork_district, binding.studyStageContainer, false)
            row.findViewById<TextView>(R.id.tvDistrictName).text = stage
            val tvCount = row.findViewById<TextView>(R.id.tvDistrictCount)
            tvCount.text = StudyConfig.getCount(stage).toString()

            row.findViewById<android.view.View>(R.id.btnDistrictMinus).setOnClickListener {
                if (StudyConfig.decrement(this, stage)) {
                    tvCount.text = StudyConfig.getCount(stage).toString()
                }
            }
            row.findViewById<android.view.View>(R.id.btnDistrictPlus).setOnClickListener {
                if (StudyConfig.increment(this, stage)) {
                    tvCount.text = StudyConfig.getCount(stage).toString()
                } else {
                    Toast.makeText(this, "每个进修副本每日最多 ${StudyConfig.MAX_PER_STAGE} 次", Toast.LENGTH_SHORT).show()
                }
            }
            binding.studyStageContainer.addView(row)
        }
    }

    private fun populateFieldworkConfig() {
        binding.fieldworkDistrictContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val countViews = mutableMapOf<String, TextView>()

        fun refreshTotals() {
            val total = FieldworkConfig.totalCount()
            binding.tvFieldworkTotal.text = "总计：$total / ${FieldworkConfig.MAX_TOTAL}"
            for ((district, tv) in countViews) {
                tv.text = FieldworkConfig.getCount(district).toString()
            }
        }

        for (district in FieldworkConfig.districts) {
            val row = inflater.inflate(R.layout.item_fieldwork_district, binding.fieldworkDistrictContainer, false)
            row.findViewById<TextView>(R.id.tvDistrictName).text = district
            val tvCount = row.findViewById<TextView>(R.id.tvDistrictCount)
            countViews[district] = tvCount

            row.findViewById<android.view.View>(R.id.btnDistrictMinus).setOnClickListener {
                if (FieldworkConfig.decrement(this, district)) {
                    refreshTotals()
                }
            }
            row.findViewById<android.view.View>(R.id.btnDistrictPlus).setOnClickListener {
                if (!FieldworkConfig.increment(this, district)) {
                    val msg = if (FieldworkConfig.getCount(district) >= FieldworkConfig.MAX_PER_DISTRICT) {
                        "单个区域每天最多 ${FieldworkConfig.MAX_PER_DISTRICT} 次"
                    } else {
                        "外勤总计最多 ${FieldworkConfig.MAX_TOTAL} 次"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                } else {
                    refreshTotals()
                }
            }
            binding.fieldworkDistrictContainer.addView(row)
        }
        refreshTotals()

        binding.btnTeamBlue.text = FieldworkConfig.getTeamForColor(AttributeColor.BLUE) ?: "编组1"
        binding.btnTeamRed.text = FieldworkConfig.getTeamForColor(AttributeColor.RED) ?: "编组2"
        binding.btnTeamGreen.text = FieldworkConfig.getTeamForColor(AttributeColor.GREEN) ?: "编组3"

        binding.btnTeamBlue.setOnClickListener {
            binding.btnTeamBlue.text = FieldworkConfig.cycleTeamForColor(this, AttributeColor.BLUE)
        }
        binding.btnTeamRed.setOnClickListener {
            binding.btnTeamRed.text = FieldworkConfig.cycleTeamForColor(this, AttributeColor.RED)
        }
        binding.btnTeamGreen.setOnClickListener {
            binding.btnTeamGreen.text = FieldworkConfig.cycleTeamForColor(this, AttributeColor.GREEN)
        }
    }

    private fun populateAnomalyConfig() {
        binding.btnAnomalyMaterial.text = AnomalyConfig.currentPreset().label
        binding.tvAnomalyTimes.text = AnomalyConfig.getTimes().toString()

        binding.btnAnomalyMaterial.setOnClickListener {
            binding.btnAnomalyMaterial.text = AnomalyConfig.cyclePreset(this).label
        }
        binding.btnAnomalyMinus.setOnClickListener {
            if (AnomalyConfig.decrementTimes(this)) {
                binding.tvAnomalyTimes.text = AnomalyConfig.getTimes().toString()
            }
        }
        binding.btnAnomalyPlus.setOnClickListener {
            if (AnomalyConfig.incrementTimes(this)) {
                binding.tvAnomalyTimes.text = AnomalyConfig.getTimes().toString()
            } else {
                Toast.makeText(this, "异常关卡每日最多 ${AnomalyConfig.MAX_TIMES} 次", Toast.LENGTH_SHORT).show()
            }
        }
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
            Toast.makeText(this, "悬浮控制条已显示，可切换到游戏", Toast.LENGTH_SHORT).show()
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
        AutomationRunner.appendLog(
            "[自检] 设备=${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}(API ${Build.VERSION.SDK_INT}) | Shizuku=$shizukuReady | 无障碍=$accOk | 系统列表=$inSystemList"
        )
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
    }
}
