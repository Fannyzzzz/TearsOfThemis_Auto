package com.themisauto.app.shizuku

import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * 运行在 Shizuku 特权进程（UID 2000 shell）中的远程服务，
 * 通过系统原生 input 命令执行点击与滑动，完全不受国产 ROM 无障碍解绑影响。
 */
@Keep
class ShellUserService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun tap(x: Int, y: Int): Boolean {
        return runShell("input", "tap", x.toString(), y.toString())
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        return runShell(
            "input",
            "swipe",
            x1.toString(),
            y1.toString(),
            x2.toString(),
            y2.toString(),
            durationMs.toString()
        )
    }

    override fun pressBack(): Boolean {
        return runShell("input", "keyevent", "4")
    }

    override fun getForegroundPackage(): String {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'"))
            val reader = BufferedReader(InputStreamReader(proc.inputStream))
            val output = reader.readText()
            proc.waitFor()
            val match = Regex("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/").find(output)
            match?.groupValues?.get(1).orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun runShell(vararg args: String): Boolean {
        return try {
            val proc = Runtime.getRuntime().exec(args)
            proc.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }
}
