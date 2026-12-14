package com.example.domain.usecases

import androidx.room.withTransaction
import com.example.data.room.AppDatabase
import com.example.data.room.entity.ApprovalEntity
import com.example.data.room.entity.AttachmentEntity
import com.example.data.room.entity.AuditLogEntity
import com.example.data.room.entity.ChangeRequestEntity
import com.example.data.room.entity.DepartmentEntity
import com.example.data.room.entity.EmployeeEntity
import com.example.data.room.entity.EmployeeMemoryEntity
import com.example.data.room.entity.FileRecordEntity
import com.example.data.room.entity.KnowledgeChunkEntity
import com.example.data.room.entity.KnowledgeDocEntity
import com.example.data.room.entity.MeetingEntity
import com.example.data.room.entity.MessageEntity
import com.example.data.room.entity.ModelInfoEntity
import com.example.data.room.entity.ProjectEntity
import com.example.data.room.entity.ProviderEntity
import com.example.data.room.entity.ReviewEntity
import com.example.data.room.entity.SettingEntity
import com.example.data.room.entity.TaskDependencyEntity
import com.example.data.room.entity.TaskEntity
import com.example.data.room.entity.UsageRecordEntity
import com.example.data.room.entity.VoteEntity
import com.example.data.tools.WorkspaceManager
import com.example.domain.models.ApprovalKind
import com.example.domain.models.ApprovalStatus
import com.example.domain.models.EmployeeStatus
import com.example.domain.models.MeetingType
import com.example.domain.models.MessageScope
import com.example.domain.models.ProjectStatus
import com.example.domain.models.ProviderType
import com.example.domain.models.ReviewTier
import com.example.domain.models.RiskLevel
import com.example.domain.models.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class PortabilityExportSummary(
    val projectsCount: Int,
    val employeesCount: Int,
    val workspaceFilesCount: Int,
    val excludedSecretSettingsCount: Int
)

data class PortabilityImportSummary(
    val projectsRestored: Int,
    val employeesRestored: Int,
    val workspaceFilesRestored: Int
)

@Serializable
private data class CompanyBackupPayload(
    val schemaVersion: Int = 2,
    val exportedAt: Long,
    val note: String = "API keys and secrets are intentionally excluded for security.",
    val providers: List<BackupProviderDto> = emptyList(),
    val models: List<BackupModelDto> = emptyList(),
    val departments: List<BackupDepartmentDto> = emptyList(),
    val employees: List<BackupEmployeeDto> = emptyList(),
    val employeeMemories: List<BackupEmployeeMemoryDto> = emptyList(),
    val projects: List<BackupProjectDto> = emptyList(),
    val tasks: List<BackupTaskDto> = emptyList(),
    val dependencies: List<BackupTaskDepDto> = emptyList(),
    val approvals: List<BackupApprovalDto> = emptyList(),
    val changeRequests: List<BackupChangeRequestDto> = emptyList(),
    val meetings: List<BackupMeetingDto> = emptyList(),
    val votes: List<BackupVoteDto> = emptyList(),
    val messages: List<BackupMessageDto> = emptyList(),
    val reviews: List<BackupReviewDto> = emptyList(),
    val knowledgeDocs: List<BackupKnowledgeDocDto> = emptyList(),
    val knowledgeChunks: List<BackupKnowledgeChunkDto> = emptyList(),
    val fileRecords: List<BackupFileRecordDto> = emptyList(),
    val attachments: List<BackupAttachmentDto> = emptyList(),
    val usageRecords: List<BackupUsageRecordDto> = emptyList(),
    val auditLogs: List<BackupAuditLogDto> = emptyList(),
    val settings: List<BackupSettingDto> = emptyList()
)

@Serializable
private data class BackupProviderDto(
    val id: String,
    val type: ProviderType,
    val name: String,
    val baseUrl: String,
    val enabled: Boolean,
    val createdAt: Long
)

@Serializable
private data class BackupModelDto(
    val id: String,
    val providerId: String,
    val modelId: String,
    val capabilitiesJson: String,
    val inputPricePer1M: Double,
    val outputPricePer1M: Double
)

@Serializable
private data class BackupDepartmentDto(
    val id: String,
    val name: String,
    val nameAr: String,
    val charter: String,
    val kpis: String,
    val headEmployeeId: String? = null
)

