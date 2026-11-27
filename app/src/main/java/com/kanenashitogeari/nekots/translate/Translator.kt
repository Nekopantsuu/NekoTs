package com.kanenashitogeari.nekots.translate

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.kanenashitogeari.nekots.llm.Lang
import com.kanenashitogeari.nekots.llm.LlmClient
import com.kanenashitogeari.nekots.llm.LlmConfig
import com.kanenashitogeari.nekots.llm.LlmException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 그림 위에 덮을 번역 한 덩이. 위치는 그림 전체에 대한 비율(0~1), 색은 "#rrggbb".
 *   x,y,w,h  번역 글을 놓을 자리
 *   bg       덮을 색
 *   img      바탕이 한 색이 아닐 때(그러데이션 말풍선) 덮개에 깔 작은 그림(data URL). 늘여서 깔면 바탕과 이어져 보인다
 *   q        자리의 믿을 만한 정도
 *   cover    원문을 지울 모양(말풍선 안쪽을 두르는 다각형 [x0,y0,x1,y1,...]). 말풍선을 못 찾았으면 비어 있고,
 *            그때는 x,y,w,h가 모델이 준 상자 그대로다.
 *   src      기기가 읽은 원문(틀린 글자가 섞여 있다). 화면에는 쓰지 않고, 뒤 장면을 번역할 때 문맥으로 보낸다
 * 필드 이름이 짧은 건 이 값이 그대로 페이지 스크립트(neko.js)로 넘어가기 때문이다.
 */
@Serializable
data class Bubble(
    val x: Float, val y: Float, val w: Float, val h: Float,
    val t: String, val bg: String, val fg: String,
    val cover: List<Float> = emptyList(),
    /** 바탕이 한 색이 아닐 때 덮개에 깔 색 모눈 그림(PNG data URL). 한 색이면 빈 글. */
    val img: String = "",
    /**
     * 자리를 얼마나 믿을 만한가(클수록 믿을 만하다): 기기가 찾은 글 덩이의 말풍선 4, 그 덩이의 상자 없는 글·상자 그대로 3,
     * 모델이 짐작한 자리에서 찾은 것 2, 옮겨서 찾은 말풍선 1, 모델의 상자 그대로 0.
     * 같은 대사가 두 번 그려졌을 때 페이지 스크립트가 낮은 쪽을 지운다.
     */
    val q: Int = 0,
    val src: String = "",
)

/** 문맥으로 보내는 대사 한 줄. translation이 비어 있으면 아직 번역이 끝나지 않은 줄이다(원문만 안다). */
data class StoryLine(val source: String, val translation: String)

/**
 * 읽고 있는 이야기의 앞부분. 그림을 한 장씩 따로 번역하면 이름·말투가 장마다 달라지고 여러 말풍선에 걸친 문장이
 * 끊기므로, 그 그림보다 앞에 놓인 대사 몇 줄을 "원문 ⇒ 번역" 짝으로 요청에 함께 보낸다(짝으로 보내야 모델이
 * 이름과 호칭을 앞에서 어떻게 옮겼는지 그대로 따라 쓴다).
 *
 * 여러 장을 동시에 번역하므로 끝나는 순서가 읽는 순서와 다르다. 그래서 줄을 페이지 안의 위치(order)로 간직하고,
 * 요청할 때는 "이 그림보다 위에 있는 것"만 골라 준다. 바로 앞 장이 아직 번역 중이면 번역은 없지만, 기기가 읽은
 * 원문은 이미 있다 — 그것만이라도 보내야 "방금 무슨 말이 오갔는지" 알고 대답하는 말투로 옮긴다
 * (첫 화면처럼 여러 장이 한꺼번에 시작될 때는 앞 번역이 하나도 없다).
 */
class StoryContext {
    /** 페이지 제목(작품·회차 이름). 모델이 등장인물과 분위기를 짐작하는 데 쓴다. */
    @Volatile
    var title: String = ""
    private val linesByOrder = TreeMap<Long, List<StoryLine>>()

    /** 번역을 보내기 전에: 기기가 읽은 원문을 먼저 올려 둔다. 그 자리에 이미 줄이 있으면(다시 번역하는 중) 그대로 둔다. */
    @Synchronized
    fun putSource(order: Long, sources: List<String>) {
        if (order in linesByOrder) return
        linesByOrder[order] = sources.map { StoryLine(tidy(it), "") }
    }

    @Synchronized
    fun put(order: Long, bubbles: List<Bubble>) {
        linesByOrder[order] = bubbles.map { StoryLine(tidy(it.src), tidy(it.t)) }
    }

    /** order보다 앞에 놓인 대사 중 가장 가까운 것들(읽는 순서) */
    @Synchronized
    fun before(order: Long): List<StoryLine> = linesByOrder.headMap(order).values.flatten().takeLast(MAX_LINES)

    /** 다음 화로 넘어갈 때: 앞 화의 끝 대사(번역이 끝난 것) 몇 줄만 "맨 앞"에 남긴다 */
    @Synchronized
    fun startNewPage() {
        val tail = linesByOrder.values.flatten().filter { it.translation.isNotEmpty() }.takeLast(CARRIED_LINES)
        linesByOrder.clear()
        if (tail.isNotEmpty()) linesByOrder[Long.MIN_VALUE] = tail
    }

    @Synchronized
    fun clear() = linesByOrder.clear()

    private fun tidy(text: String) = text.replace('\n', ' ').trim().take(MAX_LINE_CHARS)

    private companion object {
        const val MAX_LINES = 20
        const val CARRIED_LINES = 8
        const val MAX_LINE_CHARS = 160
    }
}

