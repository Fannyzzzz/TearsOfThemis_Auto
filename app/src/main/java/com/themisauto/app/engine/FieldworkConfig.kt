package com.themisauto.app.engine

import android.content.Context

/**
 * 外勤各区域自定义打满次数配置（单区最多 3 次，4 个区总计最多 5 次）
 * 以及 BOSS 属性颜色 -> 编组自定义映射（默认 蓝=编组1、红=编组2、绿=编组3）。
 */
object FieldworkConfig {

    const val MAX_PER_DISTRICT = 3
    const val MAX_TOTAL = 5
    private const val PREF_NAME = "themis_fieldwork_prefs"

    val districts = listOf("滨河区", "锦兰区", "长滩区", "嘉南区")
    val availableTeams = listOf("编组1", "编组2", "编组3", "编组4", "编组5")

    private val counts = linkedMapOf(
        "滨河区" to 0,
        "锦兰区" to 0,
        "长滩区" to 3,
        "嘉南区" to 2
    )

    private val colorTeams = mutableMapOf(
        AttributeColor.BLUE to "编组1",
        AttributeColor.RED to "编组2",
        AttributeColor.GREEN to "编组3"
    )

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        var sum = 0
        for (d in districts) {
            val defaultVal = when (d) {
                "长滩区" -> 3
                "嘉南区" -> 2
                else -> 0
            }
            val raw = prefs.getInt(d, defaultVal).coerceIn(0, MAX_PER_DISTRICT)
            val clamped = raw.coerceAtMost(MAX_TOTAL - sum)
            counts[d] = clamped
            sum += clamped
        }

        colorTeams[AttributeColor.BLUE] = prefs.getString("team_blue", "编组1") ?: "编组1"
        colorTeams[AttributeColor.RED] = prefs.getString("team_red", "编组2") ?: "编组2"
        colorTeams[AttributeColor.GREEN] = prefs.getString("team_green", "编组3") ?: "编组3"
    }

    fun getCount(district: String): Int = counts[district] ?: 0

    fun totalCount(): Int = counts.values.sum()

    fun increment(context: Context, district: String): Boolean {
        val cur = getCount(district)
        if (cur >= MAX_PER_DISTRICT || totalCount() >= MAX_TOTAL) return false
        counts[district] = cur + 1
        save(context)
        return true
    }

    fun decrement(context: Context, district: String): Boolean {
        val cur = getCount(district)
        if (cur <= 0) return false
        counts[district] = cur - 1
        save(context)
        return true
    }

    fun getTeamForColor(color: AttributeColor): String? = colorTeams[color]

    /** 返回 1..5 对应第几个编组槽位（兼容已改自定义编组名的玩家按位置选择）。 */
    fun getTeamIndexForColor(color: AttributeColor): Int? {
        val name = colorTeams[color] ?: return null
        val idx = availableTeams.indexOf(name)
        return if (idx >= 0) idx + 1 else null
    }

    fun cycleTeamForColor(context: Context, color: AttributeColor): String {
        val current = colorTeams[color] ?: "编组1"
        val idx = availableTeams.indexOf(current).coerceAtLeast(0)
        val next = availableTeams[(idx + 1) % availableTeams.size]
        colorTeams[color] = next
        save(context)
        return next
    }

    fun activePlan(): List<Pair<String, Int>> {
        return districts.mapNotNull { d ->
            val c = getCount(d)
            if (c > 0) d to c else null
        }
    }

    private fun save(context: Context) {
        val editor = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
        for (d in districts) {
            editor.putInt(d, getCount(d))
        }
        editor.putString("team_blue", colorTeams[AttributeColor.BLUE] ?: "编组1")
        editor.putString("team_red", colorTeams[AttributeColor.RED] ?: "编组2")
        editor.putString("team_green", colorTeams[AttributeColor.GREEN] ?: "编组3")
        editor.apply()
    }
}
