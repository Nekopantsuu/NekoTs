package com.kanenashitogeari.nekots.translate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** 검출 모델이 찾은 글줄 하나(그림의 픽셀). score는 그 자리가 글일 확률의 평균. */
data class TextLine(val left: Int, val top: Int, val right: Int, val bottom: Int, val score: Float)

/**
 * 그림에서 글줄의 "위치"만 찾는 보조 검출기(PP-OCRv5 mobile det, Apache-2.0). 글자를 읽지는 않는다.
 *
 * 주 인식기(ML Kit)는 위치와 글자를 함께 주지만 가끔 대사를 통째로 놓친다. 그건 그림을 키워 넘겨도 나아지지 않는다
 * (인식기가 받은 그림을 일정한 크기로 맞춰서 본다). 이 모델은 다른 방식으로 글을 찾으므로 놓치는 자리가 다르다 —
 * 여기서만 잡힌 자리를 작게 떼어 주 인식기로 다시 읽힌다(작은 조각은 주 인식기도 잘 읽는다).
 * 이 모델의 답은 "후보"로만 쓴다: 집중선 같은 무늬도 글이라 하므로, 글로 치는 것은 다시 읽어서 글자가 나온 자리뿐이다.
 *
 * 모델을 못 띄우면 detect는 빈 목록을 준다(번역은 보조 검출 없이 그대로 돈다).
 */
class TextDetector(private val context: Context) {
    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private val session: OrtSession? by lazy {
        runCatching {
            val model = context.assets.open(MODEL_ASSET).use { it.readBytes() }
            environment.createSession(model, OrtSession.SessionOptions().apply { setIntraOpNumThreads(THREADS) })
        }.onFailure { Log.w("NekoTs", "보조 검출 모델을 띄우지 못함", it) }.getOrNull()
    }

    /** 한 번에 한 장씩만 부를 것(부르는 쪽인 Ocr가 차례를 지킨다). */
    fun detect(image: Bitmap): List<TextLine> {
        val session = session ?: return emptyList()
        // 모델은 가로세로가 32의 배수인 그림을 받는다. 원래 크기에 가장 가까운 배수로 맞춘다.
        val width = ((image.width / 32f).roundToInt() * 32).coerceAtLeast(32)
        val height = ((image.height / 32f).roundToInt() * 32).coerceAtLeast(32)
        val scaled = if (width == image.width && height == image.height) image else Bitmap.createScaledBitmap(image, width, height, true)
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)

        // 모델이 배운 입력 꼴: 파랑·초록·빨강 순서의 면 셋, 값은 (0~1 - 평균) / 표준편차
        val area = width * height
        val input = ByteBuffer.allocateDirect(area * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (channel in 0 until 3) {
            val shift = channel * 8   // 0: 파랑, 8: 초록, 16: 빨강
            val mean = MEAN[channel]
            val std = STD[channel]
            for (i in 0 until area) input.put(((pixels[i] shr shift) and 0xFF) / 255f / std - mean / std)
        }
        input.rewind()

        return runCatching {
            OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, height.toLong(), width.toLong())).use { tensor ->
                session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                    val map = FloatArray(area)
                    (result[0] as OnnxTensor).floatBuffer.get(map)
                    linesFromMap(map, width, height, image.width.toFloat() / width, image.height.toFloat() / height)
                }
            }
        }.onFailure { Log.w("NekoTs", "보조 검출 실패", it) }.getOrDefault(emptyList())
    }

    private companion object {
        const val MODEL_ASSET = "text_det.onnx"
        const val THREADS = 4
        // 모델과 함께 배포된 설정(inference.yml)의 값. 순서는 파랑·초록·빨강.
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}

// 모델 출력(자리마다 "글일 확률")에서 글줄을 고르는 기준 — 모델과 함께 배포된 설정의 값
private const val TEXT_PROBABILITY = 0.3f
private const val MIN_LINE_SCORE = 0.6f
// 모델은 글줄을 실제보다 가늘게 칠한다(이웃한 줄과 붙지 않게). 넓이 × 이 값 ÷ 둘레만큼 사방으로 넓히면 실제 글줄 크기가 된다.
private const val UNCLIP_RATIO = 1.5f
private const val MIN_LINE_PX = 3

/**
 * 확률 지도에서 글줄 상자를 뽑는다: 기준을 넘는 점들이 이어진 덩어리마다 하나. scaleX·scaleY는 지도 좌표를 그림 좌표로 바꾸는 배율.
 * 글줄이 기울어 있어도 반듯한 네모로 감싼다 — 여기서는 "그 근처에 글이 있다"만 알면 된다.
 */
