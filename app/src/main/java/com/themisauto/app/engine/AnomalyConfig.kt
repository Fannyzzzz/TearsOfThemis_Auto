package com.themisauto.app.engine

import android.content.Context

data class AnomalyMaterialPreset(
    val id: String,
    val displayName: String,
    val stageCode: String,
    val ocrAliases: List<String>
) {
    val label: String get() = "$displayName ($stageCode)"
}

/**
 * 异常关卡道具与复盘次数配置（默认每日 3 次），持久化保存到 SharedPreferences。
 */
object AnomalyConfig {

    const val MAX_TIMES = 3
    private const val PREF_NAME = "themis_anomaly_prefs"

    val presets = listOf(
        AnomalyMaterialPreset("pistol", "手枪模型", "11-22", listOf("手枪模型", "手检模型", "手枪模", "手枪", "枪模型")),
        AnomalyMaterialPreset("badge", "高级律师徽章", "11-22", listOf("高级律师徽章", "高级律师微章", "高级律师", "律师徽章", "律师微章")),
        AnomalyMaterialPreset("tieclip", "领带夹", "05-18", listOf("领带夹", "领带夫", "领带")),
        AnomalyMaterialPreset("cufflink", "蓝宝石袖扣", "11-06", listOf("蓝宝石袖扣", "蓝宝石袖口", "蓝宝石油扣", "蓝宝石", "袖扣")),
        AnomalyMaterialPreset("pen", "钢笔", "03-12", listOf("钢笔", "纲笔")),
        AnomalyMaterialPreset("tablet", "平板电脑", "03-12", listOf("平板电脑", "平板电", "平板"))
    )

    private var selectedPresetId: String = presets.first().id
    private var sweepTimes: Int = 3

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getString("preset_id", presets.first().id) ?: presets.first().id
        selectedPresetId = if (presets.any { it.id == savedId }) savedId else presets.first().id
        sweepTimes = prefs.getInt("sweep_times", 3).coerceIn(1, MAX_TIMES)
    }

    fun currentPreset(): AnomalyMaterialPreset =
        presets.firstOrNull { it.id == selectedPresetId } ?: presets.first()

    fun getTimes(): Int = sweepTimes

    fun cyclePreset(context: Context): AnomalyMaterialPreset {
        val idx = presets.indexOfFirst { it.id == selectedPresetId }.coerceAtLeast(0)
        val next = presets[(idx + 1) % presets.size]
        selectedPresetId = next.id
        save(context)
        return next
    }

    fun incrementTimes(context: Context): Boolean {
        if (sweepTimes >= MAX_TIMES) return false
        sweepTimes++
        save(context)
        return true
    }

    fun decrementTimes(context: Context): Boolean {
        if (sweepTimes <= 1) return false
        sweepTimes--
        save(context)
        return true
    }

    private fun save(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString("preset_id", selectedPresetId)
            .putInt("sweep_times", sweepTimes)
            .apply()
    }
}
