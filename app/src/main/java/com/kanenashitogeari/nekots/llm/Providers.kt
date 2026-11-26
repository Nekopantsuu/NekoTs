package com.kanenashitogeari.nekots.llm

import kotlinx.serialization.Serializable

/** 요청·응답 모양. 대부분은 OpenAI의 Chat Completions를 따르고, 몇 곳만 다르다. */
enum class Wire { CHAT, RESPONSES, ANTHROPIC }

/** vision: 그림을 읽을 수 있는가. 서버가 알려주지 않으면 null(모름). */
@Serializable
data class ModelInfo(val id: String, val vision: Boolean? = null)

data class Provider(
    val id: String,
    /** 설정 화면의 칩에 쓰는 짧은 이름 */
    val name: String,
    val maker: String,
    val baseUrl: String,
    val wire: Wire,
    /** 키를 발급받는 페이지 */
    val keyUrl: String,
    /** 서버에서 목록을 받아 오기 전에 보여 줄 모델. 첫 번째가 기본값. */
    val suggested: List<String>,
    val note: String = "",
    /** 내 서버(Ollama 등)처럼 키 없이 쓰는 곳 */
    val keyOptional: Boolean = false,
)

/*
 * 모델 이름은 2026-11 각 회사 문서 기준이다. 이름이 자주 바뀌므로 여기 목록은 "처음 보여 줄 값"일 뿐이고,
 * 설정 화면의 "목록 불러오기"가 그 키로 실제 쓸 수 있는 모델을 서버에서 받아 온다. 직접 입력도 된다.
 * 만화 번역은 그림을 읽어야 하므로 이미지 입력을 받는 모델만 적는다.
 */
val PROVIDERS: List<Provider> = listOf(
    Provider(
        id = "google",
        name = "Gemini",
        maker = "Google",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        wire = Wire.CHAT,
        keyUrl = "https://aistudio.google.com/apikey",
        suggested = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-hydrogen"),
        note = "글자 위치를 가장 정확하게 잡는 편이라 만화 번역에 추천해요.",
    ),
    Provider(
        id = "openai",
        name = "GPT",
        maker = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        wire = Wire.CHAT,
        keyUrl = "https://platform.openai.com/api-keys",
        suggested = listOf("gpt-6.1-terra", "gpt-6.2-sol", "gpt-6.2-astra"),
    ),
    Provider(
        id = "anthropic",
        name = "Claude",
        maker = "Anthropic",
        baseUrl = "https://api.anthropic.com/v1",
        wire = Wire.ANTHROPIC,
        keyUrl = "https://console.anthropic.com/settings/keys",
        suggested = listOf("claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"),
    ),
    Provider(
        id = "xai",
        name = "Grok",
        maker = "xAI",
        baseUrl = "https://api.x.ai/v1",
        wire = Wire.RESPONSES,
        keyUrl = "https://console.x.ai",
        suggested = listOf("grok-4.7", "grok-4.6"),
    ),
    Provider(
        id = "deepseek",
        name = "DeepSeek",
        maker = "DeepSeek",
        baseUrl = "https://api.deepseek.com",
        wire = Wire.CHAT,
        keyUrl = "https://platform.deepseek.com/api_keys",
        suggested = listOf("deepseek-flash"),
        note = "그림을 읽는 모델은 deepseek-flash뿐이에요.",
    ),
    Provider(
        id = "openrouter",
        name = "OpenRouter",
        maker = "여러 회사 모델 모음",
        baseUrl = "https://openrouter.ai/api/v1",
        wire = Wire.CHAT,
        keyUrl = "https://openrouter.ai/keys",
        suggested = emptyList(),
        note = "Qwen·Kimi·Mistral·Llama 같은 다른 모델도 키 하나로 쓸 수 있어요. 목록을 불러와 고르세요.",
    ),
    Provider(
        id = "custom",
        name = "직접 입력",
        maker = "OpenAI 호환 서버",
        baseUrl = "",
        wire = Wire.CHAT,
        keyUrl = "",
        suggested = emptyList(),
        note = "Ollama·LM Studio 같은 내 서버나 다른 호환 서비스의 주소를 적어요. 예: http://192.168.0.10:11434/v1",
        keyOptional = true,
    ),
)

fun providerById(id: String): Provider = PROVIDERS.firstOrNull { it.id == id } ?: PROVIDERS.first()

/** 지금 번역에 쓸 연결 정보 한 벌 */
data class LlmConfig(val provider: Provider, val baseUrl: String, val apiKey: String, val model: String)

data class Lang(val label: String, val promptName: String)

val TARGET_LANGS: List<Lang> = listOf(
    Lang("한국어", "Korean"),
    Lang("English", "English"),
    Lang("日本語", "Japanese"),
    Lang("简体中文", "Simplified Chinese"),
    Lang("繁體中文", "Traditional Chinese"),
    Lang("Español", "Spanish"),
    Lang("Français", "French"),
    Lang("Deutsch", "German"),
    Lang("Tiếng Việt", "Vietnamese"),
    Lang("ไทย", "Thai"),
    Lang("Bahasa Indonesia", "Indonesian"),
)

fun langByLabel(label: String): Lang = TARGET_LANGS.firstOrNull { it.label == label } ?: TARGET_LANGS.first()
