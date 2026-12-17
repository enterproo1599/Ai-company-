package com.example.domain.models

import com.example.data.room.dao.StorageDao
import com.example.data.room.entity.SettingEntity
import com.example.domain.engine.AgentTurnLoop
import com.example.domain.engine.DagScheduler
import com.example.domain.usecases.MeetingEngine
import com.example.domain.usecases.RiskBasedReviewEngine

/**
 * Editable system limits, autonomous execution gates, review thresholds, and spend caps
 * persisted in Room `settings`.
 */
data class CompanyLimitsConfig(
    val concurrentTasks: Int = DagScheduler.DEFAULT_CONCURRENT_TASKS,
    val maxStepsPerTask: Int = AgentTurnLoop.DEFAULT_MAX_STEPS,
    val maxMeetingRounds: Int = MeetingEngine.DEFAULT_MAX_MEETING_ROUNDS,
    val defaultProjectBudgetUsd: Double = DEFAULT_PROJECT_BUDGET_USD,
    val perEmployeeBudgetUsd: Double = AgentTurnLoop.DEFAULT_PER_EMPLOYEE_CAP_USD,
    val perTaskBudgetUsd: Double = AgentTurnLoop.DEFAULT_PER_TASK_CAP_USD,
    val dailySpendCapUsd: Double = AgentTurnLoop.DEFAULT_DAILY_SPEND_CAP_USD,
    val maxReworkCycles: Int = RiskBasedReviewEngine.DEFAULT_REWORK_MAX,
    val autoApprovePlans: Boolean = DEFAULT_AUTO_APPROVE_PLANS,
    val requireFinalSignOff: Boolean = DEFAULT_REQUIRE_FINAL_SIGNOFF,
    val reviewPassAvgThreshold: Double = RiskBasedReviewEngine.DEFAULT_PASS_AVG_THRESHOLD,
    val reviewPassMinScore: Int = RiskBasedReviewEngine.DEFAULT_PASS_MIN_SCORE,
    val companyPaused: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val budgetCapsEnabled: Boolean = DEFAULT_BUDGET_CAPS_ENABLED
) {
    companion object {
        const val KEY_PROJECT_BUDGET_USD = "limit_project_budget_usd"
        const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        const val KEY_AUTO_APPROVE_PLANS = "auto_approve_plans"
        const val KEY_REQUIRE_FINAL_SIGNOFF = "require_final_signoff"
        const val KEY_BUDGET_CAPS_ENABLED = "budget_caps_enabled"
        const val DEFAULT_PROJECT_BUDGET_USD = 15.00
        const val DEFAULT_AUTO_APPROVE_PLANS = true
        const val DEFAULT_REQUIRE_FINAL_SIGNOFF = false
        const val DEFAULT_BUDGET_CAPS_ENABLED = true

        suspend fun load(storageDao: StorageDao): CompanyLimitsConfig {
            val autoApproveRaw = storageDao.getSetting(KEY_AUTO_APPROVE_PLANS)
            return CompanyLimitsConfig(
                concurrentTasks = storageDao.getSetting(DagScheduler.KEY_CONCURRENT_TASKS)
                    ?.toIntOrNull()?.coerceIn(1, 12) ?: DagScheduler.DEFAULT_CONCURRENT_TASKS,
                maxStepsPerTask = storageDao.getSetting(AgentTurnLoop.KEY_MAX_STEPS_PER_TASK)
                    ?.toIntOrNull()?.coerceIn(1, 60) ?: AgentTurnLoop.DEFAULT_MAX_STEPS,
                maxMeetingRounds = storageDao.getSetting(MeetingEngine.KEY_MAX_MEETING_ROUNDS)
                    ?.toIntOrNull()?.coerceIn(1, 10) ?: MeetingEngine.DEFAULT_MAX_MEETING_ROUNDS,
                defaultProjectBudgetUsd = storageDao.getSetting(KEY_PROJECT_BUDGET_USD)
                    ?.toDoubleOrNull()?.coerceAtLeast(0.05) ?: DEFAULT_PROJECT_BUDGET_USD,
                perEmployeeBudgetUsd = storageDao.getSetting(AgentTurnLoop.KEY_PER_EMPLOYEE_CAP_USD)
                    ?.toDoubleOrNull()?.coerceAtLeast(0.01) ?: AgentTurnLoop.DEFAULT_PER_EMPLOYEE_CAP_USD,
                perTaskBudgetUsd = storageDao.getSetting(AgentTurnLoop.KEY_PER_TASK_CAP_USD)
                    ?.toDoubleOrNull()?.coerceAtLeast(0.01) ?: AgentTurnLoop.DEFAULT_PER_TASK_CAP_USD,
                dailySpendCapUsd = storageDao.getSetting(AgentTurnLoop.KEY_DAILY_SPEND_CAP_USD)
                    ?.toDoubleOrNull()?.coerceAtLeast(0.05) ?: AgentTurnLoop.DEFAULT_DAILY_SPEND_CAP_USD,
                maxReworkCycles = storageDao.getSetting(RiskBasedReviewEngine.KEY_REWORK_MAX)
                    ?.toIntOrNull()?.coerceIn(1, 5) ?: RiskBasedReviewEngine.DEFAULT_REWORK_MAX,
                autoApprovePlans = autoApproveRaw?.let { it == "true" } ?: DEFAULT_AUTO_APPROVE_PLANS,
                requireFinalSignOff = storageDao.getSetting(KEY_REQUIRE_FINAL_SIGNOFF) == "true",
                reviewPassAvgThreshold = storageDao.getSetting(RiskBasedReviewEngine.KEY_REVIEW_PASS_AVG)
                    ?.toDoubleOrNull()?.coerceIn(5.0, 9.5) ?: RiskBasedReviewEngine.DEFAULT_PASS_AVG_THRESHOLD,
                reviewPassMinScore = storageDao.getSetting(RiskBasedReviewEngine.KEY_REVIEW_PASS_MIN)
                    ?.toIntOrNull()?.coerceIn(3, 9) ?: RiskBasedReviewEngine.DEFAULT_PASS_MIN_SCORE,
                companyPaused = storageDao.getSetting(AgentTurnLoop.KEY_COMPANY_PAUSED) == "true",
                biometricLockEnabled = storageDao.getSetting(KEY_BIOMETRIC_LOCK) == "true",
                budgetCapsEnabled = storageDao.getSetting(KEY_BUDGET_CAPS_ENABLED) != "false"
            )
        }

        suspend fun saveLimits(storageDao: StorageDao, config: CompanyLimitsConfig) {
            storageDao.putSetting(
                SettingEntity(KEY_BUDGET_CAPS_ENABLED, config.budgetCapsEnabled.toString())
            )
            storageDao.putSetting(
                SettingEntity(DagScheduler.KEY_CONCURRENT_TASKS, config.concurrentTasks.coerceIn(1, 12).toString())
            )
            storageDao.putSetting(
                SettingEntity(AgentTurnLoop.KEY_MAX_STEPS_PER_TASK, config.maxStepsPerTask.coerceIn(1, 60).toString())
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
                SettingEntity(AgentTurnLoop.KEY_PER_TASK_CAP_USD, config.perTaskBudgetUsd.coerceAtLeast(0.01).toString())
            )
            storageDao.putSetting(
                SettingEntity(AgentTurnLoop.KEY_DAILY_SPEND_CAP_USD, config.dailySpendCapUsd.coerceAtLeast(0.05).toString())
            )
            storageDao.putSetting(
                SettingEntity(RiskBasedReviewEngine.KEY_REWORK_MAX, config.maxReworkCycles.coerceIn(1, 5).toString())
            )
            storageDao.putSetting(
                SettingEntity(KEY_AUTO_APPROVE_PLANS, config.autoApprovePlans.toString())
            )
            storageDao.putSetting(
                SettingEntity(KEY_REQUIRE_FINAL_SIGNOFF, config.requireFinalSignOff.toString())
            )
            storageDao.putSetting(
                SettingEntity(RiskBasedReviewEngine.KEY_REVIEW_PASS_AVG, config.reviewPassAvgThreshold.coerceIn(5.0, 9.5).toString())
            )
            storageDao.putSetting(
                SettingEntity(RiskBasedReviewEngine.KEY_REVIEW_PASS_MIN, config.reviewPassMinScore.coerceIn(3, 9).toString())
            )
        }
    }
}
