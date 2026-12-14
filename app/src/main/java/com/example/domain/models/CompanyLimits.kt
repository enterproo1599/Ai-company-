package com.example.domain.models

import com.example.data.room.dao.StorageDao
import com.example.data.room.entity.SettingEntity
import com.example.domain.engine.AgentTurnLoop
import com.example.domain.engine.DagScheduler
import com.example.domain.usecases.MeetingEngine
import com.example.domain.usecases.RiskBasedReviewEngine

/**
 * Editable system limits & guardrails persisted in Room `settings`.
 */
data class CompanyLimitsConfig(
    val concurrentTasks: Int = DagScheduler.DEFAULT_CONCURRENT_TASKS,
    val maxStepsPerTask: Int = AgentTurnLoop.DEFAULT_MAX_STEPS,
    val maxMeetingRounds: Int = MeetingEngine.DEFAULT_MAX_MEETING_ROUNDS,
    val defaultProjectBudgetUsd: Double = DEFAULT_PROJECT_BUDGET_USD,
    val perEmployeeBudgetUsd: Double = AgentTurnLoop.DEFAULT_PER_EMPLOYEE_CAP_USD,
    val maxReworkCycles: Int = RiskBasedReviewEngine.DEFAULT_REWORK_MAX,
    val companyPaused: Boolean = false,
    val biometricLockEnabled: Boolean = false
) {
    companion object {
        const val KEY_PROJECT_BUDGET_USD = "limit_project_budget_usd"
        const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        const val DEFAULT_PROJECT_BUDGET_USD = 2.00

        suspend fun load(storageDao: StorageDao): CompanyLimitsConfig {
            return CompanyLimitsConfig(
                concurrentTasks = storageDao.getSetting(DagScheduler.KEY_CONCURRENT_TASKS)
                    ?.toIntOrNull()?.coerceIn(1, 8) ?: DagScheduler.DEFAULT_CONCURRENT_TASKS,
                maxStepsPerTask = storageDao.getSetting(AgentTurnLoop.KEY_MAX_STEPS_PER_TASK)
                    ?.toIntOrNull()?.coerceIn(1, 50) ?: AgentTurnLoop.DEFAULT_MAX_STEPS,
                maxMeetingRounds = storageDao.getSetting(MeetingEngine.KEY_MAX_MEETING_ROUNDS)
                    ?.toIntOrNull()?.coerceIn(1, 10) ?: MeetingEngine.DEFAULT_MAX_MEETING_ROUNDS,
                defaultProjectBudgetUsd = storageDao.getSetting(KEY_PROJECT_BUDGET_USD)
                    ?.toDoubleOrNull()?.coerceAtLeast(0.05) ?: DEFAULT_PROJECT_BUDGET_USD,
                perEmployeeBudgetUsd = storageDao.getSetting(AgentTurnLoop.KEY_PER_EMPLOYEE_CAP_USD)
                    ?.toDoubleOrNull()?.coerceAtLeast(0.01) ?: AgentTurnLoop.DEFAULT_PER_EMPLOYEE_CAP_USD,
                maxReworkCycles = storageDao.getSetting(RiskBasedReviewEngine.KEY_REWORK_MAX)
                    ?.toIntOrNull()?.coerceIn(1, 5) ?: RiskBasedReviewEngine.DEFAULT_REWORK_MAX,
                companyPaused = storageDao.getSetting(AgentTurnLoop.KEY_COMPANY_PAUSED) == "true",
                biometricLockEnabled = storageDao.getSetting(KEY_BIOMETRIC_LOCK) == "true"
            )
        }

        suspend fun saveLimits(storageDao: StorageDao, config: CompanyLimitsConfig) {
            storageDao.putSetting(
                SettingEntity(DagScheduler.KEY_CONCURRENT_TASKS, config.concurrentTasks.coerceIn(1, 8).toString())
            )
            storageDao.putSetting(
                SettingEntity(AgentTurnLoop.KEY_MAX_STEPS_PER_TASK, config.maxStepsPerTask.coerceIn(1, 50).toString())
            )
            storageDao.putSetting(
                SettingEntity(MeetingEngine.KEY_MAX_MEETING_ROUNDS, config.maxMeetingRounds.coerceIn(1, 10).toString())
            )
            storageDao.putSetting(
                SettingEntity(KEY_PROJECT_BUDGET_USD, config.defaultProjectBudgetUsd.coerceAtLeast(0.05).toString())
            )
            storageDao.putSetting(
                SettingEntity(AgentTurnLoop.KEY_PER_EMPLOYEE_CAP_USD, config.perEmployeeBudgetUsd.coerceAtLeast(0.01).toString())
            )
            storageDao.putSetting(
                SettingEntity(RiskBasedReviewEngine.KEY_REWORK_MAX, config.maxReworkCycles.coerceIn(1, 5).toString())
            )
        }
    }
}
