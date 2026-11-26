package com.kanenashitogeari.nekots.translate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

/** 모델이 찾은 글 한 덩이. 좌표는 보낸 그림 조각 안에서의 비율(0~1). */
data class TileBubble(val left: Float, val top: Float, val right: Float, val bottom: Float, val text: String)

class BubbleFormatException : Exception("모델이 약속한 형식으로 답하지 않았어요. 다른 모델로 바꿔 보세요.")

private val json = Json { ignoreUnknownKeys = true; isLenient = true }
private val TEXT_KEYS = listOf("dst", "translation", "translated", "text")
private val BOX_KEYS = listOf("box", "box_2d", "bbox")
private const val MIN_BOX_SIDE = 0.004f

/**
 * 모델의 답에서 말풍선 목록을 꺼낸다. 프롬프트는 {"items":[{"box":[ymin,xmin,ymax,xmax],"dst":".."}]} 를 요구하지만
 * 모델마다 조금씩 어긴다 — 코드 블록으로 감싸거나, 배열만 주거나, 좌표를 0~1000이 아니라 픽셀이나 0~1로 준다.
 * 그런 차이는 여기서 흡수하고, 아예 JSON이 아니면 BubbleFormatException.
 */
fun parseBubbles(raw: String, tileWidth: Int, tileHeight: Int): List<TileBubble> {
    val root = extractJson(raw) ?: throw BubbleFormatException()
    val items: JsonArray = when (root) {
        is JsonArray -> root
        is JsonObject -> (root["items"] as? JsonArray) ?: root.values.firstNotNullOfOrNull { it as? JsonArray }
            ?: throw BubbleFormatException()
        else -> throw BubbleFormatException()
    }

    val candidates = items.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val text = TEXT_KEYS.firstNotNullOfOrNull { (obj[it] as? JsonPrimitive)?.contentOrNull }?.trim()
        val box = BOX_KEYS.firstNotNullOfOrNull { obj[it] as? JsonArray }
            ?.map { (it as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null }
        if (text.isNullOrEmpty() || box == null || box.size != 4) null else box to text
    }

    // 좌표 단위는 답 전체를 보고 정한다(상자 하나만 보면 구석의 작은 상자를 잘못 읽는다).
    val largest = candidates.maxOfOrNull { (box) -> box.max() } ?: return emptyList()
    val (scaleY, scaleX) = when {
        largest <= 1f -> 1f to 1f
        largest <= 1000f -> 1000f to 1000f
        else -> tileHeight.toFloat() to tileWidth.toFloat()
    }

    return candidates.mapNotNull { (box, text) ->
        val top = (minOf(box[0], box[2]) / scaleY).coerceIn(0f, 1f)
        val bottom = (maxOf(box[0], box[2]) / scaleY).coerceIn(0f, 1f)
        val left = (minOf(box[1], box[3]) / scaleX).coerceIn(0f, 1f)
        val right = (maxOf(box[1], box[3]) / scaleX).coerceIn(0f, 1f)
        if (right - left < MIN_BOX_SIDE || bottom - top < MIN_BOX_SIDE) null
        else TileBubble(left, top, right, bottom, text)
    }
}

private fun extractJson(raw: String): JsonElement? {
    val text = raw.trim()
    fun tryParse(candidate: String) = runCatching { json.parseToJsonElement(candidate) }.getOrNull()
        ?.takeIf { it is JsonObject || it is JsonArray }

    tryParse(text)?.let { return it }
    // 앞뒤에 설명이나 ``` 가 붙은 경우: 바깥쪽 괄호 쌍만 잘라 본다
    for ((open, close) in listOf('{' to '}', '[' to ']')) {
        val start = text.indexOf(open)
        val end = text.lastIndexOf(close)
        if (start in 0 until end) tryParse(text.substring(start, end + 1))?.let { return it }
    }
    return null
}