fun linesFromMap(map: FloatArray, width: Int, height: Int, scaleX: Float, scaleY: Float): List<TextLine> {
    val seen = BooleanArray(map.size)
    val stack = IntArray(map.size)
    val lines = ArrayList<TextLine>()
    for (start in map.indices) {
        if (seen[start] || map[start] <= TEXT_PROBABILITY) continue
        var left = width; var right = -1; var top = height; var bottom = -1
        var sum = 0f; var count = 0
        var size = 0
        stack[size++] = start; seen[start] = true
        while (size > 0) {
            val index = stack[--size]
            val x = index % width; val y = index / width
            if (x < left) left = x; if (x > right) right = x
            if (y < top) top = y; if (y > bottom) bottom = y
            sum += map[index]; count++
            if (x > 0 && !seen[index - 1] && map[index - 1] > TEXT_PROBABILITY) { seen[index - 1] = true; stack[size++] = index - 1 }
            if (x < width - 1 && !seen[index + 1] && map[index + 1] > TEXT_PROBABILITY) { seen[index + 1] = true; stack[size++] = index + 1 }
            if (y > 0 && !seen[index - width] && map[index - width] > TEXT_PROBABILITY) { seen[index - width] = true; stack[size++] = index - width }
            if (y < height - 1 && !seen[index + width] && map[index + width] > TEXT_PROBABILITY) { seen[index + width] = true; stack[size++] = index + width }
        }
        val boxWidth = right - left + 1
        val boxHeight = bottom - top + 1
        val score = sum / count
        if (score < MIN_LINE_SCORE || boxWidth < MIN_LINE_PX || boxHeight < MIN_LINE_PX) continue
        val grow = boxWidth.toFloat() * boxHeight * UNCLIP_RATIO / (2f * (boxWidth + boxHeight))
        lines += TextLine(
            ((left - grow) * scaleX).toInt().coerceAtLeast(0), ((top - grow) * scaleY).toInt().coerceAtLeast(0),
            ((right + 1 + grow) * scaleX).toInt().coerceAtMost((width * scaleX).toInt() - 1),
            ((bottom + 1 + grow) * scaleY).toInt().coerceAtMost((height * scaleY).toInt() - 1),
            score,
        )
    }
    return lines
}

// 보조 검출에서 대사로 볼 글줄의 높이 상한(그림 가로 대비). 이보다 큰 글씨는 대개 그림에 그려 넣은 효과음이고,
// 그런 큰 글씨의 대사를 주 인식기가 놓치는 일은 없다.
private const val MAX_MISSED_LINE_HEIGHT = 0.06f
// 주 인식기가 찾은 덩이와 이만큼(자기 넓이 대비) 겹치면 이미 찾은 글이다
private const val ALREADY_FOUND_OVERLAP = 0.3f
// 한 그림에서 다시 읽어 볼 자리의 수 상한(확률이 높은 것부터) — 그림의 무늬를 글로 본 것까지 다 읽느라 느려지지 않게
private const val MAX_MISSED_PLACES = 6

/**
 * 보조 검출이 찾은 글줄 가운데 주 인식기가 놓친 자리를 고른다: 대사 크기의 줄만 남겨 한 말풍선의 줄끼리 묶고,
 * 주 인식기가 이미 찾은 덩이와 겹치는 묶음은 뺀다. 돌려주는 덩이의 text는 비어 있다(아직 읽지 않았다).
 */
fun missedPlaces(lines: List<TextLine>, found: List<OcrBlock>, imageWidth: Int): List<OcrBlock> {
    val maxHeight = (imageWidth * MAX_MISSED_LINE_HEIGHT).toInt()
    val dialogue = lines.filter { it.bottom - it.top <= maxHeight }
    // 묶을 때 글자 크기를 견주도록(mergeBlocks) 글자가 있는 덩이인 척한다
    val places = mergeBlocks(dialogue.map { OcrBlock(it.left, it.top, it.right, it.bottom, "x", (it.bottom - it.top).coerceAtLeast(1)) })
    /** 그 자리에 든 글줄 가운데 가장 높은 확률 */
    fun scoreOf(place: OcrBlock) = dialogue
        .filter { (it.left + it.right) / 2 in place.left..place.right && (it.top + it.bottom) / 2 in place.top..place.bottom }
        .maxOfOrNull { it.score } ?: 0f
    return places
        .filter { place ->
            val area = (place.right - place.left).toLong() * (place.bottom - place.top)
            found.none { block ->
                val overlapX = minOf(place.right, block.right) - maxOf(place.left, block.left)
                val overlapY = minOf(place.bottom, block.bottom) - maxOf(place.top, block.top)
                overlapX > 0 && overlapY > 0 && overlapX.toLong() * overlapY >= area * ALREADY_FOUND_OVERLAP
            }
        }
        .sortedByDescending(::scoreOf)
        .take(MAX_MISSED_PLACES)
        .map { it.copy(text = "") }
}