// 모델에 보내는 조각의 가로 상한. 이보다 크면 줄인다 — 더 키워도 모델이 어차피 줄여서 본다.
private const val MAX_TILE_WIDTH = 1280
private const val JPEG_QUALITY = 85
// 동시에 보내는 번역 요청 수. 많을수록 빨리 끝나지만 회사의 분당 한도(429)에 걸리기 쉽다 — 걸리면 잠깐 쉬었다 다시 보낸다.
private const val CONCURRENT_REQUESTS = 5
private const val RATE_LIMIT_RETRIES = 2
private const val RATE_LIMIT_WAIT_MS = 2500L
// 배경색을 재려고 상자 테두리를 따라 찍는 점 수(한 변)
private const val SAMPLES_PER_SIDE = 8
// 말풍선을 찾을 때 모델의 상자를 사방으로 이만큼(긴 변 대비) 넓힌 범위까지 본다. 못 찾으면 더 넓혀 다시 본다
// — 글은 짧은데 말풍선이 큰 경우("휴..." 한마디) 좁은 범위에서는 말풍선이 범위 밖으로 이어져 닫힌 영역으로 안 보인다.
private val SEARCH_GROWS = floatArrayOf(0.9f, 2.5f, 6f)
private const val MIN_SEARCH_GROW_PX = 24
// 찾는 범위가 이보다 넓으면(상자가 터무니없이 큼) 말풍선 찾기를 건너뛴다
private const val MAX_SEARCH_PIXELS = 4_000_000
// 말풍선 안에 글자가 이만큼은 있어야 "글이 든 말풍선"이다
private const val MIN_BUBBLE_INK = 0.008f
// 말풍선 안의 글자가 퍼진 범위는 글 상자의 이 배수(+ 여유 픽셀)를 넘지 않는다
private const val MAX_INK_SPREAD = 2.5f
private const val INK_SPREAD_SLACK_PX = 16
// 상자 자리에서 못 찾았을 때 옮겨 볼 거리(상자 너비·높이의 배수). 가까운 쪽부터 사방으로 넓혀 간다.
// 모델은 위아래로 더 크게 틀리는 편이라 세로를 더 멀리까지 본다.
private val NUDGES: List<Pair<Float, Float>> =
    listOf(-1f, -0.5f, 0f, 0.5f, 1f)
        .flatMap { dx -> listOf(-1.8f, -1.2f, -0.6f, 0f, 0.6f, 1.2f, 1.8f).map { dy -> dx to dy } }
        .filter { (dx, dy) -> dx != 0f || dy != 0f }
        .sortedBy { (dx, dy) -> dx * dx * 2f + dy * dy }
// 옮겨서 찾은 말풍선은 그 안의 글이 상자 너비·높이의 이만큼은 돼야 받아들인다.
// 모델은 글에 딱 맞는 상자보다 말풍선째 넉넉한 상자를 줄 때가 있어, 높이는 느슨하게 본다.
private const val MIN_NUDGED_INK_WIDTH = 0.3f
private const val MIN_NUDGED_INK_HEIGHT = 0.15f
// 상자 없는 글을 찾는 범위(상자 너비·높이의 배수)
private const val OPEN_TEXT_REACH_X = 1.0f
private const val OPEN_TEXT_REACH_Y = 1.7f
// 자리를 믿을 만한 정도(Bubble.q). 기기가 찾은 덩이에서 나온 자리가 모델이 짐작한 자리보다 높다.
private const val QUALITY_BUBBLE = 4
private const val QUALITY_OPEN_TEXT = 3
private const val QUALITY_GUESSED = 2
private const val QUALITY_NUDGED = 1
// 이보다 작은 글 덩이는 글이 아니라 잡티로 본다(픽셀)
private const val MIN_BLOCK_PX = 8
// 모델이 짐작한 자리를 다시 읽을 때 둘레로 떼어 내는 범위(상자 너비·높이의 배수)와, 떼어 낸 조각의 최소 크기
private const val REREAD_REACH_X = 0.6f
private const val REREAD_REACH_Y = 1.8f
private const val MIN_REREAD_PX = 24
// 짐작한 자리에서 못 찾았을 때 위아래로 옮겨 읽는 거리(상자 높이의 배수). 옮긴 범위가 처음 범위와 절반쯤 겹친다.
private const val REREAD_SHIFT_Y = 2.3f
// 옮겨 읽은 데서 찾은 덩이는 짐작한 상자와 크기가 이 범위 안이어야 같은 글로 본다(모델은 말풍선째 넉넉한 상자를 주기도 한다)
private const val REREAD_MIN_SIZE = 0.3f
private const val REREAD_MAX_SIZE = 2.8f
// 말풍선을 못 찾은 글 상자를 덮을 때 넓히는 한도(글줄 높이의 배수) — 줄 끝에 떨어진 마침표·말줄임표까지만
private const val COVER_GROW_X = 1.0f
private const val COVER_GROW_Y = 0.5f
// 번역 글을 놓을 빈자리를 찾을 때 넓히는 한도(덮개 너비·높이의 배수)
private const val ROOM_GROW_X = 0.5f
private const val ROOM_GROW_Y = 0.8f
private const val MIN_GROW_PX = 6
// 넓힐 때 가장자리 줄에서 바탕색이어야 하는 몫: 지울 범위는 느슨하게(점은 지나간다), 글 놓을 자리는 엄격하게(선에서 멈춘다)
private const val LENIENT_PLAIN = 0.9f
private const val STRICT_PLAIN = 0.97f
// 두 자리의 테두리가 이 픽셀 안에서 같으면 같은 말풍선으로 본다
private const val SAME_SPOT_PX = 6

// 기기가 읽은 글은 모델에게 "어느 덩이인지" 알려 줄 만큼만 보낸다
private const val MAX_LISTED_CHARS = 160

/** 그림과 함께 보내는 말: 앞 대사(있으면)와, 기기가 찾아 번호를 붙인 글 덩이 목록. */
internal fun userPrompt(lang: Lang, story: StoryContext?, order: Long, blocks: List<OcrBlock>): String = buildString {
    if (story != null) {
        val earlier = story.before(order)
        if (story.title.isNotBlank()) append("This page is from: ").append(story.title).append("\n\n")
        if (earlier.isNotEmpty()) {
            append("Dialogue that comes right before this image, oldest first, written as \"original => ${lang.promptName}\". ")
            append("Use the same names, forms of address, speech levels and tone, and let this image continue the conversation naturally. ")
            append("A line marked $PENDING_MARK is raw OCR text (it may contain mistakes or sound effects) — use it only to follow what was said. ")
            append("Do not repeat any of these lines in your answer.\n")
            earlier.forEach { line ->
                append("- ")
                when {
                    line.source.isEmpty() -> append(line.translation)
                    line.translation.isEmpty() -> append(line.source).append(" => ").append(PENDING_MARK)
                    else -> append(line.source).append(" => ").append(line.translation)
                }
                append('\n')
            }
            append('\n')
        }
    }
    if (blocks.isEmpty()) {
        append("Text blocks: (the OCR tool found none — put everything you find under \"extra\")\n\n")
    } else {
        append("Text blocks found by the OCR tool, in reading order (top to bottom):\n")
        blocks.forEachIndexed { index, block -> append(index + 1).append(": ").append(block.text.take(MAX_LISTED_CHARS)).append('\n') }
        append('\n')
    }
    append("Translate. Answer with the JSON object only.")
}

