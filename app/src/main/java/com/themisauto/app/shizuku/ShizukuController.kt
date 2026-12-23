package com.themisauto.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.themisauto.app.engine.AutomationRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import kotlin.math.max
import kotlin.random.Random

object ShizukuController {

    const val REQUEST_CODE = 2001

    @Volatile
    private var shellService: IShellService? = null

    private var userServiceArgs: Shizuku.UserServiceArgs? = null

    val isBinderAlive: Boolean
        get() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    val hasPermission: Boolean
        get() = isBinderAlive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    val isReady: Boolean
        get() = hasPermission && shellService != null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            shellService = IShellService.Stub.asInterface(service)
            AutomationRunner.appendLog("[Shizuku] 特权点击服务已连接成功！")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            AutomationRunner.appendLog("[Shizuku] 特权点击服务已断开")
        }
    }

    fun bindIfAuthorized(context: Context) {
        if (!hasPermission || shellService != null) return
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_shell")
            .debuggable(false)
            .version(1)
        userServiceArgs = args
        runCatching {
            Shizuku.bindUserService(args, connection)
        }.onFailure { e ->
            AutomationRunner.appendLog("[Shizuku] 绑定失败：${e.message}")
        }
    }

    fun unbind() {
        val args = userServiceArgs ?: return
        runCatching { Shizuku.unbindUserService(args, connection, true) }
        shellService = null
    }

    fun requestPermission() {
        if (!isBinderAlive) return
        if (!hasPermission) {
            runCatching { Shizuku.requestPermission(REQUEST_CODE) }
        }
    }

    suspend fun tap(x: Float, y: Float, jitterPx: Int = 6): Boolean = withContext(Dispatchers.IO) {
        val svc = shellService ?: return@withContext false
        val dx = if (jitterPx > 0) Random.nextInt(-jitterPx, jitterPx + 1) else 0
        val dy = if (jitterPx > 0) Random.nextInt(-jitterPx, jitterPx + 1) else 0
        runCatching {
            svc.tap(max(1, (x + dx).toInt()), max(1, (y + dy).toInt()))
        }.getOrDefault(false)
    }

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 350L
    ): Boolean = withContext(Dispatchers.IO) {
        val svc = shellService ?: return@withContext false
        runCatching {
            svc.swipe(
                max(1, x1.toInt()),
                max(1, y1.toInt()),
                max(1, x2.toInt()),
                max(1, y2.toInt()),
                durationMs.toInt()
            )
        }.getOrDefault(false)
    }

    fun pressBack(): Boolean {
        val svc = shellService ?: return false
        return runCatching { svc.pressBack() }.getOrDefault(false)
    }

    fun getForegroundPackage(): String? {
        val svc = shellService ?: return null
        val pkg = runCatching { svc.foregroundPackage }.getOrNull()
        return pkg?.takeIf { it.isNotBlank() }
    }
}
