package com.kanenashitogeari.nekots.translate

import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 원문의 글자 종류. 글자 인식 모델이 종류마다 따로 있다. */
enum class Script(val id: String, val label: String) {
    LATIN("latin", "영어 · 유럽어"),
    JAPANESE("japanese", "日本語"),
    CHINESE("chinese", "中文"),
    KOREAN("korean", "한국어"),
}

fun scriptById(id: String): Script = Script.entries.firstOrNull { it.id == id } ?: Script.LATIN

/** 그림에서 찾은 글 덩이 하나. 좌표는 넘겨준 그림의 픽셀, lineHeight는 글줄 하나의 높이. */
data class OcrBlock(val left: Int, val top: Int, val right: Int, val bottom: Int, val text: String, val lineHeight: Int)

/**
 * 기기 안에서 그림의 글자를 찾는다. 번역 모델(LLM)은 글이 "어디" 있는지를 10~20%씩, 때로는 한 덩이만큼 틀리게 답해서
 * 번역이 말풍선 밖에 찍히곤 했다. 위치는 이쪽이 훨씬 정확하므로 위치는 여기서 얻고 번역만 모델에 맡긴다.
 * 읽어 낸 글자 자체는 틀릴 수 있다(만화 글씨체) — 모델에게 "어느 덩이인지" 알려 주는 용도로만 쓴다.
 */
class Ocr {
    private val recognizers = HashMap<Script, TextRecognizer>()
    // 한 번에 한 장씩만 읽는다 — 키운 그림이 수십 MB라 여러 장을 동시에 올리면 메모리가 모자란다
    private val oneAtATime = Mutex()

    private fun recognizerFor(script: Script): TextRecognizer = synchronized(recognizers) {
        recognizers.getOrPut(script) {
            TextRecognition.getClient(
                when (script) {
                    Script.LATIN -> TextRecognizerOptions.DEFAULT_OPTIONS
                    Script.JAPANESE -> JapaneseTextRecognizerOptions.Builder().build()
                    Script.CHINESE -> ChineseTextRecognizerOptions.Builder().build()
                    Script.KOREAN -> KoreanTextRecognizerOptions.Builder().build()
                },
            )
        }
    }

    /**
     * 못 읽으면(모델 준비 실패 등) 빈 목록 — 그때는 번역 모델이 위치까지 답하는 예전 방식으로 돌아간다.
     *
     * 그림을 가로세로가 비슷한 띠로 나눠, 띠마다 키워서 읽는다. 웹툰 사이트의 그림은 가로 700px 안팎이라 작은 대사는
     * 글자 높이가 10px쯤인데, 인식 모델은 글자가 16px보다 작으면 통째로 놓친다(집중선 풍선 속 작은 글씨가 그랬다).
     * 긴 그림을 통째로 키워 넘기면 소용이 없다 — 인식 모델이 긴 변을 기준으로 다시 줄여서 본다.
     * 띠는 조금씩 겹쳐 자르고(경계에 걸친 글 때문), 겹친 데서 두 번 읽힌 덩이는 큰 쪽만 남긴다. 좌표는 원래 크기로 돌려준다.
     */
    suspend fun read(image: Bitmap, script: Script): List<OcrBlock> = oneAtATime.withLock {
        withContext(Dispatchers.Default) {
            // 인식기를 못 띄우면 빈 목록으로 돌려준다(번역은 예전 방식으로 계속된다). 이유는 로그에 남긴다.
            val recognizer = runCatching { recognizerFor(script) }
                .onFailure { Log.w("NekoTs", "글자 인식기를 띄우지 못함", it) }
                .getOrNull() ?: return@withContext emptyList()
            val all = ArrayList<OcrBlock>()
            for (band in bandsOf(image.width, image.height)) {
                val bandHeight = band.last - band.first + 1
                val piece = if (bandHeight == image.height) image else Bitmap.createBitmap(image, 0, band.first, image.width, bandHeight)
                val scale = (READ_WIDTH.toFloat() / image.width).coerceIn(1f, MAX_ENLARGE)
                val enlarged =
                    if (scale <= 1.05f) piece
                    else Bitmap.createScaledBitmap(piece, (piece.width * scale).toInt(), (piece.height * scale).toInt(), true)
                val shrink = piece.width.toFloat() / enlarged.width
                runCatching { Tasks.await(recognizer.process(InputImage.fromBitmap(enlarged, 0))) }
                    .onFailure { Log.w("NekoTs", "글자 인식 실패", it) }
                    .getOrNull()?.textBlocks.orEmpty()
                    .forEach { block ->
                        val box = block.boundingBox ?: return@forEach
                        val text = block.text.replace('\n', ' ').trim()
                        val lineHeights = block.lines.mapNotNull { it.boundingBox?.height() }.sorted()
                        if (text.isEmpty() || lineHeights.isEmpty()) return@forEach
                        all += OcrBlock(
                            (box.left * shrink).toInt(), band.first + (box.top * shrink).toInt(),
                            (box.right * shrink).toInt(), band.first + (box.bottom * shrink).toInt(),
                            text, (lineHeights[lineHeights.size / 2] * shrink).toInt().coerceAtLeast(1),
                        )
                    }
            }
            dropRepeats(all)
        }
    }