private const val PENDING_MARK = "(not translated yet)"

internal fun systemPrompt(lang: Lang) = """
You are a professional localizer of manga, manhwa and webtoons into ${lang.promptName}.

You get one image and a numbered list of text blocks that an OCR tool found in it. The OCR text often contains mistakes — look at the image to see what each block really says, and use the OCR text only to tell which block is which.

Answer with ONLY a JSON object in this exact shape:
{"items":[{"id":1,"dst":"translated text"}],"extra":[{"box":[ymin,xmin,ymax,xmax],"dst":"translated text"}]}

How to translate:
- First take in the whole image and the earlier dialogue: who is speaking to whom, how close they are, who is older or higher in rank, and the mood of the scene. Then write what that character would really say in ${lang.promptName}. Localize — do not translate word for word.
- The blocks are in reading order. A sentence often runs across several blocks or continues from the earlier dialogue. Make the blocks read as one connected conversation, and keep each part of the sentence in its own block.
- Keep every line about as short as the original, so it fits the same speech bubble.
- Keep each character's voice (rough, polite, shy, childish, old-fashioned) and keep stutters, trailing "...", shouting and emphasis, written the way ${lang.promptName} comics write them.
- Write personal names the way they sound; never translate them. Once a name, nickname or form of address appears in the earlier dialogue, use exactly that form every time.
- Thoughts and narration must read like thoughts and narration, not like speech.
${styleNotes(lang)}
Rules for "items":
- One entry for every listed block, with the same id.
- "dst" is the ${lang.promptName} text only. No notes, no romanization, no original text.
- Use "dst":"" for a block that must not be translated: sound effects and onomatopoeia drawn into the artwork (for example "WAFT", "BAM", "ドキドキ", "쾅"), watermarks, logos, site addresses, page numbers, and text that is already in ${lang.promptName}.

Rules for "extra":
- Only for dialogue, thoughts or narration that is clearly in the image but missing from the list. Never put sound effects here, and never repeat a listed block.
- "box" is the bounding box of the whole text block, as integers normalized to 0-1000 (y relative to image height, x relative to image width).
- Use "extra":[] when nothing is missing.
""".trimIndent()

/**
 * 번역할 언어에 맞춘 말투 지침. "자연스럽게"라고만 하면 모델은 원문 구조를 그대로 옮긴 번역투를 낸다 — 그 언어에서
 * 무엇이 어색한지(한국어의 "당신", 흔들리는 존댓말 등)를 짚어 줘야 한다. 지침은 그 언어로 적는다(말투까지 본보기가 된다).
 * 따로 적지 않은 언어는 공통 규칙만 쓴다.
 */
private fun styleNotes(lang: Lang): String = when (lang.promptName) {
    "Korean" -> """
- 한국 웹툰 대사처럼 입에 붙는 구어체로 쓴다. 번역투는 쓰지 않는다: "당신", "그/그녀", "나의/너의", "~하는 것이다", "~에 대해", "~를 가지고 있다", 굳이 없어도 되는 주어.
- 존댓말과 반말은 그림과 앞 대사에서 보이는 관계(나이, 지위, 친한 정도)로 정하고, 같은 두 사람 사이에서는 끝까지 바꾸지 않는다.
- 호칭은 한국에서 실제로 부르는 말로 쓴다(형, 누나, 선배, 사장님, 아저씨, 어르신 등). 이름을 부를 때도 "민수야", "민수 씨"처럼 관계에 맞는 꼴로 쓴다.
- 감탄사와 말끝은 한국어 식으로 살린다("어?", "에이", "~거든", "~잖아", "~네요"). 더듬는 말은 "저, 저는"처럼 쓴다.
- 속마음은 혼잣말 투("~네", "~겠지", "~인가")로, 내레이션은 담담한 서술체("~했다")로 쓴다.
"""
    "Japanese" -> """
- 日本の漫画のセリフらしい自然な話し言葉にする。直訳調は避ける。
- 一人称・二人称（俺/僕/私、お前/君/あなた）、語尾、敬語かタメ口かは人物の関係と性格で決め、同じ人物では最後まで変えない。
- 呼び方（〜さん、〜君、先輩、社長 など）は日本語で実際に使う形にする。
- 心の声はモノローグらしく、ナレーションは地の文らしく書く。
"""
    "English" -> """
- Write the way English-language comics are lettered: natural, contemporary spoken English with contractions. Avoid stiff, literal phrasing.
- Carry politeness and honorifics through word choice and tone; keep a title only when that is how the character is actually addressed.
"""
    "Simplified Chinese" -> """
- 用自然的口语来写，像中文漫画里的对白，避免翻译腔。
- 称呼、语气词（啊、呢、吧、嘛）和客气程度要符合人物关系，同一对人物之间前后保持一致。
"""
    "Traditional Chinese" -> """
- 用自然的口語來寫，像中文漫畫裡的對白，避免翻譯腔。
- 稱呼、語氣詞（啊、呢、吧、嘛）和客氣程度要符合人物關係，同一對人物之間前後保持一致。
"""
    else -> ""
}.trim().let { if (it.isEmpty()) "" else it + "\n" }

class Translator(private val llm: LlmClient, private val cache: TranslationCache, private val ocr: Ocr) {
    private val requestSlots = Semaphore(CONCURRENT_REQUESTS)

    /**
     * 그림 한 장을 번역한다. 긴 그림은 조각내어 보내고, 조각이 끝나는 대로 onPart로 넘긴다
     * (다 끝날 때까지 기다리게 하지 않는다). imageKey는 같은 그림을 알아보는 값(주소 등).
     * strip에 이웃에서 빌린 부분이 붙어 있으면, 대사의 가운데가 자기 그림 안에 있는 것만 맡는다(나머지는 이웃 몫).
     * story를 주면 이 그림(order = 페이지 안에서의 위치)보다 앞에 놓인 대사를 문맥으로 함께 보낸다.
     */
    suspend fun translate(
        config: LlmConfig,
        lang: Lang,
        script: Script,
        strip: Strip,
        imageKey: String,
        useCache: Boolean,
        story: StoryContext?,
        order: Long,
        onPart: suspend (List<Bubble>) -> Unit,
    ) {
        val cacheKey = cache.keyOf(imageKey, config, lang)
        if (useCache) cache.read(cacheKey)?.let { cached ->
            story?.put(order, cached)
            onPart(cached)
            return
        }

        val image = strip.image
        val tiles = withContext(Dispatchers.Default) {
            planTiles(image.width, image.height) { y -> rowBusyness(image, y) }
        }
        val all = coroutineScope {
            tiles.mapIndexed { index, rows ->
                async {
                    // 한 그림의 조각들은 order 뒤에 차례 번호를 붙여 구분한다
                    val tileOrder = order + index
                    val bubbles = requestSlots.withPermit { translateTile(config, lang, script, strip, rows, story, tileOrder) }
                    story?.put(tileOrder, bubbles)
                    if (bubbles.isNotEmpty()) onPart(bubbles)
                    bubbles
                }
            }.awaitAll().flatten()
        }
        cache.write(cacheKey, all)
    }

