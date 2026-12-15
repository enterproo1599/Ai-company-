package com.example.domain.repository

import com.example.data.providers.LlmProvider
import com.example.data.room.entity.ModelInfoEntity
import com.example.data.room.entity.ProviderEntity
import com.example.data.security.UrlValidationStatus
import com.example.domain.models.ProviderCapabilities
import com.example.domain.models.ProviderType
import kotlinx.coroutines.flow.Flow

enum class ProviderHealthStatus {
    UNTESTED,
    TESTING,
    CONNECTED,
    AUTH_ERROR,
    RATE_LIMITED,
    ERROR,
    DISABLED,
    PENDING_ADAPTER
}

data class ProviderHealthInfo(
    val status: ProviderHealthStatus,
    val message: String? = null
)

data class ModelWithCapabilities(
    val entity: ModelInfoEntity,
    val capabilities: ProviderCapabilities
)

data class ProviderWithDetails(
    val provider: ProviderEntity,
    val hasKey: Boolean,
    val maskedKey: String?,
    val urlStatus: UrlValidationStatus,
    val health: ProviderHealthInfo,
    val models: List<ModelWithCapabilities>
)

data class ModelSelection(
    val providerId: String? = null,
    val modelId: String? = null
)

interface ProviderRepository {
    fun observeProviders(): Flow<List<ProviderWithDetails>>
    fun observeDefaultModel(): Flow<ModelSelection>
    fun observeUtilityModel(): Flow<ModelSelection>
    fun observeTotalSpendUsd(): Flow<Double>

    suspend fun saveProvider(
        existingId: String?,
        type: ProviderType,
        name: String,
        baseUrl: String,
        plainApiKey: String?,
        enabled: Boolean,
        initialModelId: String? = null
    ): Result<String>

    suspend fun deleteProvider(providerId: String)
    suspend fun toggleProviderEnabled(providerId: String, enabled: Boolean)
    suspend fun testConnection(providerId: String): Result<String>
    suspend fun fetchModels(providerId: String): Result<List<ModelWithCapabilities>>
    suspend fun saveModel(
        providerId: String,
        modelId: String,
        capabilities: ProviderCapabilities,
        inputPricePer1M: Double,
        outputPricePer1M: Double
    )
    suspend fun deleteModel(modelEntityId: String)
    suspend fun setDefaultModel(providerId: String, modelId: String)
    suspend fun setUtilityModel(providerId: String, modelId: String)
    suspend fun probeModelCapabilities(
        providerId: String,
        modelId: String,
        includeVision: Boolean = false
    ): Result<ModelWithCapabilities>

    suspend fun getProviderAdapter(providerId: String, modelId: String? = null): LlmProvider?
    suspend fun recordUsage(
        employeeId: String?,
        projectId: String?,
        providerId: String,
        model: String,
        inTokens: Int,
        outTokens: Int,
        costUsd: Double
    )
}
