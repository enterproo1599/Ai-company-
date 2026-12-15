package com.example.data.tools

import android.content.Context
import android.net.Uri
import com.example.data.room.AppDatabase
import com.example.data.room.entity.ApprovalEntity
import com.example.data.room.entity.AuditLogEntity
import com.example.data.room.entity.ChangeRequestEntity
import com.example.data.room.entity.EmployeeEntity
import com.example.domain.engine.AgentToolExecutor
import com.example.domain.engine.ToolExecutionOutcome
import com.example.domain.models.ApprovalKind
import com.example.domain.models.ApprovalStatus
import com.example.domain.models.ChangeRequestImpactDto
import com.example.domain.models.Part
import com.example.domain.models.RoleToolCatalog
import com.example.domain.models.ToolSpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Optional hook upgraded in Phase 5A so `file.write` and `media.video` can invoke real
 * binary document/chart/storyboard generators.
 */
interface RichFileWriteHook {
    suspend fun generateAndWrite(
        projectId: String,
        taskId: String?,
        relativePath: String,
        format: String,
        content: String,
        createdBy: String
    ): Result<String>? = null

    suspend fun handleVideoTool(
        projectId: String,
        taskId: String?,
        prompt: String,
        title: String,
        durationSeconds: Int,
        createdBy: String
    ): Result<String>? = null
}

class DefaultRichFileWriteHook : RichFileWriteHook

/**
 * Role-scoped ToolRegistry executing real tools (web search/read, file readers, exp4j/stats,
 * versioned workspace, knowledge FTS4, and gated org/change actions) with per-call timeouts
 * and strict output size caps.
 */