    private suspend fun translateTile(
        config: LlmConfig, lang: Lang, script: Script, strip: Strip, rows: IntRange, story: StoryContext?, order: Long,
    ): List<Bubble> {
        val image = strip.image
        val tileHeight = rows.last - rows.first + 1
        var sentWidth = image.width
        var sentHeight = tileHeight
        val cropped = withContext(Dispatchers.Default) { Bitmap.createBitmap(image, 0, rows.first, image.width, tileHeight) }
        // 글 덩이의 위치는 기기가 찾는다(원본 크기 그대로 읽는다 — 줄이면 작은 글씨를 놓친다). 좌표를 그림 전체 기준으로 옮겨 둔다.
        val ocrStarted = System.currentTimeMillis()
        val found = mergeBlocks(ocr.read(cropped, script))
            .filter { it.bottom - it.top >= MIN_BLOCK_PX && it.right - it.left >= MIN_BLOCK_PX }
            .sortedBy { it.top }
            .map { it.copy(top = it.top + rows.first, bottom = it.bottom + rows.first) }
        val jpeg = withContext(Dispatchers.Default) {
            val scale = MAX_TILE_WIDTH.toFloat() / image.width
            val sent =
                if (scale >= 1f) cropped
                else Bitmap.createScaledBitmap(cropped, MAX_TILE_WIDTH, (tileHeight * scale).roundToInt().coerceAtLeast(1), true)
            sentWidth = sent.width
            sentHeight = sent.height
            ByteArrayOutputStream().also { sent.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        }

        // 이 조각의 원문을 먼저 문맥에 올려 둔다 — 함께 번역 중인 아래 조각이 "바로 앞에서 무슨 말이 오갔는지" 볼 수 있게.
        // 이웃 그림에서 빌린 부분의 글은 그 이웃이 올린다.
        val ownRows = strip.ownTop until strip.ownTop + strip.ownHeight
        story?.putSource(order, found.filter { (it.top + it.bottom) / 2 in ownRows }.map { it.text })

        val llmStarted = System.currentTimeMillis()
        val answer = completeWithRetry(config, systemPrompt(lang), userPrompt(lang, story, order, found), jpeg)
        // 어디서 시간이 드는지 볼 수 있게 남긴다(내용은 남기지 않는다)
        Log.i(
            "NekoTs",
            "조각 ${image.width}x$tileHeight: 글자 인식 ${llmStarted - ocrStarted}ms(대기 포함, ${found.size}덩이), 번역 ${System.currentTimeMillis() - llmStarted}ms",
        )

        return withContext(Dispatchers.Default) {
            val parsed = parseAnswer(answer, sentWidth, sentHeight)

            // 1) 기기가 찾은 글 덩이: 위치를 믿을 수 있다. 번역이 빈 글이면 번역하지 않기로 한 것(효과음 등)이다.
            val listed = found.mapIndexedNotNull { index, block ->
                val text = parsed.byId[index + 1]?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                Box(
                    block.left.coerceIn(0, image.width - 1), block.top.coerceIn(0, image.height - 1),
                    block.right.coerceIn(0, image.width - 1), block.bottom.coerceIn(0, image.height - 1), text, block.lineHeight,
                    block.text,
                )
            }
            // 2) 기기가 못 찾아 모델이 위치까지 알려 준 글: 위치는 "대략"이다. 기기가 찾은 덩이와 겹치면 같은 글이므로 버린다.
            val guessed = parsed.located.map { item ->
                val l = (item.left * image.width).roundToInt().coerceIn(0, image.width - 1)
                val t = (rows.first + (item.top * tileHeight).roundToInt()).coerceIn(0, image.height - 1)
                Box(
                    l, t,
                    (item.right * image.width).roundToInt().coerceIn(l, image.width - 1),
                    (rows.first + (item.bottom * tileHeight).roundToInt()).coerceIn(t, image.height - 1),
                    item.text,
                )
            }.filter { guess ->
                val centerX = (guess.left + guess.right) / 2
                val centerY = (guess.top + guess.bottom) / 2
                found.none { centerX in it.left..it.right && centerY in it.top..it.bottom }
            }
            // 3) 짐작한 자리를 가까이서 다시 읽는다. 전체를 읽을 때 놓친 작은 글씨가 그 근처에서 잡히면, 그 자리는
            //    기기가 찾은 덩이와 똑같이 믿을 수 있다(모델의 상자는 한 덩이쯤 어긋나 있어도 된다).
            val reread = ArrayList<Box>()
            val stillGuessed = ArrayList<Box>()
            fun listed(block: OcrBlock) = found.any {
                (block.left + block.right) / 2 in it.left..it.right && (block.top + block.bottom) / 2 in it.top..it.bottom
            }
            for (guess in guessed) {
                val guessWidth = guess.right - guess.left
                val guessHeight = guess.bottom - guess.top
                // 먼저 짐작한 자리 둘레를, 거기 없으면 위아래로 한 칸씩 옮긴 자리를 읽는다. 모델의 상자는 크기는 대체로 맞고
                // 위치가 위아래로 크게(조각 높이의 10~20%) 어긋난다. 범위를 한 번에 넓혀 읽지 않는 까닭: 인식기는 받은 그림을
                // 일정한 크기로 맞춰서 보므로, 떼어 낸 조각이 작아야 글자가 크게 보인다.
                val block = readNear(image, guess, script, shiftY = 0) { true }
                    ?: listOf(-1, 1).mapNotNull { direction ->
                        readNear(image, guess, script, shiftY = direction * (guessHeight * REREAD_SHIFT_Y).toInt()) { candidate ->
                            // 옮겨 읽은 데서는 이미 번호를 붙여 보낸 덩이나 크기가 전혀 다른 글(다른 대사)은 받지 않는다
                            !listed(candidate) &&
                                candidate.right - candidate.left in (guessWidth * REREAD_MIN_SIZE).toInt()..(guessWidth * REREAD_MAX_SIZE).toInt() &&
                                candidate.bottom - candidate.top in (guessHeight * REREAD_MIN_SIZE).toInt()..(guessHeight * REREAD_MAX_SIZE).toInt()
                        }
                    }.minByOrNull { abs((it.top + it.bottom) / 2 - (guess.top + guess.bottom) / 2) }
                when {
                    block == null -> stillGuessed += guess
                    // 다시 읽어 보니 이미 번호를 붙여 보낸 덩이다 — 모델이 같은 글을 한 번 더 적은 것이므로 버린다
                    listed(block) -> Unit
                    else -> reread += Box(block.left, block.top, block.right, block.bottom, guess.text, block.lineHeight, block.text)
                }
            }
            val trustedCount = listed.size + reread.size
            val boxes = listed + reread + stillGuessed

            /*
             * 글 자리를 그림에서 찾는다.
             *   기기가 찾은 덩이: 그 자리의 말풍선(닫힌 영역) → 아니면 그 자리의 상자 없는 글 → 아니면 덩이의 상자 그대로.
             *   모델이 짐작한 자리: 같은 순서로 찾되, 못 찾으면 사방으로 조금씩 옮겨 주인 없는 말풍선을 찾는다
             *   (모델은 한 덩이 높이만큼 어긋나게 답하는 일이 잦다).
             */
            val spots = arrayOfNulls<Spot>(boxes.size)
            fun free(candidate: Spot) = spots.none { it != null && it.sameAs(candidate) }
            boxes.forEachIndexed { index, box ->
                val trusted = index < trustedCount
                spots[index] = bubbleAt(image, box.left, box.top, box.right, box.bottom)
                    // 짐작한 자리가 이미 다른 대사가 차지한 말풍선이면 같은 글을 두 번 쓰게 된다
                    ?.takeIf { trusted || free(it) }
                    ?.rated(if (trusted) QUALITY_BUBBLE else QUALITY_GUESSED)
            }
            boxes.forEachIndexed { index, box ->
                if (spots[index] != null) return@forEachIndexed
                val trusted = index < trustedCount
                spots[index] = openTextAt(image, box.left, box.top, box.right, box.bottom, exactBox = trusted)
                    ?.takeIf(::free)?.rated(if (trusted) QUALITY_OPEN_TEXT else QUALITY_GUESSED)
            }
            boxes.forEachIndexed { index, box ->
                // 옮겨서 찾기는 기기의 글자 인식이 이 그림에서 아무것도 못 찾았을 때만 쓴다(원문 언어가 안 맞는 경우 등).
                // 인식이 돌고 있으면 진짜 글은 대부분 이미 잡혔고, 남은 짐작을 옮겨 가며 맞추면 엉뚱한 면에 붙기 쉽다.
                if (spots[index] != null || index < trustedCount || found.isNotEmpty()) return@forEachIndexed
                val width = box.right - box.left
                val height = box.bottom - box.top
                spots[index] = NUDGES.firstNotNullOfOrNull { (dx, dy) ->
                    val shiftX = (width * dx).toInt()
                    val shiftY = (height * dy).toInt()
                    bubbleAt(image, box.left + shiftX, box.top + shiftY, box.right + shiftX, box.bottom + shiftY)?.takeIf { candidate ->
                        val ink = candidate.region
                        // 글 크기가 모델이 말한 것과 비슷해야 하고(전혀 다른 크기면 다른 대사다), 다른 대사가 이미 차지한 자리가 아니어야 한다
                        ink.inkWidth >= width * MIN_NUDGED_INK_WIDTH && ink.inkHeight >= height * MIN_NUDGED_INK_HEIGHT &&
                            free(candidate)
                    }
                }?.rated(QUALITY_NUDGED)
            }

            // 한 말풍선(또는 겹쳐 이어진 두 상자)에 대사가 둘 이상 들어 있으면 글 자리를 넉넉히 잡을 수 없다 — 서로 겹친다.
            // 그런 대사는 각자의 원문이 있던 자리(덮개)에 맞춰 쓴다.
            spots.forEach { spot ->
                if (spot != null) spot.crowded = spots.count { it != null && it.sameRegionAs(spot) } > 1
            }

            Log.i(
                "NekoTs",
                "  자리: 기기가 찾은 덩이 ${listed.size}(전체 ${found.size}), 다시 읽어 찾음 ${reread.size}, 짐작 ${stillGuessed.size} | " +
                    "말풍선 ${spots.count { it?.quality == QUALITY_BUBBLE }}, 바탕 글 ${spots.count { it?.quality == QUALITY_OPEN_TEXT }}, " +
                    "짐작 자리 ${spots.count { it != null && it.quality <= QUALITY_GUESSED }}, 못 찾음 ${spots.count { it == null }}",
            )
            if (TRACE) {
                Log.i("NekoTs", "  [추적] 그림 ${image.width}x${image.height} 자기 줄 ${strip.ownTop}+${strip.ownHeight}, 조각 줄 ${rows.first}..${rows.last}")
                found.forEachIndexed { i, b ->
                    Log.i("NekoTs", "  [추적] 덩이 ${i + 1} (${b.left},${b.top})-(${b.right},${b.bottom}) 줄높이 ${b.lineHeight} 원문 '${b.text.take(24)}' 번역 '${parsed.byId[i + 1]?.take(14)}'")
                }
                boxes.forEachIndexed { i, b ->
                    val kind = if (i < listed.size) "덩이" else if (i < trustedCount) "다시읽음" else "짐작"
                    val sp = spots[i]
                    val where = sp?.let {
                        val r = it.region
                        "q${it.quality}${if (it.crowded) " 나눠씀" else ""} 영역 (${it.left + r.left},${it.top + r.top})-(${it.left + r.right},${it.top + r.bottom}) " +
                            "글자리 (${it.left + r.textLeft},${it.top + r.textTop})-(${it.left + r.textRight},${it.top + r.textBottom}) 점 ${r.outline.size / 2}"
                    } ?: "못 찾음"
                    Log.i("NekoTs", "  [추적] $kind (${b.left},${b.top})-(${b.right},${b.bottom}) '${b.text.take(14)}' → $where")
                }
            }
            val placed = boxes.mapIndexedNotNull { index, box ->
                val trusted = index < trustedCount
                // 모델이 짐작한 자리인데 그림에서 그 글을 찾지 못했다면, 그 자리는 대개 틀렸다(엉뚱한 데 번역이 찍힌다).
                // 기기의 글자 인식이 이 그림에서 제대로 돌고 있을 때(다른 덩이를 찾았을 때)는 그런 것은 그리지 않는다.
                // 말줄임표처럼 글자가 없는 번역도 자리를 못 찾았으면 그릴 것이 없다.
                val unanchored = !trusted && spots[index] == null
                if (unanchored && (found.isNotEmpty() || box.text.none { it.isLetterOrDigit() })) return@mapIndexedNotNull null
                toBubble(strip, ownRows, box, spots[index], fallbackQuality = if (trusted) QUALITY_OPEN_TEXT else 0)
            }
            // 모델이 한 말풍선의 글을 두 덩이로 나눠 준 경우: 같은 말풍선에 겹쳐 쓰지 않게 하나로 잇는다
            placed.groupBy { if (it.cover.isEmpty()) it else it.cover }.values.map { same ->
                if (same.size == 1) same.first()
                else same.first().copy(t = same.joinToString("\n") { it.t }, src = same.joinToString(" ") { it.src }.trim())
            }
        }
    }

    /** 분당 한도에 걸리면(429) 조금 기다렸다 다시 보낸다. 다른 오류는 그대로 올린다. */
    private suspend fun completeWithRetry(config: LlmConfig, system: String, user: String, jpeg: ByteArray): String {
        repeat(RATE_LIMIT_RETRIES) { attempt ->
            try {
                return llm.complete(config, system, user, jpeg)
            } catch (e: LlmException) {
                if (e.status != 429) throw e
                delay(RATE_LIMIT_WAIT_MS * (attempt + 1))
            }
        }
        return llm.complete(config, system, user, jpeg)
    }

    /**
     * 그 상자 자리에서 글이 든 말풍선(한 색으로 채워진 닫힌 영역)을 찾는다. 처음엔 좁게, 못 찾으면 넓혀 본다.
     * 좌표는 그림 밖으로 나가도 된다(옮겨 본 상자) — 안으로 당겨서 본다.
     */
    private fun bubbleAt(image: Bitmap, left: Int, top: Int, right: Int, bottom: Int): Spot? {
        val l = left.coerceIn(0, image.width - 1)
        val r = right.coerceIn(l, image.width - 1)
        val t = top.coerceIn(0, image.height - 1)
        val b = bottom.coerceIn(t, image.height - 1)
        for (factor in SEARCH_GROWS) {
            val grow = (maxOf(r - l, b - t) * factor).toInt().coerceAtLeast(MIN_SEARCH_GROW_PX)
            val windowLeft = (l - grow).coerceAtLeast(0)
            val windowTop = (t - grow).coerceAtLeast(0)
            val windowRight = (r + grow).coerceAtMost(image.width - 1)
            val windowBottom = (b + grow).coerceAtMost(image.height - 1)
            val windowWidth = windowRight - windowLeft + 1
            val windowHeight = windowBottom - windowTop + 1
            if (windowWidth.toLong() * windowHeight > MAX_SEARCH_PIXELS) return null

            val pixels = IntArray(windowWidth * windowHeight)
            image.getPixels(pixels, 0, windowWidth, windowLeft, windowTop, windowWidth, windowHeight)
            val region = findBubble(
                PixelGrid(windowWidth, windowHeight, pixels),
                l - windowLeft, t - windowTop, r - windowLeft, b - windowTop,
                imageEdgeLeft = windowLeft == 0,
                imageEdgeTop = windowTop == 0,
                imageEdgeRight = windowRight == image.width - 1,
                imageEdgeBottom = windowBottom == image.height - 1,
            )
            if (region != null) {
                // 글이 없는 빈 영역은 모델이 말한 자리가 아니다. 글자가 상자보다 훨씬 넓게 퍼져 있으면 말풍선이 아니라
                // 바탕이 단색인 컷이다 — 통째로 덮으면 그 안의 그림이 지워진다. (모델의 상자는 자리는 틀려도 크기는 얼추 맞다.)
                val holdsOnlyText = region.inkShare >= MIN_BUBBLE_INK && !looksLikeSkin(region.background) &&
                    region.inkWidth <= (r - l) * MAX_INK_SPREAD + INK_SPREAD_SLACK_PX &&
                    region.inkHeight <= (b - t) * MAX_INK_SPREAD + INK_SPREAD_SLACK_PX
                return Spot(region, windowLeft, windowTop).takeIf { holdsOnlyText }
            }
            // 범위가 이미 그림 전체면 더 넓혀 봐야 같다
            if (windowWidth == image.width && windowHeight == image.height) return null
        }
        return null
    }

    /** 상자 없이 고른 바탕에 놓인 글을 그 상자 근처(위아래로 넉넉히)에서 찾는다 */
    private fun openTextAt(image: Bitmap, left: Int, top: Int, right: Int, bottom: Int, exactBox: Boolean = false): Spot? {
        val reachX = ((right - left) * OPEN_TEXT_REACH_X).toInt()
        val reachY = ((bottom - top) * OPEN_TEXT_REACH_Y).toInt().coerceAtLeast(MIN_SEARCH_GROW_PX)
        val windowLeft = (left - reachX).coerceAtLeast(0)
        val windowTop = (top - reachY).coerceAtLeast(0)
        val windowWidth = (right + reachX).coerceAtMost(image.width - 1) - windowLeft + 1
        val windowHeight = (bottom + reachY).coerceAtMost(image.height - 1) - windowTop + 1
        if (windowWidth.toLong() * windowHeight > MAX_SEARCH_PIXELS) return null

        val pixels = IntArray(windowWidth * windowHeight)
        image.getPixels(pixels, 0, windowWidth, windowLeft, windowTop, windowWidth, windowHeight)
        return findOpenText(
            PixelGrid(windowWidth, windowHeight, pixels),
            left - windowLeft, top - windowTop, right - windowLeft, bottom - windowTop, exactBox,
        )?.takeIf { !looksLikeSkin(it.background) }?.let { Spot(it, windowLeft, windowTop) }
    }

    /**
     * 모델이 짐작한 자리(세로로 shiftY만큼 옮긴 곳) 둘레를 떼어 내 크게 키워 다시 읽고, 거기서 찾은 글 덩이 중
     * accept를 통과하고 짐작에 가장 가까운 것을 돌려준다(그림 좌표). 못 찾으면 null.
     */
    private suspend fun readNear(image: Bitmap, guess: Box, script: Script, shiftY: Int, accept: (OcrBlock) -> Boolean): OcrBlock? {
        val block = readWindow(image, guess, script, shiftY, accept) ?: return null
        // 찾은 덩이가 떼어 낸 범위의 위아래 끝에 닿아 있으면 글이 범위 밖으로 이어져 잘려 읽힌 것일 수 있다(몇 줄만 잡힌다).
        // 그 덩이를 가운데에 두고 한 번 더 읽어 온전한 덩이를 얻는다.
        val reachY = ((guess.bottom - guess.top) * REREAD_REACH_Y).toInt().coerceAtLeast(MIN_SEARCH_GROW_PX)
        val windowTop = guess.top + shiftY - reachY
        val windowBottom = guess.bottom + shiftY + reachY
        val cut = block.top - windowTop < block.lineHeight || windowBottom - block.bottom < block.lineHeight
        if (!cut) return block
        val recentered = (block.top + block.bottom) / 2 - (guess.top + guess.bottom) / 2
        return readWindow(image, guess, script, recentered, accept) ?: block
    }

    private suspend fun readWindow(image: Bitmap, guess: Box, script: Script, shiftY: Int, accept: (OcrBlock) -> Boolean): OcrBlock? {
        val width = guess.right - guess.left
        val height = guess.bottom - guess.top
        val reachX = (width * REREAD_REACH_X).toInt().coerceAtLeast(MIN_SEARCH_GROW_PX)
        val reachY = (height * REREAD_REACH_Y).toInt().coerceAtLeast(MIN_SEARCH_GROW_PX)
        val left = (guess.left - reachX).coerceAtLeast(0)
        val top = (guess.top + shiftY - reachY).coerceIn(0, image.height - 1)
        val right = (guess.right + reachX).coerceAtMost(image.width - 1)
        val bottom = (guess.bottom + shiftY + reachY).coerceIn(0, image.height - 1)
        if (right - left < MIN_REREAD_PX || bottom - top < MIN_REREAD_PX) return null
        val piece = Bitmap.createBitmap(image, left, top, right - left + 1, bottom - top + 1)
        val centerX = (guess.left + guess.right) / 2
        val centerY = (guess.top + guess.bottom) / 2
        return mergeBlocks(ocr.readClose(piece, script))
            .filter { it.bottom - it.top >= MIN_BLOCK_PX && it.right - it.left >= MIN_BLOCK_PX }
            .map { it.copy(left = it.left + left, right = it.right + left, top = it.top + top, bottom = it.bottom + top) }
            .filter(accept)
            .minByOrNull { abs((it.left + it.right) / 2 - centerX) + abs((it.top + it.bottom) / 2 - centerY) }
    }

    /**
     * 찾은 자리(없으면 모델의 상자 그대로)를 페이지에 넘길 모양으로 바꾼다.
     * 대사의 가운데가 자기 그림 밖(이웃에서 빌린 부분)이면 null — 그 대사는 이웃 그림이 맡는다.
     */
    private fun toBubble(strip: Strip, ownRows: IntRange, box: Box, spot: Spot?, fallbackQuality: Int): Bubble? {
        val image = strip.image
        // 페이지에 넘기는 좌표는 자기 그림 기준이다(빌린 부분으로 넘어가면 0보다 작거나 1보다 크다)
        val width = image.width.toFloat()
        val height = strip.ownHeight.toFloat()
        val offsetY = strip.ownTop

        if (spot == null) {
            if ((box.top + box.bottom) / 2 !in ownRows) return null
            val background = backgroundColor(image, box.left, box.top, box.right, box.bottom)
            if (fallbackQuality == 0) {
                return Bubble(
                    x = ratio(box.left / width), y = ratio((box.top - offsetY) / height),
                    w = ratio((box.right - box.left) / width), h = ratio((box.bottom - box.top) / height),
                    t = box.text, bg = hex(background), fg = textColorOn(background), q = 0, src = box.source,
                )
            }
            // 기기가 찾은 덩이인데 말풍선도, 고른 바탕의 글도 못 찾은 경우. 상자는 글자에 딱 붙어 있으니 조금 넓혀 덮고
            // (줄 끝의 마침표까지), 글은 둘레의 빈자리에 놓는다.
            val lineHeight = box.lineHeight.takeIf { it > 0 } ?: ((box.bottom - box.top) / 2).coerceAtLeast(8)
            val cover = grow(
                image, box.left, box.top, box.right, box.bottom, background,
                (lineHeight * COVER_GROW_X).toInt(), (lineHeight * COVER_GROW_Y).toInt(), LENIENT_PLAIN,
            )
            val room = roomAround(image, cover, background)
            return Bubble(
                x = ratio(room[0] / width), y = ratio((room[1] - offsetY) / height),
                w = ratio((room[2] - room[0] + 1) / width), h = ratio((room[3] - room[1] + 1) / height),
                t = box.text, bg = hex(background), fg = textColorOn(background), q = fallbackQuality, src = box.source,
                cover = rectangle(cover, width, height, offsetY),
            )
        }
        val region = spot.region
        // 글 자리의 가운데로 주인을 정한다. 같은 말풍선은 어느 그림에서 보든 같은 자리로 찾아지므로 두 이웃의 판단이 엇갈리지 않는다.
        if (spot.top + (region.textTop + region.textBottom) / 2 !in ownRows) return null
        // 글 자리: 보통은 영역이 잡아 준 넉넉한 자리, 한 영역을 여러 대사가 나눠 쓰면 덮개(원문 자리)만큼만
        val xs = region.outline.filterIndexed { index, _ -> index % 2 == 0 }
        val ys = region.outline.filterIndexed { index, _ -> index % 2 == 1 }
        var textLeft = if (spot.crowded) xs.min() else region.textLeft
        var textRight = if (spot.crowded) xs.max() - 1 else region.textRight
        var textTop = if (spot.crowded) ys.min() else region.textTop
        var textBottom = if (spot.crowded) ys.max() - 1 else region.textBottom
        // 상자 없이 고른 바탕에 놓인 글: 덮개는 원문에 딱 맞췄으니, 글은 둘레의 빈자리(집중선·그림에 닿기 전까지)에 놓는다
        if (region.tones == null && region.outline.size == 8 && !spot.crowded) {
            val room = roomAround(
                image, intArrayOf(spot.left + xs.min(), spot.top + ys.min(), spot.left + xs.max() - 1, spot.top + ys.max() - 1),
                region.background,
            )
            textLeft = room[0] - spot.left; textTop = room[1] - spot.top
            textRight = room[2] - spot.left; textBottom = room[3] - spot.top
        }
        return Bubble(
            x = ratio((spot.left + textLeft) / width),
            y = ratio((spot.top + textTop - offsetY) / height),
            w = ratio((textRight - textLeft + 1) / width),
            h = ratio((textBottom - textTop + 1) / height),
            t = box.text, src = box.source,
            q = spot.quality,
            bg = hex(region.background),
            img = region.tones?.let(::tonesToDataUrl).orEmpty(),
            fg = textColorOn(region.background),
            cover = region.outline.mapIndexed { index, value ->
                if (index % 2 == 0) ratio((spot.left + value) / width) else ratio((spot.top + value - offsetY) / height)
            },
        )
    }
}

// 자리 판정을 덩이마다 로그로 남긴다(원문·번역의 앞머리 포함) — 기기에서 원인을 찾을 때만 켠다
internal const val TRACE = false

/** 모델이 알려 준 글 상자(그림의 픽셀)와 그 번역 */
private class Box(
    val left: Int, val top: Int, val right: Int, val bottom: Int, val text: String, val lineHeight: Int = 0,
    /** 기기가 읽은 원문(모델이 짐작한 글이면 비어 있다) */
    val source: String = "",
)

/** 그림에서 찾은 글 자리. region의 좌표는 (left, top)에서 시작하는 창 기준이다. */
private class Spot(val region: BubbleRegion, val left: Int, val top: Int) {
    var quality = 0
    /** 같은 영역을 다른 대사와 나눠 쓰는가 */
    var crowded = false

