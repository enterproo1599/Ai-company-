package com.example.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.room.AppDatabase
import com.example.data.room.entity.KnowledgeDocEntity
import com.example.data.room.entity.SettingEntity
import com.example.data.security.KeyVault
import com.example.data.tools.FileReaders
import com.example.data.tools.KnowledgeBaseManager
import com.example.data.tools.KnowledgeSearchHit
import com.example.data.tools.SearchProviderKind
import com.example.data.tools.WebReaderTool
import com.example.data.tools.WebSearchTool
import com.example.domain.models.CompanyLimitsConfig
import com.example.domain.models.ProjectStatus
import com.example.domain.models.ProviderCapabilities
import com.example.domain.models.ProviderType
import com.example.domain.repository.ModelSelection
import com.example.domain.repository.ProviderRepository
import com.example.domain.repository.ProviderWithDetails
import com.example.domain.usecases.CompanyPortabilityManager
import com.example.service.BackgroundExecutionController
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ToolsSettingsState(
    val searchKind: SearchProviderKind = SearchProviderKind.TAVILY,
    val searchKeyMask: String? = null,
    val allowPrivateUrls: Boolean = false,
    val knowledgeDocs: List<KnowledgeDocEntity> = emptyList(),
    val kbSearchResults: List<KnowledgeSearchHit> = emptyList()
)

data class ProviderDashboardState(
    val providers: List<ProviderWithDetails> = emptyList(),
    val defaultModel: ModelSelection = ModelSelection(),
    val utilityModel: ModelSelection = ModelSelection(),
    val totalSpendUsd: Double = 0.0,
    val isBusy: Boolean = false,
    val toolsState: ToolsSettingsState = ToolsSettingsState(),
    val limitsConfig: CompanyLimitsConfig = CompanyLimitsConfig()
)

