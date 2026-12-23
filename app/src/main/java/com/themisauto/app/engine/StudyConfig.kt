package com.themisauto.app.engine

import android.content.Context

/**
 * 进修副本自定义每日复盘次数配置（每个副本每日上限 2 次），持久化保存到 SharedPreferences。
 */
object StudyConfig {

    const val MAX_PER_STAGE = 2
    private const val PREF_NAME = "themis_study_prefs"

    val stages = listOf("会展顾问", "业务考核")

    private val counts = linkedMapOf(
        "会展顾问" to 2,
        "业务考核" to 1
    )

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        for (s in stages) {
            val defaultVal = if (s == "会展顾问") 2 else 1
            counts[s] = prefs.getInt(s, defaultVal).coerceIn(0, MAX_PER_STAGE)
        }
    }

    fun getCount(stage: String): Int = counts[stage] ?: 0

    fun increment(context: Context, stage: String): Boolean {
        val cur = getCount(stage)
        if (cur >= MAX_PER_STAGE) return false
        counts[stage] = cur + 1
        save(context)
        return true
    }

    fun decrement(context: Context, stage: String): Boolean {
        val cur = getCount(stage)
        if (cur <= 0) return false
        counts[stage] = cur - 1
        save(context)
        return true
    }

    private fun save(context: Context) {
        val editor = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
        for (s in stages) {
            editor.putInt(s, getCount(s))
        }
        editor.apply()
    }
}
