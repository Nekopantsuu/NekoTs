package com.kanenashitogeari.nekots.translate

import android.graphics.Bitmap
import android.graphics.Color
import com.kanenashitogeari.nekots.llm.Lang
import com.kanenashitogeari.nekots.llm.LlmClient
import com.kanenashitogeari.nekots.llm.LlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * 그림 위에 덮을 번역 한 덩이. 위치는 그림 전체에 대한 비율(0~1), 색은 "#rrggbb".
 * 필드 이름이 짧은 건 이 값이 그대로 페이지 스크립트(neko.js)로 넘어가기 때문이다.
 */
@Serializable
data class Bubble(val x: Float, val y: Float, val w: Float, val h: Float, val t: String, val bg: String, val fg: String)

// 모델에 보내는 조각의 가로 상한. 이보다 크면 줄인다 — 더 키워도 모델이 어차피 줄여서 본다.
private const val MAX_TILE_WIDTH = 1280
private const val JPEG_QUALITY = 85
// 동시에 보내는 번역 요청 수. 너무 많으면 한도(429)에 걸리고, 하나씩이면 스크롤을 못 따라간다.
private const val CONCURRENT_REQUESTS = 3
// 배경색을 재려고 상자 테두리를 따라 찍는 점 수(한 변)
private const val SAMPLES_PER_SIDE = 8

private const val USER_PROMPT = "Translate the text in this image. Answer with the JSON object only."

private fun systemPrompt(lang: Lang) = """
You translate manga, manhwa and webtoon pages into ${lang.promptName}.

Find every piece of readable text in the image: speech bubbles, thought bubbles, narration boxes, sound effects, signs and handwritten notes.

Answer with ONLY a JSON object in this exact shape:
{"items":[{"box":[ymin,xmin,ymax,xmax],"dst":"translated text"}]}

Rules:
- "box" is the bounding box of the whole text block, as integers normalized to 0-1000 (y relative to image height, x relative to image width). Make it cover all of the original text of that block.
- One item per bubble or text block. Join the lines of one bubble into one item. Keep natural reading order.
- "dst" is the ${lang.promptName} translation only. Translate as natural spoken dialogue, keep each speaker's tone, and keep names consistent. No notes, no romanization, no original text.
- Skip text that is already in ${lang.promptName}, page numbers, watermarks and site addresses.
- If the image has no text to translate, answer {"items":[]}.
""".trimIndent()

class Translator(private val llm: LlmClient, private val cache: TranslationCache) {
    private val requestSlots = Semaphore(CONCURRENT_REQUESTS)

    /**
     * 그림 한 장을 번역한다. 긴 그림은 조각내어 보내고, 조각이 끝나는 대로 onPart로 넘긴다
     * (다 끝날 때까지 기다리게 하지 않는다). imageKey는 같은 그림을 알아보는 값(주소 등).
     */
    suspend fun translate(
        config: LlmConfig,
        lang: Lang,
        image: Bitmap,
        imageKey: String,
        useCache: Boolean,
        onPart: suspend (List<Bubble>) -> Unit,
    ) {
        val cacheKey = cache.keyOf(imageKey, config, lang)
        if (useCache) cache.read(cacheKey)?.let { onPart(it); return }

        val tiles = withContext(Dispatchers.Default) {
            planTiles(image.width, image.height) { y -> rowBusyness(image, y) }
        }
        val all = coroutineScope {
            tiles.map { rows ->
                async {
                    val bubbles = requestSlots.withPermit { translateTile(config, lang, image, rows) }
                    if (bubbles.isNotEmpty()) onPart(bubbles)
                    bubbles
                }
            }.awaitAll().flatten()
        }
        cache.write(cacheKey, all)
    }

    private suspend fun translateTile(config: LlmConfig, lang: Lang, image: Bitmap, rows: IntRange): List<Bubble> {
        val tileHeight = rows.last - rows.first + 1
        var sentWidth = image.width
        var sentHeight = tileHeight
        val jpeg = withContext(Dispatchers.Default) {
            val cropped = Bitmap.createBitmap(image, 0, rows.first, image.width, tileHeight)
            val scale = MAX_TILE_WIDTH.toFloat() / image.width
            val sent =
                if (scale >= 1f) cropped
                else Bitmap.createScaledBitmap(cropped, MAX_TILE_WIDTH, (tileHeight * scale).roundToInt().coerceAtLeast(1), true)
            sentWidth = sent.width
            sentHeight = sent.height
            ByteArrayOutputStream().also { sent.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        }

        val answer = llm.complete(config, systemPrompt(lang), USER_PROMPT, jpeg)

        return withContext(Dispatchers.Default) {
            parseBubbles(answer, sentWidth, sentHeight).map { found ->
                // 조각 안의 비율 → 원본 그림의 픽셀
                val left = (found.left * image.width).roundToInt()
                val right = (found.right * image.width).roundToInt()
                val top = rows.first + (found.top * tileHeight).roundToInt()
                val bottom = rows.first + (found.bottom * tileHeight).roundToInt()
                val background = backgroundColor(image, left, top, right, bottom)
                Bubble(
                    x = left.toFloat() / image.width,
                    y = top.toFloat() / image.height,
                    w = (right - left).toFloat() / image.width,
                    h = (bottom - top).toFloat() / image.height,
                    t = found.text,
                    bg = hex(background),
                    // 흰 말풍선엔 검은 글씨, 검은 내레이션 상자엔 흰 글씨
                    fg = if (luminance(background) > 140) "#161412" else "#ffffff",
                )
            }
        }
    }
}

/** 가로줄 하나의 복잡도: 띄엄띄엄 찍은 점들의 가장 밝은 값과 어두운 값의 차이. 단색 여백이면 0. */
private fun rowBusyness(image: Bitmap, y: Int): Int {
    val step = (image.width / 64).coerceAtLeast(1)
    var darkest = 255
    var brightest = 0
    var x = 0
    while (x < image.width) {
        val value = luminance(image.getPixel(x, y))
        if (value < darkest) darkest = value
        if (value > brightest) brightest = value
        x += step
    }
    return brightest - darkest
}

/**
 * 글 상자의 배경색. 상자 테두리를 따라 점을 찍어 채널별 중앙값을 쓴다 —
 * 테두리는 대개 말풍선 안쪽 여백이고, 글자나 선에 걸린 점 몇 개는 중앙값이 걸러 낸다.
 */
private fun backgroundColor(image: Bitmap, left: Int, top: Int, right: Int, bottom: Int): Int {
    val l = left.coerceIn(0, image.width - 1)
    val r = right.coerceIn(l, image.width - 1)
    val t = top.coerceIn(0, image.height - 1)
    val b = bottom.coerceIn(t, image.height - 1)
    val pixels = ArrayList<Int>(SAMPLES_PER_SIDE * 4)
    for (i in 0 until SAMPLES_PER_SIDE) {
        val x = l + (r - l) * i / (SAMPLES_PER_SIDE - 1)
        val y = t + (b - t) * i / (SAMPLES_PER_SIDE - 1)
        pixels += image.getPixel(x, t)
        pixels += image.getPixel(x, b)
        pixels += image.getPixel(l, y)
        pixels += image.getPixel(r, y)
    }
    fun median(channel: (Int) -> Int) = pixels.map(channel).sorted()[pixels.size / 2]
    return Color.rgb(median(Color::red), median(Color::green), median(Color::blue))
}

private fun luminance(color: Int): Int =
    (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000

private fun hex(color: Int): String = "#%06x".format(color and 0xFFFFFF)