@Serializable
private data class BackupEmployeeDto(
    val id: String,
    val departmentId: String,
    val managerId: String? = null,
    val name: String,
    val nameAr: String,
    val avatarSeed: String,
    val title: String,
    val titleAr: String,
    val bio: String,
    val experienceYears: Int,
    val expertiseJson: String,
    val personality: String,
    val commStyle: String,
    val authority: String,
    val allowedToolsJson: String,
    val providerId: String? = null,
    val modelId: String? = null,
    val fallbackProviderId: String? = null,
    val fallbackModelId: String? = null,
    val temperature: Double = 0.4,
    val rolePrompt: String,
    val status: EmployeeStatus
)

@Serializable
private data class BackupEmployeeMemoryDto(
    val id: Long = 0L,
    val employeeId: String,
    val kind: String,
    val content: String,
    val createdAt: Long
)

@Serializable
private data class BackupProjectDto(
    val id: String,
    val title: String,
    val request: String,
    val status: ProjectStatus,
    val language: String,
    val briefJson: String? = null,
    val planJson: String? = null,
    val planLocked: Boolean = false,
    val budgetCapUsd: Double = 2.00,
    val spentUsd: Double = 0.0,
    val createdAt: Long
)

@Serializable
private data class BackupTaskDto(
    val id: String,
    val projectId: String,
    val title: String,
    val description: String,
    val ownerId: String? = null,
    val reviewerId: String? = null,
    val riskLevel: RiskLevel,
    val acceptanceCriteria: String,
    val status: TaskStatus,
    val reworkCount: Int = 0,
    val resultJson: String? = null,
    val toolTraceJson: String? = null,
    val blockedReason: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
private data class BackupTaskDepDto(val taskId: String, val dependsOnTaskId: String)

@Serializable
private data class BackupApprovalDto(
    val id: String,
    val projectId: String,
    val kind: ApprovalKind,
    val refId: String,
    val status: ApprovalStatus,
    val requestedAt: Long,
    val decidedAt: Long? = null,
    val note: String? = null
)

@Serializable
private data class BackupChangeRequestDto(
    val id: String,
    val projectId: String,
    val description: String,
    val impactJson: String,
    val status: ApprovalStatus,
    val createdAt: Long
)

@Serializable
private data class BackupMeetingDto(
    val id: String,
    val projectId: String,
    val type: MeetingType,
    val agenda: String,
    val participantsJson: String,
    val status: String,
    val summaryCompaction: String? = null,
    val minutesJson: String? = null,
    val createdAt: Long
)

@Serializable
private data class BackupVoteDto(
    val id: String,
    val meetingId: String,
    val round: Int,
    val employeeId: String,
    val option: String,
    val rationale: String
)

@Serializable
private data class BackupMessageDto(
    val id: String,
    val scope: MessageScope,
    val scopeId: String,
    val authorId: String,
    val content: String,
    val toolCallsJson: String? = null,
    val createdAt: Long
)

@Serializable
private data class BackupReviewDto(
    val id: String,
    val taskId: String,
    val tier: ReviewTier,
    val reviewerId: String? = null,
    val accuracy: Int,
    val completeness: Int,
    val usability: Int,
    val professionalism: Int,
    val average: Double,
    val verdict: String,
    val fixesJson: String,
    val createdAt: Long
)

@Serializable
private data class BackupKnowledgeDocDto(
    val id: String,
    val title: String,
    val path: String,
    val createdAt: Long
)

@Serializable
private data class BackupKnowledgeChunkDto(
    val docId: String,
    val chunkIndex: Int,
    val text: String
)

@Serializable
private data class BackupFileRecordDto(
    val id: String,
    val projectId: String,
    val taskId: String? = null,
    val path: String,
    val mime: String,
    val version: Int,
    val createdBy: String,
    val createdAt: Long
)

@Serializable
private data class BackupAttachmentDto(
    val id: String,
    val projectId: String,
    val uri: String,
    val mime: String,
    val sizeBytes: Long,
    val createdAt: Long
)

@Serializable
private data class BackupUsageRecordDto(
    val id: String,
    val employeeId: String? = null,
    val projectId: String? = null,
    val providerId: String? = null,
    val model: String,
    val inTokens: Int,
    val outTokens: Int,
    val costUsd: Double,
    val createdAt: Long
)

@Serializable
private data class BackupAuditLogDto(
    val id: String,
    val actor: String,
    val action: String,
    val detail: String,
    val createdAt: Long
)

@Serializable
private data class BackupSettingDto(val key: String, val value: String)

/**
 * Exports and imports complete company state + workspace files in portable ZIP archives,
 * strictly stripping all API keys and KeyVault references for security.
 */
class CompanyPortabilityManager(
    private val database: AppDatabase,
    private val workspaceManager: WorkspaceManager
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    companion object {
        const val BACKUP_JSON_ENTRY = "company_backup.json"
        private const val WORKSPACE_PREFIX = "workspace/"
        private val SECRET_KEY_MARKERS = listOf(
            "api_key", "apikey", "secret", "token", "password", "enc_", "mask_", "key_alias", "search_key"
        )

        fun isSecretSettingKey(key: String): Boolean {
            val lower = key.lowercase()
            return SECRET_KEY_MARKERS.any { lower.contains(it) }
        }
    }

    suspend fun exportToZip(outputStream: OutputStream): Result<PortabilityExportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val providers = database.providerDao().getAllProviders()
            val models = database.providerDao().getAllModels()
            val departments = database.organizationDao().getAllDepartments()
            val employees = database.organizationDao().getAllEmployees()
            val memories = database.organizationDao().getAllMemories()
            val projects = database.projectDao().getAllProjects()
            val tasks = database.projectDao().getAllTasks()
            val deps = database.projectDao().getAllDependencies()
            val approvals = database.projectDao().getAllApprovals()
            val crs = database.projectDao().getAllChangeRequests()
            val meetings = database.collaborationDao().getAllMeetings()
            val votes = database.collaborationDao().getAllVotes()
            val messages = database.collaborationDao().getAllMessages()
            val reviews = database.collaborationDao().getAllReviews()
            val docs = database.storageDao().getAllKnowledgeDocs()
            val chunks = database.storageDao().getAllKnowledgeChunks()
            val fileRecords = database.storageDao().getAllFileRecords()
            val attachments = database.storageDao().getAllAttachments()
            val usage = database.storageDao().getAllUsageRecords()
            val audits = database.storageDao().getAllAuditLogs()
            val allSettings = database.storageDao().getAllSettings()

            val safeSettings = allSettings.filterNot { isSecretSettingKey(it.key) }
            val excludedSecrets = allSettings.size - safeSettings.size

            val payload = CompanyBackupPayload(
                exportedAt = System.currentTimeMillis(),
                providers = providers.map {
                    BackupProviderDto(
                        id = it.id,
                        type = it.type,
                        name = it.name,
                        baseUrl = it.baseUrl,
                        enabled = false, // Requires re-entering API key on target device
                        createdAt = it.createdAt
                    )
                },
                models = models.map {
                    BackupModelDto(it.id, it.providerId, it.modelId, it.capabilitiesJson, it.inputPricePer1M, it.outputPricePer1M)
                },
                departments = departments.map {
                    BackupDepartmentDto(it.id, it.name, it.nameAr, it.charter, it.kpis, it.headEmployeeId)
                },
                employees = employees.map {
                    BackupEmployeeDto(
                        it.id, it.departmentId, it.managerId, it.name, it.nameAr, it.avatarSeed,
                        it.title, it.titleAr, it.bio, it.experienceYears, it.expertiseJson,
                        it.personality, it.commStyle, it.authority, it.allowedToolsJson,
                        it.providerId, it.modelId, it.fallbackProviderId, it.fallbackModelId,
                        it.temperature, it.rolePrompt, it.status
                    )
                },
                employeeMemories = memories.map {
                    BackupEmployeeMemoryDto(it.id, it.employeeId, it.kind, it.content, it.createdAt)
                },
                projects = projects.map {
                    BackupProjectDto(
                        it.id, it.title, it.request, it.status, it.language,
                        it.briefJson, it.planJson, it.planLocked, it.budgetCapUsd, it.spentUsd, it.createdAt
                    )
                },
                tasks = tasks.map {
                    BackupTaskDto(
                        it.id, it.projectId, it.title, it.description, it.ownerId, it.reviewerId,
                        it.riskLevel, it.acceptanceCriteria, it.status, it.reworkCount,
                        it.resultJson, it.toolTraceJson, it.blockedReason, it.createdAt, it.updatedAt
                    )
                },
                dependencies = deps.map { BackupTaskDepDto(it.taskId, it.dependsOnTaskId) },
                approvals = approvals.map {
                    BackupApprovalDto(it.id, it.projectId, it.kind, it.refId, it.status, it.requestedAt, it.decidedAt, it.note)
                },
                changeRequests = crs.map {
                    BackupChangeRequestDto(it.id, it.projectId, it.description, it.impactJson, it.status, it.createdAt)
                },
                meetings = meetings.map {
                    BackupMeetingDto(it.id, it.projectId, it.type, it.agenda, it.participantsJson, it.status, it.summaryCompaction, it.minutesJson, it.createdAt)
                },
                votes = votes.map { BackupVoteDto(it.id, it.meetingId, it.round, it.employeeId, it.option, it.rationale) },
                messages = messages.map {
                    BackupMessageDto(it.id, it.scope, it.scopeId, it.authorId, it.content, it.toolCallsJson, it.createdAt)
                },
                reviews = reviews.map {
                    BackupReviewDto(it.id, it.taskId, it.tier, it.reviewerId, it.accuracy, it.completeness, it.usability, it.professionalism, it.average, it.verdict, it.fixesJson, it.createdAt)
                },
                knowledgeDocs = docs.map { BackupKnowledgeDocDto(it.id, it.title, it.path, it.createdAt) },
                knowledgeChunks = chunks.map { BackupKnowledgeChunkDto(it.docId, it.chunkIndex, it.text) },
                fileRecords = fileRecords.map {
                    BackupFileRecordDto(it.id, it.projectId, it.taskId, it.path, it.mime, it.version, it.createdBy, it.createdAt)
                },
                attachments = attachments.map {
                    BackupAttachmentDto(it.id, it.projectId, it.uri, it.mime, it.sizeBytes, it.createdAt)
                },
                usageRecords = usage.map {
                    BackupUsageRecordDto(it.id, it.employeeId, it.projectId, it.providerId, it.model, it.inTokens, it.outTokens, it.costUsd, it.createdAt)
                },
                auditLogs = audits.map { BackupAuditLogDto(it.id, it.actor, it.action, it.detail, it.createdAt) },
                settings = safeSettings.map { BackupSettingDto(it.key, it.value) }
            )

            val workspaceRoot = workspaceManager.getWorkspaceRootDir().canonicalFile
            var filesCount = 0

            ZipOutputStream(outputStream).use { zos ->
                zos.putNextEntry(ZipEntry(BACKUP_JSON_ENTRY))
                zos.write(json.encodeToString(payload).toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                if (workspaceRoot.exists()) {
                    workspaceRoot.walkTopDown().filter { it.isFile }.forEach { file ->
                        val rel = file.canonicalFile.relativeTo(workspaceRoot).path.replace('\\', '/')
                        zos.putNextEntry(ZipEntry("$WORKSPACE_PREFIX$rel"))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                        filesCount++
                    }
                }
            }

            database.storageDao().insertAuditLog(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    actor = "chairman",
                    action = "PORTABILITY_EXPORTED",
                    detail = "Exported portable ZIP backup (${projects.size} projects, $filesCount workspace files; keys excluded).",
                    createdAt = System.currentTimeMillis()
                )
            )

            PortabilityExportSummary(
                projectsCount = projects.size,
                employeesCount = employees.size,
                workspaceFilesCount = filesCount,
                excludedSecretSettingsCount = excludedSecrets
            )
        }
    }

    suspend fun importFromZip(inputStream: InputStream): Result<PortabilityImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            var backupPayload: CompanyBackupPayload? = null
            val workspaceEntries = mutableListOf<Pair<String, ByteArray>>()

            ZipInputStream(inputStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        require(!name.split('/').contains("..")) {
                            "Invalid path traversal in archive entry '$name'."
                        }
                        val bytes = readEntryBytes(zis)
                        if (name == BACKUP_JSON_ENTRY) {
                            backupPayload = json.decodeFromString<CompanyBackupPayload>(bytes.decodeToString())
                        } else if (name.startsWith(WORKSPACE_PREFIX)) {
                            val rel = name.removePrefix(WORKSPACE_PREFIX)
                            if (rel.isNotBlank()) {
                                workspaceEntries.add(rel to bytes)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val payload = backupPayload
                ?: throw IllegalArgumentException("Invalid backup ZIP: missing $BACKUP_JSON_ENTRY")

            val workspaceRoot = workspaceManager.getWorkspaceRootDir().canonicalFile
            if (workspaceRoot.exists()) {
                workspaceRoot.deleteRecursively()
            }
            workspaceRoot.mkdirs()

            val rootPrefix = workspaceRoot.path + File.separator
            workspaceEntries.forEach { (rel, bytes) ->
                val target = File(workspaceRoot, rel).canonicalFile
                require(target.path.startsWith(rootPrefix)) {
                    "Archive entry '$rel' escapes workspace root."
                }
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }

            database.withTransaction {
                database.clearAllTables()

                payload.providers.forEach { p ->
                    database.providerDao().upsertProvider(
                        ProviderEntity(
                            id = p.id,
                            type = p.type,
                            name = p.name,
                            baseUrl = p.baseUrl,
                            keyAlias = "unconfigured_${p.id}",
                            enabled = false,
                            createdAt = p.createdAt
                        )
                    )
                }
                if (payload.models.isNotEmpty()) {
                    database.providerDao().upsertModels(
                        payload.models.map {
                            ModelInfoEntity(it.id, it.providerId, it.modelId, it.capabilitiesJson, it.inputPricePer1M, it.outputPricePer1M)
                        }
                    )
                }

                database.organizationDao().upsertDepartments(
                    payload.departments.map {
                        DepartmentEntity(it.id, it.name, it.nameAr, it.charter, it.kpis, it.headEmployeeId)
                    }
                )

                val sortedEmployees = sortEmployeesTopologically(payload.employees)
                val validProviderIds = payload.providers.map { it.id }.toSet()
                database.organizationDao().upsertEmployees(
                    sortedEmployees.map { e ->
                        EmployeeEntity(
                            id = e.id,
                            departmentId = e.departmentId,
                            managerId = e.managerId,
                            name = e.name,
                            nameAr = e.nameAr,
                            avatarSeed = e.avatarSeed,
                            title = e.title,
                            titleAr = e.titleAr,
                            bio = e.bio,
                            experienceYears = e.experienceYears,
                            expertiseJson = e.expertiseJson,
                            personality = e.personality,
                            commStyle = e.commStyle,
                            authority = e.authority,
                            allowedToolsJson = e.allowedToolsJson,
                            providerId = e.providerId?.takeIf { it in validProviderIds },
                            modelId = e.modelId,
                            fallbackProviderId = e.fallbackProviderId?.takeIf { it in validProviderIds },
                            fallbackModelId = e.fallbackModelId,
                            temperature = e.temperature,
                            rolePrompt = e.rolePrompt,
                            status = e.status
                        )
                    }
                )

                payload.employeeMemories.forEach { m ->
                    database.organizationDao().insertMemory(
                        EmployeeMemoryEntity(id = 0L, employeeId = m.employeeId, kind = m.kind, content = m.content, createdAt = m.createdAt)
                    )
                }

                payload.projects.forEach { p ->
                    database.projectDao().upsertProject(
                        ProjectEntity(
                            p.id, p.title, p.request, p.status, p.language,
                            p.briefJson, p.planJson, p.planLocked, p.budgetCapUsd, p.spentUsd, p.createdAt
                        )
                    )
                }
                if (payload.tasks.isNotEmpty()) {
                    database.projectDao().upsertTasks(
                        payload.tasks.map {
                            TaskEntity(
                                it.id, it.projectId, it.title, it.description, it.ownerId, it.reviewerId,
                                it.riskLevel, it.acceptanceCriteria, it.status, it.reworkCount,
                                it.resultJson, it.toolTraceJson, it.blockedReason, it.createdAt, it.updatedAt
                            )
                        }
                    )
                }
                if (payload.dependencies.isNotEmpty()) {
                    database.projectDao().insertDependencies(
                        payload.dependencies.map { TaskDependencyEntity(it.taskId, it.dependsOnTaskId) }
                    )
                }
                payload.approvals.forEach {
                    database.projectDao().upsertApproval(
                        ApprovalEntity(it.id, it.projectId, it.kind, it.refId, it.status, it.requestedAt, it.decidedAt, it.note)
                    )
                }
                payload.changeRequests.forEach {
                    database.projectDao().upsertChangeRequest(
                        ChangeRequestEntity(it.id, it.projectId, it.description, it.impactJson, it.status, it.createdAt)
                    )
                }
                payload.meetings.forEach {
                    database.collaborationDao().upsertMeeting(
                        MeetingEntity(it.id, it.projectId, it.type, it.agenda, it.participantsJson, it.status, it.summaryCompaction, it.minutesJson, it.createdAt)
                    )
                }
                payload.votes.forEach {
                    database.collaborationDao().insertVote(VoteEntity(it.id, it.meetingId, it.round, it.employeeId, it.option, it.rationale))
                }
                payload.messages.forEach {
                    database.collaborationDao().insertMessage(
                        MessageEntity(it.id, it.scope, it.scopeId, it.authorId, it.content, it.toolCallsJson, it.createdAt)
                    )
                }
                payload.reviews.forEach {
                    database.collaborationDao().insertReview(
                        ReviewEntity(it.id, it.taskId, it.tier, it.reviewerId, it.accuracy, it.completeness, it.usability, it.professionalism, it.average, it.verdict, it.fixesJson, it.createdAt)
                    )
                }
                payload.knowledgeDocs.forEach {
                    database.storageDao().insertKnowledgeDoc(KnowledgeDocEntity(it.id, it.title, it.path, it.createdAt))
                }
                if (payload.knowledgeChunks.isNotEmpty()) {
                    database.storageDao().insertKnowledgeChunks(
                        payload.knowledgeChunks.map { KnowledgeChunkEntity(0L, it.docId, it.chunkIndex, it.text) }
                    )
                }
                payload.fileRecords.forEach {
                    database.storageDao().insertFileRecord(
                        FileRecordEntity(it.id, it.projectId, it.taskId, it.path, it.mime, it.version, it.createdBy, it.createdAt)
                    )
                }
                payload.attachments.forEach {
                    database.storageDao().insertAttachment(
                        AttachmentEntity(it.id, it.projectId, it.uri, it.mime, it.sizeBytes, it.createdAt)
                    )
                }
                payload.usageRecords.forEach {
                    database.storageDao().insertUsageRecord(
                        UsageRecordEntity(it.id, it.employeeId, it.projectId, it.providerId, it.model, it.inTokens, it.outTokens, it.costUsd, it.createdAt)
                    )
                }
                payload.auditLogs.forEach {
                    database.storageDao().insertAuditLog(AuditLogEntity(it.id, it.actor, it.action, it.detail, it.createdAt))
                }
                payload.settings.filterNot { isSecretSettingKey(it.key) }.forEach {
                    database.storageDao().putSetting(SettingEntity(it.key, it.value))
                }
                database.storageDao().insertAuditLog(
                    AuditLogEntity(
                        id = UUID.randomUUID().toString(),
                        actor = "chairman",
                        action = "PORTABILITY_IMPORTED",
                        detail = "Restored ${payload.projects.size} project(s), ${payload.employees.size} employee(s), ${workspaceEntries.size} workspace file(s). Re-enter API keys in Settings.",
                        createdAt = System.currentTimeMillis()
                    )
                )
            }

            PortabilityImportSummary(
                projectsRestored = payload.projects.size,
                employeesRestored = payload.employees.size,
                workspaceFilesRestored = workspaceEntries.size
            )
        }
    }

    private fun readEntryBytes(zis: ZipInputStream): ByteArray {
        val baos = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            baos.write(buffer, 0, read)
        }
        return baos.toByteArray()
    }

    private fun sortEmployeesTopologically(employees: List<BackupEmployeeDto>): List<BackupEmployeeDto> {
        val byId = employees.associateBy { it.id }
        val visited = mutableSetOf<String>()
        val result = mutableListOf<BackupEmployeeDto>()

        fun visit(emp: BackupEmployeeDto) {
            if (!visited.add(emp.id)) return
            emp.managerId?.let { mgrId -> byId[mgrId]?.let { visit(it) } }
            result.add(emp)
        }
        employees.forEach { visit(it) }
        return result
    }
}