    fun rated(value: Int): Spot = apply { quality = value }

    /** 같은 영역(말풍선) 안인가 — 덮는 자리는 달라도 영역의 테두리가 같으면 같다 */
    fun sameRegionAs(other: Spot): Boolean =
        abs((left + region.left) - (other.left + other.region.left)) <= SAME_SPOT_PX &&
            abs((top + region.top) - (other.top + other.region.top)) <= SAME_SPOT_PX &&
            abs((left + region.right) - (other.left + other.region.right)) <= SAME_SPOT_PX &&
            abs((top + region.bottom) - (other.top + other.region.bottom)) <= SAME_SPOT_PX

    /** 같은 글 자리인가 — 창이 달라도 그림에서의 영역과 글 자리가 거의 같으면 같다 */
    fun sameAs(other: Spot): Boolean =
        sameRegionAs(other) &&
            abs((left + region.textLeft) - (other.left + other.region.textLeft)) <= SAME_SPOT_PX * 3 &&
            abs((top + region.textTop) - (other.top + other.region.textTop)) <= SAME_SPOT_PX * 3
}

/**
 * 살색인가. 얼굴이나 팔은 "한 색으로 채워지고 선으로 닫힌 면"이라 말풍선과 구별이 안 되는데, 그 위의 눈·코·입을 글자로 보고
 * 덮어 버리면 얼굴이 지워진다(실제로 일어났다). 말풍선을 살색으로 칠하는 일은 드물므로, 살색 면은 글 자리로 삼지 않는다.
 * 밝고, 빨강 > 초록 > 파랑 순으로 뚜렷이 벌어진 색을 살색으로 본다(노란 말풍선은 빨강과 초록이 거의 같아 해당하지 않는다).
 */
private fun looksLikeSkin(color: Int): Boolean {
    val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
    return r >= 170 && r - g >= 18 && g - b >= 8
}

/** [left, top, right, bottom](그림 픽셀)을 페이지에 넘길 네모 다각형으로 */
private fun rectangle(box: IntArray, width: Float, height: Float, offsetY: Int): List<Float> {
    val l = ratio(box[0] / width); val r = ratio((box[2] + 1) / width)
    val t = ratio((box[1] - offsetY) / height); val b = ratio((box[3] + 1 - offsetY) / height)
    return listOf(l, t, l, b, r, b, r, t)
}

/** 그림에서 그 상자를 바탕이 이어지는 데까지 넓힌다(growOverPlain). 돌려주는 값은 그림 픽셀 [left, top, right, bottom]. */
private fun grow(
    image: Bitmap, left: Int, top: Int, right: Int, bottom: Int, background: Int, reachX: Int, reachY: Int, plainShare: Float,
): IntArray {
    val rx = reachX.coerceAtLeast(MIN_GROW_PX)
    val ry = reachY.coerceAtLeast(MIN_GROW_PX)
    val windowLeft = (left - rx).coerceAtLeast(0)
    val windowTop = (top - ry).coerceAtLeast(0)
    val windowWidth = (right + rx).coerceAtMost(image.width - 1) - windowLeft + 1
    val windowHeight = (bottom + ry).coerceAtMost(image.height - 1) - windowTop + 1
    val pixels = IntArray(windowWidth * windowHeight)
    image.getPixels(pixels, 0, windowWidth, windowLeft, windowTop, windowWidth, windowHeight)
    val grown = growOverPlain(
        PixelGrid(windowWidth, windowHeight, pixels),
        left - windowLeft, top - windowTop, right - windowLeft, bottom - windowTop, background, rx, ry, plainShare,
    )
    return intArrayOf(windowLeft + grown[0], windowTop + grown[1], windowLeft + grown[2], windowTop + grown[3])
}

/** 덮개 둘레에서 번역 글을 놓을 빈자리: 가느다란 선 하나에도 멈추는 엄격한 기준으로, 덮개 크기에 비례한 한도까지 */
private fun roomAround(image: Bitmap, cover: IntArray, background: Int): IntArray = grow(
    image, cover[0], cover[1], cover[2], cover[3], background,
    ((cover[2] - cover[0]) * ROOM_GROW_X).toInt(), ((cover[3] - cover[1]) * ROOM_GROW_Y).toInt(), STRICT_PLAIN,
)

/** 색 모눈(TONE_GRID×TONE_GRID)을 작은 PNG로 만든다. 페이지가 이걸 덮개 크기로 늘이면 칸 사이가 부드럽게 이어진다. */
private fun tonesToDataUrl(tones: IntArray): String {
    val tiny = Bitmap.createBitmap(tones, TONE_GRID, TONE_GRID, Bitmap.Config.ARGB_8888)
    val bytes = ByteArrayOutputStream().also { tiny.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes)
}

/** 페이지로 넘기는 값이 길어지지 않게 소수 넷째 자리까지만 */
private fun ratio(value: Float): Float = (value * 10_000).roundToInt() / 10_000f

/** 흰 말풍선엔 검은 글씨, 검은 내레이션 상자엔 흰 글씨 */
private fun textColorOn(background: Int): String = if (luminance(background) > 140) "#161412" else "#ffffff"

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