class SettingsViewModel(
    private val providerRepository: ProviderRepository,
    private val database: AppDatabase? = null,
    private val keyVault: KeyVault? = null,
    private val knowledgeBaseManager: KnowledgeBaseManager? = null,
    private val fileReaders: FileReaders? = null,
    private val portabilityManager: CompanyPortabilityManager? = null,
    private val backgroundExecutionController: BackgroundExecutionController? = null
) : ViewModel() {

    private val busyFlag = MutableStateFlow(false)
    private val searchMaskFlow = MutableStateFlow<String?>(null)
    private val kbResultsFlow = MutableStateFlow<List<KnowledgeSearchHit>>(emptyList())
    private val limitsFlow = MutableStateFlow(CompanyLimitsConfig())
    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            if (keyVault != null) {
                searchMaskFlow.value = keyVault.getMaskedPreview(WebSearchTool.SEARCH_KEY_ALIAS)
            }
            refreshLimits()
        }
    }

    private suspend fun refreshLimits() {
        val dao = database?.storageDao() ?: return
        limitsFlow.value = CompanyLimitsConfig.load(dao)
    }

    private val toolsStateFlow: StateFlow<ToolsSettingsState> = combine(
        database?.storageDao()?.observeSetting(WebSearchTool.KEY_SEARCH_PROVIDER) ?: flowOf(null),
        searchMaskFlow,
        database?.storageDao()?.observeSetting(WebReaderTool.KEY_ALLOW_PRIVATE_URLS) ?: flowOf(null),
        knowledgeBaseManager?.observeDocs() ?: flowOf(emptyList()),
        kbResultsFlow
    ) { kindRaw, mask, allowPrivateRaw, docs, results ->
        ToolsSettingsState(
            searchKind = SearchProviderKind.fromId(kindRaw),
            searchKeyMask = mask,
            allowPrivateUrls = allowPrivateRaw == "true",
            knowledgeDocs = docs,
            kbSearchResults = results
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ToolsSettingsState()
    )

    val dashboardState: StateFlow<ProviderDashboardState> = combine(
        providerRepository.observeProviders(),
        providerRepository.observeDefaultModel(),
        providerRepository.observeUtilityModel(),
        providerRepository.observeTotalSpendUsd(),
        busyFlag,
        toolsStateFlow,
        limitsFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val providers = values[0] as List<ProviderWithDetails>
        val defaultModel = values[1] as ModelSelection
        val utilityModel = values[2] as ModelSelection
        val spend = values[3] as Double
        val busy = values[4] as Boolean
        val tools = values[5] as ToolsSettingsState
        val limits = values[6] as CompanyLimitsConfig
        ProviderDashboardState(
            providers = providers,
            defaultModel = defaultModel,
            utilityModel = utilityModel,
            totalSpendUsd = spend,
            isBusy = busy,
            toolsState = tools,
            limitsConfig = limits
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProviderDashboardState()
    )

    fun saveProvider(
        existingId: String?,
        type: ProviderType,
        name: String,
        baseUrl: String,
        plainApiKey: String?,
        enabled: Boolean,
        initialModelId: String?
    ) {
        viewModelScope.launch {
            busyFlag.value = true
            val result = providerRepository.saveProvider(
                existingId = existingId,
                type = type,
                name = name,
                baseUrl = baseUrl,
                plainApiKey = plainApiKey,
                enabled = enabled,
                initialModelId = initialModelId
            )
            busyFlag.value = false
            result.onFailure { ex ->
                _events.emit(ex.message ?: "Failed to save provider")
            }
        }
    }

    fun deleteProvider(providerId: String) {
        viewModelScope.launch { providerRepository.deleteProvider(providerId) }
    }

    fun toggleEnabled(providerId: String, enabled: Boolean) {
        viewModelScope.launch { providerRepository.toggleProviderEnabled(providerId, enabled) }
    }

    fun testConnection(providerId: String) {
        viewModelScope.launch {
            val result = providerRepository.testConnection(providerId)
            result.onSuccess { msg -> _events.emit(msg) }
            result.onFailure { ex -> _events.emit(ex.message ?: "Connection failed") }
        }
    }

    fun fetchModels(providerId: String) {
        viewModelScope.launch {
            busyFlag.value = true
            val result = providerRepository.fetchModels(providerId)
            busyFlag.value = false
            result.onSuccess { list -> _events.emit("Loaded ${list.size} models") }
            result.onFailure { ex -> _events.emit(ex.message ?: "Failed to load models") }
        }
    }

    fun saveModel(
        providerId: String,
        modelId: String,
        capabilities: ProviderCapabilities,
        inputPricePer1M: Double,
        outputPricePer1M: Double
    ) {
        viewModelScope.launch {
            providerRepository.saveModel(providerId, modelId, capabilities, inputPricePer1M, outputPricePer1M)
        }
    }

    fun deleteModel(modelEntityId: String) {
        viewModelScope.launch { providerRepository.deleteModel(modelEntityId) }
    }

    fun setDefaultModel(providerId: String, modelId: String) {
        viewModelScope.launch { providerRepository.setDefaultModel(providerId, modelId) }
    }

    fun setUtilityModel(providerId: String, modelId: String) {
        viewModelScope.launch { providerRepository.setUtilityModel(providerId, modelId) }
    }

    fun probeModelCapabilities(providerId: String, modelId: String, includeVision: Boolean = false) {
        viewModelScope.launch {
            busyFlag.value = true
            val result = providerRepository.probeModelCapabilities(providerId, modelId, includeVision)
            busyFlag.value = false
            result.onSuccess { updated ->
                val summary = updated.capabilities.probeSummary ?: "Capabilities verified"
                _events.emit("Probed $modelId: $summary")
            }.onFailure { ex ->
                _events.emit("Probe failed ($modelId): ${ex.message ?: "Unknown error"}")
            }
        }
    }

    fun saveSearchSettings(kind: SearchProviderKind, plainKey: String?) {
        viewModelScope.launch {
            database?.storageDao()?.putSetting(SettingEntity(WebSearchTool.KEY_SEARCH_PROVIDER, kind.id))
            if (!plainKey.isNullOrBlank() && keyVault != null) {
                keyVault.saveKey(WebSearchTool.SEARCH_KEY_ALIAS, plainKey.trim())
                searchMaskFlow.value = keyVault.getMaskedPreview(WebSearchTool.SEARCH_KEY_ALIAS)
            }
            _events.emit("Search settings updated (${kind.label}).")
        }
    }

    fun setAllowPrivateUrls(allow: Boolean) {
        viewModelScope.launch {
            database?.storageDao()?.putSetting(SettingEntity(WebReaderTool.KEY_ALLOW_PRIVATE_URLS, allow.toString()))
        }
    }

    fun uploadKnowledgeDocument(context: Context, uri: Uri) {
        viewModelScope.launch {
            val kb = knowledgeBaseManager ?: return@launch
            val readers = fileReaders ?: return@launch
            runCatching {
                val mime = context.contentResolver.getType(uri)
                val fileName = resolveFileName(context, uri)
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Could not open selected document.")
                val parsed = readers.readBytes(fileName, mime, bytes, context.cacheDir).getOrThrow()
                kb.ingestDocument(title = fileName, path = uri.toString(), rawText = parsed.text)
            }.onSuccess { doc ->
                _events.emit("Indexed '${doc.title}' into Knowledge Base.")
            }.onFailure { ex ->
                _events.emit(ex.message ?: "Failed to index document")
            }
        }
    }

    fun deleteKnowledgeDoc(docId: String) {
        viewModelScope.launch {
            knowledgeBaseManager?.deleteDocument(docId)
        }
    }

    fun searchKnowledge(query: String) {
        viewModelScope.launch {
            val kb = knowledgeBaseManager ?: return@launch
            kbResultsFlow.value = kb.search(query)
        }
    }

    fun saveLimits(config: CompanyLimitsConfig) {
        viewModelScope.launch {
            val dao = database?.storageDao() ?: return@launch
            CompanyLimitsConfig.saveLimits(dao, config)
            refreshLimits()
            _events.emit("Operational limits saved.")
        }
    }

    fun setCompanyPaused(paused: Boolean) {
        viewModelScope.launch {
            val db = database ?: return@launch
            db.storageDao().putSetting(
                SettingEntity(com.example.domain.engine.AgentTurnLoop.KEY_COMPANY_PAUSED, paused.toString())
            )
            db.storageDao().insertAuditLog(
                com.example.data.room.entity.AuditLogEntity(
                    id = java.util.UUID.randomUUID().toString(),
                    actor = "chairman",
                    action = if (paused) "COMPANY_PAUSED" else "COMPANY_RESUMED",
                    detail = if (paused) "Chairman paused all company execution." else "Chairman resumed company execution.",
                    createdAt = System.currentTimeMillis()
                )
            )
            refreshLimits()
            if (!paused && backgroundExecutionController != null) {
                db.projectDao().getProjectsByStatus(ProjectStatus.EXECUTING).forEach { proj ->
                    if (proj.planLocked) {
                        backgroundExecutionController.startProjectExecution(proj.id)
                    }
                }
            }
            _events.emit(if (paused) "Company execution paused." else "Company execution resumed.")
        }
    }

    fun setBiometricLock(enabled: Boolean) {
        viewModelScope.launch {
            val dao = database?.storageDao() ?: return@launch
            dao.putSetting(SettingEntity(CompanyLimitsConfig.KEY_BIOMETRIC_LOCK, enabled.toString()))
            dao.insertAuditLog(
                com.example.data.room.entity.AuditLogEntity(
                    id = java.util.UUID.randomUUID().toString(),
                    actor = "chairman",
                    action = if (enabled) "BIOMETRIC_LOCK_ENABLED" else "BIOMETRIC_LOCK_DISABLED",
                    detail = "Biometric lock ${if (enabled) "enabled" else "disabled"} by Chairman.",
                    createdAt = System.currentTimeMillis()
                )
            )
            refreshLimits()
            _events.emit(if (enabled) "Biometric lock enabled." else "Biometric lock disabled.")
        }
    }

    fun exportCompanyZip(context: Context, uri: Uri, keyPassphrase: String? = null) {
        viewModelScope.launch {
            val manager = portabilityManager ?: return@launch
            busyFlag.value = true
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    manager.exportToZip(os, keyPassphrase).getOrThrow()
                } ?: throw IllegalStateException("Could not open destination ZIP stream.")
            }
            busyFlag.value = false
            result.onSuccess { summary ->
                val keyNote = if (summary.encryptedKeysCount > 0) {
                    "${summary.encryptedKeysCount} passphrase-encrypted keys included"
                } else {
                    "API keys excluded"
                }
                _events.emit("Exported ${summary.projectsCount} projects & ${summary.workspaceFilesCount} files ($keyNote).")
            }.onFailure { ex ->
                _events.emit(ex.message ?: "Export failed")
            }
        }
    }

    fun importCompanyZip(context: Context, uri: Uri, keyPassphrase: String? = null) {
        viewModelScope.launch {
            val manager = portabilityManager ?: return@launch
            busyFlag.value = true
            val result = runCatching {
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    manager.importFromZip(ins, keyPassphrase).getOrThrow()
                } ?: throw IllegalStateException("Could not open ZIP input stream.")
            }
            busyFlag.value = false
            result.onSuccess { summary ->
                refreshLimits()
                val keyMsg = when {
                    summary.keysRestoredCount > 0 -> "Restored ${summary.keysRestoredCount} encrypted API key(s)."
                    summary.encryptedKeysLocked -> "Encrypted keys skipped (no passphrase provided); re-enter keys in Settings."
                    else -> "Re-enter API keys in Settings."
                }
                _events.emit("Imported ${summary.projectsRestored} projects & ${summary.workspaceFilesRestored} files. $keyMsg")
            }.onFailure { ex ->
                _events.emit(ex.message ?: "Import failed")
            }
        }
    }

    fun emitMessage(message: String) {
        viewModelScope.launch { _events.emit(message) }
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "document.txt"
    }
}