    /**
     * 작은 조각을 더 크게 키워 한 번에 읽는다. 전체를 읽을 때 놓친 작은 글씨를, 번역 모델이 "이 근처에 글이 있다"고
     * 알려 준 자리에서 다시 찾아볼 때 쓴다.
     */
    suspend fun readClose(piece: Bitmap, script: Script): List<OcrBlock> = oneAtATime.withLock {
        withContext(Dispatchers.Default) {
            val recognizer = runCatching { recognizerFor(script) }.getOrNull() ?: return@withContext emptyList()
            val scale = (READ_WIDTH.toFloat() / piece.width).coerceIn(1f, MAX_CLOSE_ENLARGE)
            val enlarged = Bitmap.createScaledBitmap(piece, (piece.width * scale).toInt(), (piece.height * scale).toInt(), true)
            val shrink = piece.width.toFloat() / enlarged.width
            runCatching { Tasks.await(recognizer.process(InputImage.fromBitmap(enlarged, 0))) }
                .getOrNull()?.textBlocks.orEmpty()
                .mapNotNull { block ->
                    val box = block.boundingBox ?: return@mapNotNull null
                    val text = block.text.replace('\n', ' ').trim()
                    val lineHeights = block.lines.mapNotNull { it.boundingBox?.height() }.sorted()
                    if (text.isEmpty() || lineHeights.isEmpty()) null
                    else OcrBlock(
                        (box.left * shrink).toInt(), (box.top * shrink).toInt(),
                        (box.right * shrink).toInt(), (box.bottom * shrink).toInt(),
                        text, (lineHeights[lineHeights.size / 2] * shrink).toInt().coerceAtLeast(1),
                    )
                }
        }
    }
}

// 가까이서 다시 읽을 때는 더 크게 키운다
private const val MAX_CLOSE_ENLARGE = 4f

// 글자를 읽을 때 그림의 가로를 이만큼까지 키운다(최대 MAX_ENLARGE배)
private const val READ_WIDTH = 1600
private const val MAX_ENLARGE = 2.5f
// 띠의 높이(가로 대비)와, 이웃한 띠가 겹치는 정도(띠 높이 대비)
private const val BAND_ASPECT = 1.0f
private const val BAND_OVERLAP = 0.3f

/** 그림을 위에서 아래로 겹쳐 가며 자른 띠들의 세로 범위. 그림이 띠 하나보다 조금 큰 정도면 통째로 한 띠. */
fun bandsOf(width: Int, height: Int): List<IntRange> {
    val bandHeight = (width * BAND_ASPECT).toInt().coerceAtLeast(1)
    if (height <= bandHeight * 1.2f) return listOf(0 until height)
    val step = (bandHeight * (1 - BAND_OVERLAP)).toInt().coerceAtLeast(1)
    val bands = ArrayList<IntRange>()
    var top = 0
    while (true) {
        if (top + bandHeight >= height) {
            // 마지막 띠는 그림 끝에 맞춘다
            bands += maxOf(0, height - bandHeight) until height
            break
        }
        bands += top until top + bandHeight
        top += step
    }
    return bands
}

/**
 * 띠가 겹친 데서 같은 글이 두 번 읽힌 것을 하나로 줄인다. 한쪽 띠에서는 경계에 잘려 일부만 읽혔을 수 있으므로
 * 큰 덩이부터 남기고, 이미 남긴 덩이와 가운데가 서로 걸치는 덩이는 버린다.
 */
fun dropRepeats(blocks: List<OcrBlock>): List<OcrBlock> {
    val kept = ArrayList<OcrBlock>()
    for (block in blocks.sortedByDescending { (it.right - it.left).toLong() * (it.bottom - it.top) }) {
        val centerX = (block.left + block.right) / 2
        val centerY = (block.top + block.bottom) / 2
        val repeated = kept.any { other ->
            (centerX in other.left..other.right && centerY in other.top..other.bottom) ||
                ((other.left + other.right) / 2 in block.left..block.right && (other.top + other.bottom) / 2 in block.top..block.bottom)
        }
        if (!repeated) kept += block
    }
    return kept
}

// 위아래로 놓인 두 덩이의 간격이 글줄 높이의 이 배수 이하고 가로로 이만큼 겹치면 한 말풍선의 글로 본다
private const val MERGE_GAP = 0.9f
private const val MERGE_OVERLAP = 0.5f

/**
 * 한 말풍선의 글이 두 덩이로 나뉘어 읽힌 것을 합친다(줄 간격이 조금 넓거나 줄마다 길이가 크게 다르면 나뉜다).
 * 나뉜 채로 번역하면 문장이 토막 난다. 위에서 아래로 가며, 바로 아래에 붙어 있고 가로로 겹치는 덩이를 잇는다.
 */
fun mergeBlocks(blocks: List<OcrBlock>): List<OcrBlock> {
    val merged = ArrayList<OcrBlock>()
    for (block in blocks.sortedBy { it.top }) {
        val index = merged.indexOfLast { above ->
            val gap = block.top - above.bottom
            val overlap = minOf(above.right, block.right) - maxOf(above.left, block.left)
            val narrower = minOf(above.right - above.left, block.right - block.left)
            gap <= maxOf(above.lineHeight, block.lineHeight) * MERGE_GAP &&
                gap >= -minOf(above.lineHeight, block.lineHeight) &&
                overlap >= narrower * MERGE_OVERLAP
        }
        if (index < 0) {
            merged += block
        } else {
            val above = merged[index]
            merged[index] = OcrBlock(
                minOf(above.left, block.left), minOf(above.top, block.top),
                maxOf(above.right, block.right), maxOf(above.bottom, block.bottom),
                above.text + " " + block.text, maxOf(above.lineHeight, block.lineHeight),
            )
        }
    }
    return merged
}
