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
 * 모델의 답. byId는 "기기가 찾아 번호를 붙여 보낸 글 덩이"의 번역(번호 → 번역, 번역하지 말 것은 빈 글),
 * located는 모델이 위치까지 직접 알려 준 글(기기가 못 찾은 것).
 */
class Answer(val byId: Map<Int, String>, val located: List<TileBubble>)

/**
 * 모델의 답을 읽는다. 프롬프트가 요구하는 모양은
 *   {"items":[{"id":1,"dst":".."}], "extra":[{"box":[ymin,xmin,ymax,xmax],"dst":".."}]}
 * 이지만 모델마다 조금씩 어긴다 — 코드 블록으로 감싸거나, 배열만 주거나, 좌표를 0~1000이 아니라 픽셀이나 0~1로 준다.
 * 그런 차이는 여기서 흡수하고, 아예 JSON이 아니면 BubbleFormatException.
 * 번호(id)가 있는 항목은 byId로, 번호 없이 상자(box)가 있는 항목은 어느 배열에 있든 located로 간다.
 */
fun parseAnswer(raw: String, tileWidth: Int, tileHeight: Int): Answer {
    val root = extractJson(raw) ?: throw BubbleFormatException()
    val entries: List<JsonElement> = when (root) {
        is JsonArray -> root
        is JsonObject -> {
            val arrays = root.values.filterIsInstance<JsonArray>()
            if (arrays.isEmpty()) throw BubbleFormatException()
            arrays.flatten()
        }
        else -> throw BubbleFormatException()
    }

    val byId = HashMap<Int, String>()
    val candidates = ArrayList<Pair<List<Float>, String>>()
    for (entry in entries) {
        val obj = entry as? JsonObject ?: continue
        val text = TEXT_KEYS.firstNotNullOfOrNull { (obj[it] as? JsonPrimitive)?.contentOrNull }?.trim().orEmpty()
        val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        if (id != null) {
            byId[id] = text
            continue
        }
        val box = BOX_KEYS.firstNotNullOfOrNull { obj[it] as? JsonArray }?.map { (it as? JsonPrimitive)?.floatOrNull }
        if (text.isNotEmpty() && box != null && box.size == 4 && box.all { it != null }) candidates += box.filterNotNull() to text
    }

    // 좌표 단위는 답 전체를 보고 정한다(상자 하나만 보면 구석의 작은 상자를 잘못 읽는다).
    val largest = candidates.maxOfOrNull { (box) -> box.max() } ?: return Answer(byId, emptyList())
    val (scaleY, scaleX) = when {
        largest <= 1f -> 1f to 1f
        largest <= 1000f -> 1000f to 1000f
        else -> tileHeight.toFloat() to tileWidth.toFloat()
    }
    val located = candidates.mapNotNull { (box, text) ->
        val top = (minOf(box[0], box[2]) / scaleY).coerceIn(0f, 1f)
        val bottom = (maxOf(box[0], box[2]) / scaleY).coerceIn(0f, 1f)
        val left = (minOf(box[1], box[3]) / scaleX).coerceIn(0f, 1f)
        val right = (maxOf(box[1], box[3]) / scaleX).coerceIn(0f, 1f)
        if (right - left < MIN_BOX_SIDE || bottom - top < MIN_BOX_SIDE) null
        else TileBubble(left, top, right, bottom, text)
    }
    return Answer(byId, located)
}

/** 위치까지 답한 글만 필요할 때 */
fun parseBubbles(raw: String, tileWidth: Int, tileHeight: Int): List<TileBubble> = parseAnswer(raw, tileWidth, tileHeight).located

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
