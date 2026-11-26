package com.kanenashitogeari.nekots.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** 사용자에게 그대로 보여 줄 수 있는 문장을 message로 갖는다. */
class LlmException(message: String, val status: Int? = null) : Exception(message)

private const val ANTHROPIC_VERSION = "2023-06-01"
private const val ANTHROPIC_MAX_TOKENS = 4096
private val JSON_MEDIA = "application/json".toMediaType()

// 목록 API가 대화용이 아닌 모델(임베딩·음성·그림 생성 등)까지 주는 곳이 있어 이름으로 거른다.
private val NOT_CHAT_MODEL =
    Regex("embed|tts|audio|speech|whisper|transcri|imagine|image-|-image|dall-e|veo|sora|video|moderation|realtime|live|rerank|aqa", RegexOption.IGNORE_CASE)

class LlmClient(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    // response_format 같은 부가 옵션을 400으로 거절한 (서버, 모델). 다음부터는 처음부터 빼고 보낸다.
    private val rejectsExtras: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * 모델에게 한 번 묻고 글로 된 답을 받는다. jpeg를 주면 그림을 함께 보낸다.
     * 프롬프트는 JSON으로 답하라고 요청해야 한다 — 지원하는 서버에는 JSON 모드를 켜서 보낸다.
     */
    suspend fun complete(config: LlmConfig, system: String, user: String, jpeg: ByteArray? = null): String {
        val image = jpeg?.let { Base64.getEncoder().encodeToString(it) }
        val text = try {
            when (config.provider.wire) {
                Wire.CHAT -> chat(config, system, user, image)
                Wire.RESPONSES -> responses(config, system, user, image)
                Wire.ANTHROPIC -> anthropic(config, system, user, image)
            }
        } catch (e: IOException) {
            throw LlmException(describeNetworkError(e))
        }
        if (text.isBlank()) throw LlmException("모델이 빈 답을 보냈어요. 다른 모델로 바꿔 보세요.")
        return text
    }

    private suspend fun chat(config: LlmConfig, system: String, user: String, image: String?): String {
        fun body(withExtras: Boolean) = buildJsonObject {
            put("model", config.model)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject {
                    put("role", "user")
                    if (image == null) put("content", user)
                    else putJsonArray("content") {
                        addJsonObject { put("type", "text"); put("text", user) }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$image") }
                        }
                    }
                }
            }
            if (withExtras) {
                putJsonObject("response_format") { put("type", "json_object") }
                // 추론(thinking)은 답을 몇 배 느리게 한다. 글자를 읽고 옮기는 데는 깊은 추론이 필요 없으니 끄거나 가장 낮춘다.
                when (config.provider.id) {
                    // Gemini 3 이상과 GPT 추론 모델은 끌 수 없어 가장 낮은 단계로
                    "google", "openai" -> put("reasoning_effort", "low")
                    // DeepSeek은 기본이 "켜짐, 높음"이다. thinking이 reasoning_effort보다 우선한다(2026-11 문서).
                    "deepseek" -> putJsonObject("thinking") { put("type", "disabled") }
                }
            }
        }

        val quirkKey = "${config.baseUrl}|${config.model}"
        var result = post(config, "/chat/completions", body(withExtras = quirkKey !in rejectsExtras))
        if (result.code == 400 && quirkKey !in rejectsExtras) {
            // 호환 서버마다 받는 옵션이 다르다. 부가 옵션 때문일 수 있으니 빼고 한 번 더 보낸다.
            val plain = post(config, "/chat/completions", body(withExtras = false))
            if (plain.ok) rejectsExtras += quirkKey
            result = plain
        }
        val root = parseOrThrow(config, result)
        val content = root.path("choices").first()?.path("message")?.path("content")
        return when (content) {
            is JsonPrimitive -> content.contentOrNull.orEmpty()
            is JsonArray -> content.joinToString("") { it.path("text").stringOrNull().orEmpty() }
            else -> ""
        }
    }

    private suspend fun responses(config: LlmConfig, system: String, user: String, image: String?): String {
        val body = buildJsonObject {
            put("model", config.model)
            // 서버에 대화 기록을 남기지 않는다(xAI 문서 권고 — 남기면 그림 요청이 실패할 수 있다)
            put("store", false)
            putJsonArray("input") {
                addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject { put("type", "input_text"); put("text", user) }
                        if (image != null) addJsonObject {
                            put("type", "input_image")
                            put("image_url", "data:image/jpeg;base64,$image")
                            put("detail", "high")
                        }
                    }
                }
            }
        }
        val root = parseOrThrow(config, post(config, "/responses", body))
        val fromItems = (root.path("output") as? JsonArray).orEmpty()
            .filter { it.path("type").stringOrNull() == "message" }
            .flatMap { (it.path("content") as? JsonArray).orEmpty() }
            .filter { it.path("type").stringOrNull() == "output_text" }
            .joinToString("") { it.path("text").stringOrNull().orEmpty() }
        return fromItems.ifBlank { root.path("output_text").stringOrNull().orEmpty() }
    }

    private suspend fun anthropic(config: LlmConfig, system: String, user: String, image: String?): String {
        val body = buildJsonObject {
            put("model", config.model)
            put("max_tokens", ANTHROPIC_MAX_TOKENS)
            put("system", system)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        if (image != null) addJsonObject {
                            put("type", "image")
                            putJsonObject("source") {
                                put("type", "base64"); put("media_type", "image/jpeg"); put("data", image)
                            }
                        }
                        addJsonObject { put("type", "text"); put("text", user) }
                    }
                }
            }
        }
        val root = parseOrThrow(config, post(config, "/messages", body))
        return (root.path("content") as? JsonArray).orEmpty()
            .filter { it.path("type").stringOrNull() == "text" }
            .joinToString("") { it.path("text").stringOrNull().orEmpty() }
    }

    /** 이 키로 쓸 수 있는 대화 모델 목록. 그림 입력 여부는 서버가 알려 줄 때만 채운다. */
    suspend fun listModels(config: LlmConfig): List<ModelInfo> {
        // xAI는 /language-models 가 입력 종류(그림)를 함께 준다
        val path = when {
            config.provider.id == "xai" -> "/language-models"
            config.provider.wire == Wire.ANTHROPIC -> "/models?limit=1000"
            else -> "/models"
        }
        val result = try {
            http.newCall(request(config, path).get().build()).await()
        } catch (e: IOException) {
            throw LlmException(describeNetworkError(e))
        }
        val root = parseOrThrow(config, result)
        val items = (root.path("data") ?: root.path("models")) as? JsonArray ?: return emptyList()
        return items.mapNotNull { item ->
            // Gemini는 "models/gemini-..." 꼴로 주기도 한다
            val id = item.path("id").stringOrNull()?.removePrefix("models/") ?: return@mapNotNull null
            if (NOT_CHAT_MODEL.containsMatchIn(id)) return@mapNotNull null
            val modalities = (item.path("input_modalities") ?: item.path("architecture")?.path("input_modalities")) as? JsonArray
            ModelInfo(id, vision = modalities?.any { it.stringOrNull() == "image" })
        }.distinctBy { it.id }
    }

    private fun request(config: LlmConfig, path: String): Request.Builder {
        val builder = Request.Builder().url(config.baseUrl + path)
        if (config.provider.wire == Wire.ANTHROPIC) {
            builder.header("x-api-key", config.apiKey).header("anthropic-version", ANTHROPIC_VERSION)
        } else if (config.apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer ${config.apiKey}")
        }
        return builder
    }

    private suspend fun post(config: LlmConfig, path: String, body: JsonObject): HttpResult =
        http.newCall(request(config, path).post(body.toString().toRequestBody(JSON_MEDIA)).build()).await()

    private fun parseOrThrow(config: LlmConfig, result: HttpResult): JsonElement {
        val parsed = runCatching { json.parseToJsonElement(result.text) }.getOrNull()
        if (!result.ok) throw LlmException(describeHttpError(config, result.code, parsed), result.code)
        return parsed ?: throw LlmException("서버 응답을 읽을 수 없어요. 주소가 맞는지 확인해 주세요.")
    }

    private fun describeHttpError(config: LlmConfig, code: Int, body: JsonElement?): String {
        // 오류 본문은 {"error":{"message":..}} 가 흔하고, Gemini는 그걸 배열로 감싸 주기도 한다
        val root = if (body is JsonArray) body.firstOrNull() else body
        val error = root?.path("error")
        val detail = (error?.path("message")?.stringOrNull() ?: error?.stringOrNull() ?: root?.path("message")?.stringOrNull())
            ?.trim()?.take(160)
        val summary = when (code) {
            401, 403 -> "API 키가 올바르지 않거나 권한이 없어요."
            402 -> "${config.provider.name} 크레딧이 부족해요."
            404 -> "모델(${config.model})이나 주소를 찾을 수 없어요."
            429 -> "요청 한도를 넘었어요. 잠시 뒤에 다시 해 주세요."
            in 500..599 -> "${config.provider.name} 서버가 응답하지 않아요. 잠시 뒤에 다시 해 주세요."
            else -> "요청이 거절됐어요($code)."
        }
        return if (detail.isNullOrBlank()) summary else "$summary\n$detail"
    }

    private fun describeNetworkError(e: IOException): String = when (e) {
        is UnknownHostException -> "서버에 연결할 수 없어요. 인터넷 연결을 확인해 주세요."
        is SocketTimeoutException -> "응답이 너무 오래 걸려요. 잠시 뒤에 다시 해 주세요."
        else -> "연결이 끊겼어요. 다시 시도해 주세요."
    }
}

private fun JsonElement?.path(key: String): JsonElement? = (this as? JsonObject)?.get(key)
private fun JsonElement?.first(): JsonElement? = (this as? JsonArray)?.firstOrNull()
private fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
