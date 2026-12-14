package com.example.domain.engine

import com.example.data.room.AppDatabase
import com.example.data.room.entity.AuditLogEntity
import com.example.data.room.entity.ProjectEntity
import com.example.data.room.entity.TaskDependencyEntity
import com.example.data.room.entity.TaskEntity
import com.example.domain.models.ProjectStatus
import com.example.domain.models.TaskStatus
import com.example.domain.statemachine.ProjectStateMachine
import com.example.domain.statemachine.TaskStateMachine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class SchedulerRunSummary(
    val projectId: String,
    val finalProjectStatus: ProjectStatus,
    val recoveredOrphanedTasks: Int,
    val inReviewCount: Int,
    val doneCount: Int,
    val blockedCount: Int,
    val pendingBacklogCount: Int
)

/**
 * Persisted, resumable DAG scheduler respecting configurable max concurrent tasks (default 3),
 * dependency readiness (all predecessors Done), pause/stop flags, and process-death recovery.
 */
class DagScheduler(
    private val database: AppDatabase,
    private val agentTurnLoop: AgentTurnLoop,
    private val escalationManager: EscalationManager,
    private val taskReviewHook: TaskReviewHook = NoOpTaskReviewHook(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    companion object {
        const val KEY_CONCURRENT_TASKS = "limit_concurrent_tasks"
        const val DEFAULT_CONCURRENT_TASKS = 3
    }

    private val backgroundScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val projectJobs = mutableMapOf<String, Job>()
    private val jobMutex = Mutex()

    fun launchProjectExecution(projectId: String): Job {
        val job = backgroundScope.launch {
            runProjectUntilSettled(projectId)
        }
        backgroundScope.launch {
            jobMutex.withLock {
                projectJobs[projectId]?.cancel()
                projectJobs[projectId] = job
            }
        }
        return job
    }

    suspend fun cancelProjectExecutionJob(projectId: String) {
        jobMutex.withLock {
            projectJobs.remove(projectId)?.cancel()
        }
    }

    suspend fun runProjectUntilSettled(projectId: String): SchedulerRunSummary {
        val initialProject = database.projectDao().getProject(projectId)
            ?: throw IllegalArgumentException("Project '$projectId' not found")
        require(initialProject.planLocked) { "Cannot execute unlocked plan for '$projectId'" }

        val maxConcurrent = database.storageDao().getSetting(KEY_CONCURRENT_TASKS)
            ?.toIntOrNull()?.coerceIn(1, 8) ?: DEFAULT_CONCURRENT_TASKS
        val semaphore = Semaphore(maxConcurrent)
        val wakeSignal = Channel<Unit>(Channel.CONFLATED)

        val runningTaskIds = mutableSetOf<String>()
        val runningMutex = Mutex()
        var recoveredCount = 0

        // Recover any orphaned InProgress tasks left behind by process death
        val startupTasks = database.projectDao().getTasksForProject(projectId)
        val orphaned = startupTasks.filter { it.status == TaskStatus.InProgress }
        if (orphaned.isNotEmpty() && !isPausedOrStopped(projectId)) {
            recoveredCount = orphaned.size
            database.storageDao().insertAuditLog(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    actor = "scheduler",
                    action = "SCHEDULER_RECOVERED",
                    detail = "Recovered $recoveredCount interrupted InProgress task(s) for ${initialProject.title}",
                    createdAt = System.currentTimeMillis()
                )
            )
        }

        supervisorScope {
            while (true) {
                val proj = database.projectDao().getProject(projectId) ?: break
                if (proj.status != ProjectStatus.EXECUTING || isPausedOrStopped(projectId)) {
                    // Wait for active workers to finish or exit if none running
                    val activeCount = runningMutex.withLock { runningTaskIds.size }
                    if (activeCount == 0) break
                    wakeSignal.receive()
                    continue
                }

                val allTasks = database.projectDao().getTasksForProject(projectId)
                val deps = database.projectDao().getDependenciesForProject(projectId)
                val depsByTask = deps.groupBy { it.taskId }
                val taskStatusById = allTasks.associate { it.id to it.status }

                // 1. Orphaned InProgress tasks first (resumed from process death)
                val resumeQueue = runningMutex.withLock {
                    allTasks.filter { it.status == TaskStatus.InProgress && it.id !in runningTaskIds }
                }

                // 2. Runnable Backlog (all dependencies Done) and Rework (reworkCount < MAX) tasks
                val readyQueue = runningMutex.withLock {
                    allTasks.filter { task ->
                        task.id !in runningTaskIds && isTaskRunnable(task, depsByTask, taskStatusById)
                    }
                }

                var launchedAny = false
                for (task in resumeQueue + readyQueue) {
                    if (!semaphore.tryAcquire()) break
                    if (isPausedOrStopped(projectId)) {
                        semaphore.release()
                        break
                    }

                    val taskToRun = if (task.status == TaskStatus.InProgress) {
                        task
                    } else {
                        val nextState = TaskStateMachine.requireTransition(
                            from = task.status,
                            to = TaskStatus.InProgress,
                            reworkCount = task.reworkCount
                        )
                        val updated = task.copy(
                            status = nextState,
                            blockedReason = null,
                            updatedAt = System.currentTimeMillis()
                        )
                        database.projectDao().upsertTask(updated)
                        updated
                    }

                    runningMutex.withLock { runningTaskIds.add(taskToRun.id) }
                    launchedAny = true

                    launch(ioDispatcher) {
                        try {
                            executeSingleTask(proj, taskToRun)
                        } finally {
                            runningMutex.withLock { runningTaskIds.remove(taskToRun.id) }
                            semaphore.release()
                            wakeSignal.trySend(Unit)
                        }
                    }
                }

                val activeCount = runningMutex.withLock { runningTaskIds.size }
                if (activeCount == 0 && !launchedAny) {
                    // No active workers and nothing runnable right now -> settled
                    break
                }

                // Wait for at least one worker completion before re-evaluating DAG
                wakeSignal.receive()
            }
        }

        val finalProj = database.projectDao().getProject(projectId) ?: initialProject
        val finalTasks = database.projectDao().getTasksForProject(projectId)
        return SchedulerRunSummary(
            projectId = projectId,
            finalProjectStatus = finalProj.status,
            recoveredOrphanedTasks = recoveredCount,
            inReviewCount = finalTasks.count { it.status == TaskStatus.InReview },
            doneCount = finalTasks.count { it.status == TaskStatus.Done },
            blockedCount = finalTasks.count { it.status == TaskStatus.Blocked },
            pendingBacklogCount = finalTasks.count { it.status == TaskStatus.Backlog }
        )
    }

    private suspend fun executeSingleTask(project: ProjectEntity, task: TaskEntity) {
        try {
            when (val outcome = agentTurnLoop.executeTask(project, task)) {
                is TurnOutcome.Success -> {
                    val latest = database.projectDao().getTask(task.id) ?: task
                    if (latest.status == TaskStatus.InProgress) {
                        val nextState = TaskStateMachine.requireTransition(TaskStatus.InProgress, TaskStatus.InReview)
                        database.projectDao().upsertTask(
                            latest.copy(
                                status = nextState,
                                resultJson = outcome.resultJson,
                                toolTraceJson = outcome.toolTraceJson,
                                blockedReason = null,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        taskReviewHook.onTaskEnteredReview(project.id, task.id)
                    }
                }
                is TurnOutcome.Failed -> {
                    val latest = database.projectDao().getTask(task.id) ?: task
                    if (latest.status == TaskStatus.InProgress || latest.status == TaskStatus.Rework) {
                        escalationManager.escalateBlockedTask(project.id, latest, outcome.reason)
                    }
                }
                is TurnOutcome.Paused -> {
                    if (outcome.forBudget) {
                        val latestProj = database.projectDao().getProject(project.id) ?: project
                        if (latestProj.status == ProjectStatus.EXECUTING) {
                            escalationManager.requestBudgetApprovalAndPause(latestProj, outcome.reason)
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            val latest = database.projectDao().getTask(task.id) ?: task
            if (latest.status == TaskStatus.InProgress || latest.status == TaskStatus.Rework) {
                escalationManager.escalateBlockedTask(
                    project.id,
                    latest,
                    ex.message ?: "Unexpected execution failure"
                )
            }
        }
    }

    private fun isTaskRunnable(
        task: TaskEntity,
        depsByTask: Map<String, List<TaskDependencyEntity>>,
        statusById: Map<String, TaskStatus>
    ): Boolean = when (task.status) {
        TaskStatus.Backlog -> {
            val preds = depsByTask[task.id].orEmpty()
            preds.all { dep -> statusById[dep.dependsOnTaskId] == TaskStatus.Done }
        }
        TaskStatus.Rework -> task.reworkCount < TaskStateMachine.MAX_REWORK_COUNT
        else -> false
    }

    private suspend fun isPausedOrStopped(projectId: String): Boolean {
        val companyPaused = database.storageDao().getSetting(AgentTurnLoop.KEY_COMPANY_PAUSED) == "true"
        if (companyPaused) return true
        val projPaused = database.storageDao().getSetting("${AgentTurnLoop.KEY_PROJECT_PAUSED_PREFIX}$projectId") == "true"
        if (projPaused) return true
        val status = database.projectDao().getProject(projectId)?.status ?: return true
        return status != ProjectStatus.EXECUTING
    }

    suspend fun pauseProject(projectId: String) {
        val proj = database.projectDao().getProject(projectId) ?: return
        if (proj.status == ProjectStatus.EXECUTING) {
            val next = ProjectStateMachine.requireTransition(proj.status, ProjectStatus.PAUSED)
            database.projectDao().upsertProject(proj.copy(status = next))
            database.storageDao().insertAuditLog(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    actor = "chairman",
                    action = "PROJECT_PAUSED",
                    detail = "Paused execution of ${proj.title}",
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun resumeProject(projectId: String) {
        val proj = database.projectDao().getProject(projectId) ?: return
        if (proj.status == ProjectStatus.PAUSED) {
            val next = ProjectStateMachine.requireTransition(proj.status, ProjectStatus.EXECUTING)
            database.projectDao().upsertProject(proj.copy(status = next))
            database.storageDao().insertAuditLog(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    actor = "chairman",
                    action = "PROJECT_RESUMED",
                    detail = "Resumed execution of ${proj.title}",
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun stopProject(projectId: String) {
        val proj = database.projectDao().getProject(projectId) ?: return
        if (!ProjectStateMachine.isTerminal(proj.status)) {
            val next = ProjectStateMachine.requireTransition(proj.status, ProjectStatus.STOPPED)
            database.projectDao().upsertProject(proj.copy(status = next))
            cancelProjectExecutionJob(projectId)
            database.storageDao().insertAuditLog(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    actor = "chairman",
                    action = "PROJECT_STOPPED",
                    detail = "Stopped project ${proj.title}",
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }
}
