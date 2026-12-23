package com.themisauto.app.engine

import com.themisauto.app.tasks.AffinityAndHeartTask
import com.themisauto.app.tasks.AnomalyStageTask
import com.themisauto.app.tasks.BaseAndAnalysisTask
import com.themisauto.app.tasks.CardUpgradeTask
import com.themisauto.app.tasks.FieldworkTask
import com.themisauto.app.tasks.MailFriendRewardTask
import com.themisauto.app.tasks.StudyStageTask
import com.themisauto.app.tasks.YimengTask

object TaskRegistry {

    /**
     * 严格保持「先外勤 -> 再异常 -> 最后领每日/每周任务奖励」的执行顺序。
     */
    val allTasks: List<DailyTask> = listOf(
        AffinityAndHeartTask(),
        YimengTask(),
        CardUpgradeTask(),
        BaseAndAnalysisTask(),
        StudyStageTask(),
        FieldworkTask(),
        AnomalyStageTask(),
        MailFriendRewardTask()
    )

    private val enabledTaskIds = allTasks
        .filter { it.defaultEnabled }
        .map { it.id }
        .toMutableSet()

    fun isEnabled(taskId: String): Boolean = enabledTaskIds.contains(taskId)

    fun setEnabled(taskId: String, enabled: Boolean) {
        if (enabled) {
            enabledTaskIds.add(taskId)
        } else {
            enabledTaskIds.remove(taskId)
        }
    }

    fun selectedTasks(): List<DailyTask> = allTasks.filter { enabledTaskIds.contains(it.id) }
}