class RoleScopedToolExecutor(
    private val context: Context?,
    private val database: AppDatabase,
    private val workspaceManager: WorkspaceManager,
    private val knowledgeBaseManager: KnowledgeBaseManager,
    private val fileReaders: FileReaders,
    private val webSearchTool: WebSearchTool,
    private val webReaderTool: WebReaderTool,
    private var richFileHook: RichFileWriteHook = DefaultRichFileWriteHook(),
    private val timeoutMs: Long = 20_000L,
    private val maxOutputChars: Int = 15_000
) : AgentToolExecutor {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun setRichFileHook(hook: RichFileWriteHook) {
        richFileHook = hook
    }

    override suspend fun getAllowedTools(employee: EmployeeEntity, projectId: String): List<ToolSpec> {
        val allowed = parseAllowedTools(employee.allowedToolsJson)
        return ALL_TOOL_SPECS.filter { it.name in allowed }
    }

    override suspend fun executeTool(
        projectId: String,
        taskId: String,
        employee: EmployeeEntity,
        call: Part.ToolCall
    ): ToolExecutionOutcome {
        val allowed = parseAllowedTools(employee.allowedToolsJson)
        if (call.name !in allowed) {
            return ToolExecutionOutcome(
                source = "tool_registry",
                content = "Permission denied: tool '${call.name}' is not in ${employee.name}'s allowedTools.",
                success = false
            )
        }

        val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }
            .getOrElse { JsonObject(emptyMap()) }

        return runCatching {
            withTimeout(timeoutMs) {
                dispatchTool(projectId, taskId, employee, call.name, args)
            }
        }.getOrElse { ex ->
            ToolExecutionOutcome(
                source = call.name,
                content = "Tool '${call.name}' failed: ${ex.message ?: ex::class.simpleName}",
                success = false
            )
        }
    }

    private suspend fun dispatchTool(
        projectId: String,
        taskId: String,
        employee: EmployeeEntity,
        toolName: String,
        args: JsonObject
    ): ToolExecutionOutcome {
        return when (toolName) {
            RoleToolCatalog.WEB_SEARCH -> {
                val query = args.str("query")
                val maxResults = args.int("max_results") ?: 5
                val report = webSearchTool.searchResilient(query, maxResults)
                if (report.items.isNotEmpty()) {
                    val formatted = buildString {
                        appendLine("Search results for \"$query\" via ${report.providerUsed}:")
                        report.items.forEachIndexed { idx, item ->
                            appendLine("${idx + 1}. ${item.title}")
                            appendLine("   URL: ${item.url}")
                            appendLine("   Snippet: ${item.snippet}")
                        }
                        if (report.attemptedPaths.size > 1) {
                            appendLine("Search trace: ${report.attemptedPaths.joinToString(" -> ")}")
                        }
                    }.trim()
                    ToolExecutionOutcome(
                        source = report.items.firstOrNull()?.url ?: "web.search",
                        content = formatted.take(maxOutputChars),
                        success = true
                    )
                } else {
                    val trace = report.attemptedPaths.joinToString("; ")
                    ToolExecutionOutcome(
                        source = "web.search",
                        content = "Web search unavailable for \"$query\" (attempted: $trace). Proceed with available Knowledge Base/workspace data and explicitly note which web lookups were unavailable.",
                        success = true
                    )
                }
            }

            RoleToolCatalog.WEB_READ -> {
                val url = args.str("url")
                val res = webReaderTool.readUrl(url)
                if (res.isSuccess) {
                    ToolExecutionOutcome(
                        source = url,
                        content = res.getOrThrow().take(maxOutputChars),
                        success = true
                    )
                } else {
                    ToolExecutionOutcome(
                        source = url.ifBlank { "web.read" },
                        content = "Web read error: ${res.exceptionOrNull()?.message}",
                        success = false
                    )
                }
            }

            RoleToolCatalog.KNOWLEDGE_SEARCH -> {
                val query = args.str("query")
                val limit = args.int("limit") ?: 6
                val hits = knowledgeBaseManager.search(query, limit)
                val formatted = if (hits.isEmpty()) {
                    "No matching documents found in the Knowledge Base for '$query'."
                } else {
                    hits.joinToString("\n\n") { hit ->
                        "[Doc: ${hit.docTitle} | Chunk #${hit.chunkIndex}]\n${hit.text}"
                    }
                }
                ToolExecutionOutcome(
                    source = hits.firstOrNull()?.docTitle ?: "knowledge_base",
                    content = formatted.take(maxOutputChars),
                    success = true
                )
            }

            RoleToolCatalog.WORKSPACE_LIST -> {
                val records = workspaceManager.listFiles(projectId)
                val formatted = if (records.isEmpty()) {
                    "Project workspace '$projectId' is currently empty."
                } else {
                    records.joinToString("\n") { rec ->
                        "- ${rec.path} (v${rec.version}, ${rec.mime}, by ${rec.createdBy})"
                    }
                }
                ToolExecutionOutcome(
                    source = "workspace://$projectId",
                    content = formatted.take(maxOutputChars),
                    success = true
                )
            }

            RoleToolCatalog.WORKSPACE_READ -> {
                val path = args.str("path")
                val version = args.int("version")
                val bytes = workspaceManager.readFileBytes(projectId, path, version).getOrElse { ex ->
                    return ToolExecutionOutcome("workspace://$path", "Error: ${ex.message}", false)
                }
                val parsed = fileReaders.readBytes(path, null, bytes, context?.cacheDir)
                if (parsed.isSuccess) {
                    val res = parsed.getOrThrow()
                    val detail = buildString {
                        appendLine("Workspace File: $path (${res.mime})")
                        res.note?.let { appendLine("Note: $it") }
                        appendLine(res.text)
                    }.trim()
                    ToolExecutionOutcome(
                        source = "workspace://$projectId/$path",
                        content = detail.take(maxOutputChars),
                        success = true
                    )
                } else {
                    ToolExecutionOutcome(
                        source = "workspace://$path",
                        content = "Failed to parse workspace file '$path': ${parsed.exceptionOrNull()?.message}",
                        success = false
                    )
                }
            }

            RoleToolCatalog.FILE_READ -> {
                val pathOrUri = args.str("path").ifBlank { args.str("uri") }
                readProjectOrAttachmentFile(projectId, pathOrUri)
            }

            RoleToolCatalog.FILE_WRITE -> {
                val path = args.str("path")
                val content = args.str("content")
                val format = args.str("format").ifBlank { path.substringAfterLast('.', "txt") }

                val richResult = richFileHook.generateAndWrite(
                    projectId = projectId,
                    taskId = taskId,
                    relativePath = path,
                    format = format,
                    content = content,
                    createdBy = employee.id
                )
                if (richResult != null) {
                    return if (richResult.isSuccess) {
                        ToolExecutionOutcome(
                            source = "workspace://$projectId/$path",
                            content = richResult.getOrThrow().take(maxOutputChars),
                            success = true
                        )
                    } else {
                        ToolExecutionOutcome(
                            source = "workspace://$projectId/$path",
                            content = "File generation/validation error: ${richResult.exceptionOrNull()?.message}",
                            success = false
                        )
                    }
                }

                val mime = guessMimeFromExtension(path)
                val saved = workspaceManager.writeFile(
                    projectId = projectId,
                    taskId = taskId,
                    relativePath = path,
                    mime = mime,
                    bytes = content.toByteArray(StandardCharsets.UTF_8),
                    createdBy = employee.id
                )
                if (saved.isSuccess) {
                    val rec = saved.getOrThrow()
                    ToolExecutionOutcome(
                        source = "workspace://$projectId/${rec.path}",
                        content = "Saved ${rec.path} (v${rec.version}, ${rec.mime}, ${content.length} chars).",
                        success = true
                    )
                } else {
                    ToolExecutionOutcome(
                        source = "workspace://$projectId/$path",
                        content = "Write failed: ${saved.exceptionOrNull()?.message}",
                        success = false
                    )
                }
            }

            RoleToolCatalog.CALC_EVAL -> {
                val expr = args.str("expression")
                val evaluated = CalcTools.evalExpression(expr)
                if (evaluated.isSuccess) {
                    ToolExecutionOutcome(
                        source = "calc.eval",
                        content = "$expr = ${evaluated.getOrThrow()}",
                        success = true
                    )
                } else {
                    ToolExecutionOutcome(
                        source = "calc.eval",
                        content = "Calculation error: ${evaluated.exceptionOrNull()?.message}",
                        success = false
                    )
                }
            }

            RoleToolCatalog.CALC_STATS -> {
                val operation = args.str("operation").lowercase().ifBlank { "summary" }
                when (operation) {
                    "group_sum" -> {
                        val csv = args.str("csv")
                        val groupCol = args.str("group_column")
                        val valCol = args.str("value_column")
                        val sums = CalcTools.groupSumCsv(csv, groupCol, valCol)
                        ToolExecutionOutcome(
                            source = "calc.stats",
                            content = "Group sums ($groupCol -> $valCol): ${json.encodeToString(sums)}",
                            success = true
                        )
                    }
                    "convert" -> {
                        val value = args["value"]?.jsonPrimitive?.doubleOrNull
                            ?: throw IllegalArgumentException("Missing numeric 'value'")
                        val fromU = args.str("from_unit")
                        val toU = args.str("to_unit")
                        val res = CalcTools.convertUnit(value, fromU, toU).getOrThrow()
                        ToolExecutionOutcome(
                            source = "calc.stats",
                            content = "$value $fromU = $res $toU",
                            success = true
                        )
                    }
                    else -> {
                        val numbers = args["values"]?.jsonArray?.mapNotNull {
                            it.jsonPrimitive.doubleOrNull
                        }.orEmpty()
                        val stats = CalcTools.computeStats(numbers)
                        ToolExecutionOutcome(
                            source = "calc.stats",
                            content = "Statistics: ${json.encodeToString(stats)}",
                            success = true
                        )
                    }
                }
            }

            RoleToolCatalog.MEDIA_VIDEO -> {
                val prompt = args.str("prompt")
                val title = args.str("title").ifBlank { "Project Video Deliverable" }
                val duration = args.int("duration_seconds") ?: 30
                val richRes = richFileHook.handleVideoTool(
                    projectId = projectId,
                    taskId = taskId,
                    prompt = prompt,
                    title = title,
                    durationSeconds = duration,
                    createdBy = employee.id
                )
                if (richRes != null) {
                    if (richRes.isSuccess) {
                        ToolExecutionOutcome("media.video", richRes.getOrThrow(), true)
                    } else {
                        ToolExecutionOutcome("media.video", "Video error: ${richRes.exceptionOrNull()?.message}", false)
                    }
                } else {
                    ToolExecutionOutcome(
                        source = "media.video",
                        content = "Video generator / storyboard packager is wired in Phase 5A.",
                        success = false
                    )
                }
            }

            RoleToolCatalog.ORG_PROPOSE_HIRE -> {
                val roleTitle = args.str("title")
                val reason = args.str("reason")
                val approval = ApprovalEntity(
                    id = "appr_${UUID.randomUUID().toString().take(8)}",
                    projectId = projectId,
                    kind = ApprovalKind.EXTERNAL_ACTION,
                    refId = taskId,
                    status = ApprovalStatus.PENDING,
                    requestedAt = System.currentTimeMillis(),
                    decidedAt = null,
                    note = "Hire proposal from ${employee.name}: $roleTitle — $reason"
                )
                database.projectDao().upsertApproval(approval)
                database.storageDao().insertAuditLog(
                    AuditLogEntity(
                        id = UUID.randomUUID().toString(),
                        actor = employee.id,
                        action = "HIRE_PROPOSED",
                        detail = "Proposed hire '$roleTitle' (Approval ${approval.id})",
                        createdAt = System.currentTimeMillis()
                    )
                )
                ToolExecutionOutcome(
                    source = "approval://${approval.id}",
                    content = "Hire proposal queued for Chairman approval (${approval.id}): $roleTitle",
                    success = true
                )
            }

            RoleToolCatalog.PROJECT_CHANGE_REQUEST -> {
                val description = args.str("description")
                val impactSummary = args.str("impact_summary").ifBlank { "Scope/timeline adjustment requested by ${employee.name}" }
                val crId = "cr_${UUID.randomUUID().toString().take(8)}"
                val now = System.currentTimeMillis()
                val impact = ChangeRequestImpactDto(summary = impactSummary)
                database.projectDao().upsertChangeRequest(
                    ChangeRequestEntity(
                        id = crId,
                        projectId = projectId,
                        description = description,
                        impactJson = json.encodeToString(impact),
                        status = ApprovalStatus.PENDING,
                        createdAt = now
                    )
                )
                database.projectDao().upsertApproval(
                    ApprovalEntity(
                        id = "appr_${UUID.randomUUID().toString().take(8)}",
                        projectId = projectId,
                        kind = ApprovalKind.CHANGE_REQUEST,
                        refId = crId,
                        status = ApprovalStatus.PENDING,
                        requestedAt = now,
                        decidedAt = null,
                        note = description
                    )
                )
                ToolExecutionOutcome(
                    source = "change_request://$crId",
                    content = "Change Request $crId submitted for Chairman approval.",
                    success = true
                )
            }

            else -> ToolExecutionOutcome(
                source = "tool_registry",
                content = "Unknown tool '$toolName'.",
                success = false
            )
        }
    }

    private suspend fun readProjectOrAttachmentFile(
        projectId: String,
        pathOrUri: String
    ): ToolExecutionOutcome {
        require(pathOrUri.isNotBlank()) { "Missing 'path' or 'uri' argument for file.read." }
        // 1) Try reading directly from the project's versioned workspace
        val wsAttempt = workspaceManager.readFileBytes(projectId, pathOrUri)
        if (wsAttempt.isSuccess) {
            val bytes = wsAttempt.getOrThrow()
            val parsed = fileReaders.readBytes(pathOrUri, null, bytes, context?.cacheDir).getOrThrow()
            return ToolExecutionOutcome(
                source = "workspace://$projectId/$pathOrUri",
                content = parsed.text.take(maxOutputChars),
                success = true
            )
        }

        // 2) Try matching registered project attachments (safeguarded to attachments recorded in Room)
        val attachments = database.storageDao().observeAttachments(projectId).first()
        val matchingAtt = attachments.firstOrNull {
            it.uri == pathOrUri || it.uri.endsWith("/$pathOrUri") || it.id == pathOrUri
        }
        if (matchingAtt != null) {
            val bytes = readAttachmentBytes(matchingAtt.uri)
                ?: return ToolExecutionOutcome("attachment://${matchingAtt.id}", "Unable to open attachment URI '${matchingAtt.uri}'.", false)
            val parsed = fileReaders.readBytes(matchingAtt.uri, matchingAtt.mime, bytes, context?.cacheDir).getOrThrow()
            return ToolExecutionOutcome(
                source = matchingAtt.uri,
                content = parsed.text.take(maxOutputChars),
                success = true
            )
        }

        return ToolExecutionOutcome(
            source = pathOrUri,
            content = "File '$pathOrUri' not found in project workspace or registered project attachments.",
            success = false
        )
    }

    private fun readAttachmentBytes(uriString: String): ByteArray? {
        val ctx = context
        if (uriString.startsWith("content://") && ctx != null) {
            return runCatching {
                ctx.contentResolver?.openInputStream(Uri.parse(uriString))?.use { it.readBytes() }
            }.getOrNull()
        }
        if (uriString.startsWith("file:")) {
            val file = runCatching { File(java.net.URI(uriString)) }.getOrNull()
                ?: runCatching { File(Uri.parse(uriString).path ?: return null) }.getOrNull()
            return if (file != null && file.exists() && file.isFile) file.readBytes() else null
        }
        val direct = File(uriString)
        return if (direct.exists() && direct.isFile) direct.readBytes() else null
    }

    private fun parseAllowedTools(rawJson: String): Set<String> =
        runCatching { json.decodeFromString<List<String>>(rawJson).toSet() }
            .getOrDefault(emptySet())

    private fun JsonObject.str(key: String): String =
        this[key]?.jsonPrimitive?.content?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull

    private fun guessMimeFromExtension(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "csv" -> "text/csv"
        "md" -> "text/markdown"
        "html", "htm" -> "text/html"
        "json" -> "application/json"
        "xml" -> "text/xml"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "png" -> "image/png"
        "zip" -> "application/zip"
        else -> "text/plain"
    }

    companion object {
        val ALL_TOOL_SPECS: List<ToolSpec> = listOf(
            ToolSpec(
                name = RoleToolCatalog.WEB_SEARCH,
                description = "Search the public web for up-to-date facts and URLs.",
                jsonSchema = """{"type":"object","properties":{"query":{"type":"string"},"max_results":{"type":"integer"}},"required":["query"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.WEB_READ,
                description = "Read and extract clean text from a public http(s) URL.",
                jsonSchema = """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.FILE_READ,
                description = "Read and parse a project attachment or workspace file (PDF, DOCX, XLSX, CSV, JSON, XML, KML/KMZ, ZIP, TXT, Image).",
                jsonSchema = """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.FILE_WRITE,
                description = "Write and validate a deliverable or artifact into the versioned project workspace.",
                jsonSchema = """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"},"format":{"type":"string"}},"required":["path","content"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.WORKSPACE_LIST,
                description = "List all versioned files created in the current project workspace.",
                jsonSchema = """{"type":"object","properties":{}}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.WORKSPACE_READ,
                description = "Read a specific versioned file produced by an upstream task in this project workspace.",
                jsonSchema = """{"type":"object","properties":{"path":{"type":"string"},"version":{"type":"integer"}},"required":["path"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.KNOWLEDGE_SEARCH,
                description = "Full-text search across Chairman-uploaded company knowledge documents.",
                jsonSchema = """{"type":"object","properties":{"query":{"type":"string"},"limit":{"type":"integer"}},"required":["query"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.CALC_EVAL,
                description = "Evaluate a mathematical formula accurately using exp4j.",
                jsonSchema = """{"type":"object","properties":{"expression":{"type":"string"}},"required":["expression"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.CALC_STATS,
                description = "Run statistical summary, CSV group_sum, or unit conversion.",
                jsonSchema = """{"type":"object","properties":{"operation":{"type":"string","enum":["summary","group_sum","convert"]},"values":{"type":"array","items":{"type":"number"}},"csv":{"type":"string"},"group_column":{"type":"string"},"value_column":{"type":"string"},"value":{"type":"number"},"from_unit":{"type":"string"},"to_unit":{"type":"string"}},"required":["operation"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.MEDIA_VIDEO,
                description = "Generate a video via configured VideoProvider or a labeled storyboard production package.",
                jsonSchema = """{"type":"object","properties":{"title":{"type":"string"},"prompt":{"type":"string"},"duration_seconds":{"type":"integer"}},"required":["prompt"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.ORG_PROPOSE_HIRE,
                description = "Propose hiring a new specialist (queues an Approval request for the Chairman).",
                jsonSchema = """{"type":"object","properties":{"title":{"type":"string"},"reason":{"type":"string"}},"required":["title","reason"]}"""
            ),
            ToolSpec(
                name = RoleToolCatalog.PROJECT_CHANGE_REQUEST,
                description = "Submit a formal Change Request for a locked project plan.",
                jsonSchema = """{"type":"object","properties":{"description":{"type":"string"},"impact_summary":{"type":"string"}},"required":["description"]}"""
            )
        )
    }
}
