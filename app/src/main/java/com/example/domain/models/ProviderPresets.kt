package com.example.domain.models

data class ProviderPreset(
    val id: String,
    val displayName: String,
    val displayNameAr: String,
    val type: ProviderType,
    val defaultBaseUrl: String,
    val requiresApiKey: Boolean = true,
    val defaultModelId: String = "",
    val adapterReady: Boolean = false
)

object ProviderPresets {
    val all: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = "openrouter",
            displayName = "OpenRouter",
            displayNameAr = "أوبن راوتر (OpenRouter)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            defaultModelId = "openai/gpt-4o-mini",
            adapterReady = true
        ),
        ProviderPreset(
            id = "groq",
            displayName = "Groq",
            displayNameAr = "جروك (Groq)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.groq.com/openai/v1",
            defaultModelId = "llama-3.3-70b-versatile",
            adapterReady = true
        ),
        ProviderPreset(
            id = "deepseek",
            displayName = "DeepSeek",
            displayNameAr = "ديب سيك (DeepSeek)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.deepseek.com/v1",
            defaultModelId = "deepseek-chat",
            adapterReady = true
        ),
        ProviderPreset(
            id = "mistral",
            displayName = "Mistral AI",
            displayNameAr = "ميسترال (Mistral)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.mistral.ai/v1",
            defaultModelId = "mistral-large-latest",
            adapterReady = true
        ),
        ProviderPreset(
            id = "together",
            displayName = "Together AI",
            displayNameAr = "توجيذر (Together AI)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "https://api.together.xyz/v1",
            defaultModelId = "meta-llama/Meta-Llama-3.1-70B-Instruct-Turbo",
            adapterReady = true
        ),
        ProviderPreset(
            id = "ollama",
            displayName = "Ollama (Local)",
            displayNameAr = "أولاما المحلي (Ollama)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "http://10.0.2.2:11434/v1",
            requiresApiKey = false,
            defaultModelId = "llama3.2",
            adapterReady = true
        ),
        ProviderPreset(
            id = "lmstudio",
            displayName = "LM Studio (Local)",
            displayNameAr = "LM Studio المحلي",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "http://10.0.2.2:1234/v1",
            requiresApiKey = false,
            defaultModelId = "local-model",
            adapterReady = true
        ),
        ProviderPreset(
            id = "custom_compat",
            displayName = "Custom OpenAI-Compatible",
            displayNameAr = "مزود خارجي مخصص (OpenAI-Compatible)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "https://",
            requiresApiKey = true,
            defaultModelId = "",
            adapterReady = true
        ),
        ProviderPreset(
            id = "openai",
            displayName = "OpenAI",
            displayNameAr = "أوبن إيه آي (OpenAI)",
            type = ProviderType.OPENAI,
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModelId = "gpt-4o-mini",
            adapterReady = true
        ),
        ProviderPreset(
            id = "anthropic",
            displayName = "Anthropic Claude",
            displayNameAr = "أنثروبيك (Claude)",
            type = ProviderType.ANTHROPIC,
            defaultBaseUrl = "https://api.anthropic.com",
            defaultModelId = "claude-3-5-sonnet-latest",
            adapterReady = true
        ),
        ProviderPreset(
            id = "gemini",
            displayName = "Google Gemini",
            displayNameAr = "جوجل جيميناي (Gemini)",
            type = ProviderType.GEMINI,
            defaultBaseUrl = "https://generativelanguage.googleapis.com",
            defaultModelId = "gemini-2.5-flash",
            adapterReady = true
        ),
        ProviderPreset(
            id = "nvidia_nim",
            displayName = "NVIDIA NIM (Cloud)",
            displayNameAr = "إنفيديا NIM السحابي",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
            requiresApiKey = true,
            defaultModelId = "meta/llama-3.3-70b-instruct",
            adapterReady = true
        ),
        ProviderPreset(
            id = "nvidia_nim_local",
            displayName = "Self-Hosted NIM (LAN)",
            displayNameAr = "خادم NIM محلي (LAN)",
            type = ProviderType.OPENAI_COMPAT,
            defaultBaseUrl = "http://192.168.1.100:8000/v1",
            requiresApiKey = false,
            defaultModelId = "meta/llama-3.1-8b-instruct",
            adapterReady = true
        ),
        ProviderPreset(
            id = "video_endpoint",
            displayName = "Video Endpoint",
            displayNameAr = "مزود إنتاج الفيديو",
            type = ProviderType.VIDEO_ENDPOINT,
            defaultBaseUrl = "https://",
            requiresApiKey = true,
            defaultModelId = "",
            adapterReady = true
        )
    )
}
