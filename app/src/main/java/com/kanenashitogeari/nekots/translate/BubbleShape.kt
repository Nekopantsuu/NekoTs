package com.kanenashitogeari.nekots.translate

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 그림의 한 부분을 떼어 낸 픽셀 격자. 색은 0xAARRGGBB. */
class PixelGrid(val width: Int, val height: Int, val pixels: IntArray)

/**
 * 그림에서 찾아낸 글 자리 하나(말풍선의 안쪽 영역, 또는 상자 없이 놓인 글의 둘레). 좌표는 PixelGrid 기준 픽셀.
 * outline은 지울 영역을 두르는 다각형 꼭짓점 [x0,y0,x1,y1,...] — 이 모양대로 배경색을 칠하면 원문이 정확히 지워진다.
 * inkShare는 영역 안에서 배경색이 아닌 부분(글자)의 몫. 0에 가까우면 글이 없는 빈 영역이다.
 * inkWidth·inkHeight는 그 글자들이 퍼져 있는 범위(양 끝의 자잘한 점은 뺀다). 글은 한데 모여 있고 그림은 영역 전체에
 * 퍼져 있으므로, 이 범위가 글 상자보다 훨씬 크면 말풍선이 아니라 "바탕이 단색인 컷"이다.
 */
class BubbleRegion(
    val background: Int,
    val left: Int, val top: Int, val right: Int, val bottom: Int,
    val outline: IntArray,
    val textLeft: Int, val textTop: Int, val textRight: Int, val textBottom: Int,
    val inkShare: Float,
    val inkWidth: Int = 0,
    val inkHeight: Int = 0,
    /**
     * 바탕이 한 색이 아닐 때(그러데이션으로 칠한 말풍선)의 색 모눈: 덮는 범위에 TONE_GRID×TONE_GRID개의 점을 고르게 찍어
     * (첫 점과 끝 점은 범위의 가장자리 위) 그 자리의 바탕색을 잰 것, 왼쪽 위부터 가로로. 점 사이를 부드럽게 이어 칠하면
     * 어느 방향의 그러데이션이든 바탕과 이어지고, 가장자리에서 색이 정확히 맞아 덮은 자리의 테두리가 보이지 않는다. 한 색이면 null.
     */
    val tones: IntArray? = null,
)

/** 색 모눈의 한 변에 찍는 점의 수 */
const val TONE_GRID = 7

// 배경과 "같은 색"으로 보는 채널별 차이. JPEG 잡티와 은은한 그러데이션은 넘기고, 말풍선 테두리(검정)는 못 넘게.
private const val COLOR_TOLERANCE = 30
// 찾은 영역이 상자의 이만큼은 채워야 말풍선으로 본다. 그림 위에 얹힌 효과음은 여기서 걸러진다.
private const val MIN_BACKGROUND_SHARE = 0.3f
// 번져 나갈 때 이웃한 두 점의 색 차이가 이 이하면 같은 면으로 본다. 말풍선을 그러데이션으로 칠한 만화가 있어
// "처음 색과 같은가"만 보면 색이 달라지는 데서 멈춰 말풍선의 일부만 잡힌다. 이웃끼리 견주면 완만한 그러데이션은
// 따라가고 테두리·글자처럼 색이 확 바뀌는 데서는 멈춘다.
private const val STEP_TOLERANCE = 14
// 그렇게 따라가더라도 처음 색에서 이만큼 넘게 멀어지지는 않는다(흰색에서 검정까지 이어지는 배경으로 새지 않게)
private const val DRIFT_TOLERANCE = 120
// 덮는 범위 안의 어느 점이 가운데 색과 이만큼 다르면 그러데이션으로 덮는다. 점의 색은 둘레 픽셀 수백 개의 평균이라
// 압축 잡티로는 1도 안 움직인다 — 낮게 잡아야 옅은 그러데이션에서도 덮은 자리가 네모로 비치지 않는다.
private const val GRADIENT_MIN_DIFFERENCE = 4
// 창의 변에 이만큼 넘게 닿으면 말풍선이 아니라 트인 배경(컷 사이 여백 등)으로 번진 것이다
private const val MAX_EDGE_TOUCH = 6
// 말풍선은 속이 찬 한 덩어리다. 굵은 효과음처럼 글자색이 가장 흔한 색으로 잡히면 획마다 따로 떨어진
// 여러 조각이 되거나 속이 듬성듬성해진다 — 아래 두 비율로 걸러 낸다.
private const val MAIN_PIECE_SHARE = 0.8f   // 가장 큰 조각이 전체에서 차지해야 하는 몫
private const val MIN_SOLID_SHARE = 0.55f   // 줄마다 왼쪽 끝~오른쪽 끝 사이에서 배경색이 차지해야 하는 몫
// 다각형의 세로 표본 수(한쪽 변). 많을수록 모양을 잘 따라가지만 페이지로 넘기는 값이 커진다.
private const val OUTLINE_ROWS = 28
// 글을 놓을 자리: "넓은 줄"(가장 넓은 줄의 이 비율 이상)만 본다 — 말풍선 꼬리를 뺀 몸통
private const val WIDE_ROW_RATIO = 0.6f
// 몸통의 위아래를 이만큼씩 덜어 낸 띠가 글 자리다
private const val TEXT_BAND_INSET = 0.1f
// 원문 글자 둘레로 더 덮는 여유(글자가 퍼진 너비·높이 대비, 그리고 최소 픽셀). 번역이 원문보다 길 때 쓸 자리이기도 하다.
private const val COVER_MARGIN_X = 0.3f
private const val COVER_MARGIN_Y = 0.4f
private const val MIN_COVER_MARGIN = 10
// 번역 글을 놓을 자리는 그보다 넉넉하게: 원문 둘레로 이만큼(말풍선 안에서)
private const val TEXT_ROOM_X = 0.9f
private const val TEXT_ROOM_Y = 1.3f
private const val MIN_TEXT_ROOM = 28

/**
 * 모델이 알려 준 글 상자(box) 근처에서 실제 말풍선의 안쪽 영역을 찾는다.
 *
 * 모델의 상자는 10~20%씩 어긋나기 일쑤라 그대로 덮으면 원문이 삐져나오거나 테두리·그림을 가린다.
 * 말풍선은 "한 가지 색으로 채워지고 테두리로 닫힌 영역"이므로, 상자 가운데에서 배경색을 따라 번져 나가면
 * 그 안쪽 전체를 얻는다. 글자는 배경색이 아니라 영역에서 빠지지만, 줄마다 왼쪽 끝~오른쪽 끝을 이으면 함께 덮인다.
 *
 * 닫힌 영역을 못 찾으면 null — 그림 위의 효과음, 상자 없는 내레이션 등. 그때는 호출한 쪽이 상자를 그대로 쓴다.
 * imageEdge*: 창의 그 변이 그림의 끝인가. 그림 끝에 잘린 말풍선은 그 변에 닿는 것이 정상이다.
 */
fun findBubble(
    grid: PixelGrid,
    boxLeft: Int, boxTop: Int, boxRight: Int, boxBottom: Int,
    imageEdgeLeft: Boolean = false, imageEdgeTop: Boolean = false,
    imageEdgeRight: Boolean = false, imageEdgeBottom: Boolean = false,
): BubbleRegion? {
    val w = grid.width
    val h = grid.height
    val px = grid.pixels
    val bl = boxLeft.coerceIn(0, w - 1)
    val br = boxRight.coerceIn(bl, w - 1)
    val bt = boxTop.coerceIn(0, h - 1)
    val bb = boxBottom.coerceIn(bt, h - 1)

    // 1. 배경색: 상자 안에서 가장 흔한 색(글자보다 바탕이 넓다)
    val sampled = ((bb - bt) / 2 + 1) * ((br - bl) / 2 + 1)
    val (bgR, bgG, bgB) = dominantColor(grid, bl, bt, br, bb, step = 2)
    fun isBackground(c: Int) =
        abs(((c shr 16) and 0xFF) - bgR) <= COLOR_TOLERANCE &&
            abs(((c shr 8) and 0xFF) - bgG) <= COLOR_TOLERANCE &&
            abs((c and 0xFF) - bgB) <= COLOR_TOLERANCE
    // from에서 to로 번져도 되는가: 이웃끼리 색이 이어지고, 처음 색에서 너무 멀어지지 않았다
    fun flows(from: Int, to: Int) =
        abs(((to shr 16) and 0xFF) - ((from shr 16) and 0xFF)) <= STEP_TOLERANCE &&
            abs(((to shr 8) and 0xFF) - ((from shr 8) and 0xFF)) <= STEP_TOLERANCE &&
            abs((to and 0xFF) - (from and 0xFF)) <= STEP_TOLERANCE &&
            abs(((to shr 16) and 0xFF) - bgR) <= DRIFT_TOLERANCE &&
            abs(((to shr 8) and 0xFF) - bgG) <= DRIFT_TOLERANCE &&
            abs((to and 0xFF) - bgB) <= DRIFT_TOLERANCE

    // 2. 상자 가운데 절반의 배경색 점에서 시작해 색이 이어지는 대로 번진다. 가운데만 쓰는 건 상자가 말풍선 밖으로
    //    걸쳐 있어도 바깥 여백에서 시작하지 않게 하려는 것. 서로 이어지지 않은 덩어리는 번호를 따로 매긴다.
    val label = IntArray(w * h)
    val stack = IntArray(w * h)
    val sizes = ArrayList<Int>()
    val seedL = bl + (br - bl) / 4; val seedR = br - (br - bl) / 4
    val seedT = bt + (bb - bt) / 4; val seedB = bb - (bb - bt) / 4
    for (sy in seedT..seedB step 3) for (sx in seedL..seedR step 3) {
        val seed = sy * w + sx
        if (label[seed] != 0 || !isBackground(px[seed])) continue
        val id = sizes.size + 1
        var size = 0
        var top = 0
        label[seed] = id; stack[top++] = seed
        while (top > 0) {
            val i = stack[--top]
            val x = i % w
            val here = px[i]
            size++
            if (x > 0) { val n = i - 1; if (label[n] == 0 && flows(here, px[n])) { label[n] = id; stack[top++] = n } }
            if (x < w - 1) { val n = i + 1; if (label[n] == 0 && flows(here, px[n])) { label[n] = id; stack[top++] = n } }
            if (i >= w) { val n = i - w; if (label[n] == 0 && flows(here, px[n])) { label[n] = id; stack[top++] = n } }
            if (i < w * (h - 1)) { val n = i + w; if (label[n] == 0 && flows(here, px[n])) { label[n] = id; stack[top++] = n } }
        }
        sizes += size
    }
    if (sizes.isEmpty()) return null
    // 말풍선 안쪽은 한 덩어리다. 가장 큰 덩어리가 대부분이 아니면 여러 조각 — 글자 획들을 배경으로 잘못 잡은 것.
    val filled = sizes.max()
    if (filled < sizes.sum() * MAIN_PIECE_SHARE) return null
    val main = sizes.indexOf(filled) + 1
    // 상자 자리가 대부분 이 면이어야 한다(상자 귀퉁이에 걸친 다른 면을 말풍선으로 잡지 않게)
    var inBox = 0
    for (y in bt..bb step 2) for (x in bl..br step 2) if (label[y * w + x] == main) inBox++
    if (inBox < sampled * MIN_BACKGROUND_SHARE) return null

    val rowLeft = IntArray(h) { Int.MAX_VALUE }
    val rowRight = IntArray(h) { -1 }
    var touchLeft = 0; var touchTop = 0; var touchRight = 0; var touchBottom = 0
    for (y in 0 until h) for (x in 0 until w) {
        if (label[y * w + x] != main) continue
        if (x < rowLeft[y]) rowLeft[y] = x
        if (x > rowRight[y]) rowRight[y] = x
        if (x == 0) touchLeft++
        if (x == w - 1) touchRight++
        if (y == 0) touchTop++
        if (y == h - 1) touchBottom++
    }

    // 3. 닫힌 영역인가. 그림 끝이 아닌 변에 닿았거나, 세 변 이상에 닿았으면 트인 배경이다.
    val leaked =
        (touchLeft > MAX_EDGE_TOUCH && !imageEdgeLeft) || (touchRight > MAX_EDGE_TOUCH && !imageEdgeRight) ||
            (touchTop > MAX_EDGE_TOUCH && !imageEdgeTop) || (touchBottom > MAX_EDGE_TOUCH && !imageEdgeBottom)
    val sidesTouched = listOf(touchLeft, touchTop, touchRight, touchBottom).count { it > MAX_EDGE_TOUCH }
    if (leaked || sidesTouched >= 3) return null

    var regionTop = -1; var regionBottom = -1
    var regionLeft = Int.MAX_VALUE; var regionRight = -1; var widest = 0
    var spanned = 0
    for (y in 0 until h) {
        if (rowRight[y] < 0) continue
        if (regionTop < 0) regionTop = y
        regionBottom = y
        regionLeft = min(regionLeft, rowLeft[y]); regionRight = max(regionRight, rowRight[y])
        widest = max(widest, rowRight[y] - rowLeft[y] + 1)
        spanned += rowRight[y] - rowLeft[y] + 1
    }
    if (regionTop < 0 || regionBottom - regionTop < 4 || widest < 4) return null
    if (filled < spanned * MIN_SOLID_SHARE) return null

    // 4. 영역 안의 글자(줄의 양 끝 사이에서 배경색이 아닌 점)가 퍼진 범위
    val rows = (regionTop..regionBottom).filter { rowRight[it] >= 0 }
    val inkPerColumn = IntArray(w)
    val inkPerRow = IntArray(h)
    for (y in rows) for (x in rowLeft[y]..rowRight[y]) if (label[y * w + x] != main) {
        inkPerColumn[x]++
        inkPerRow[y]++
    }
    // 한 영역에 글 덩이가 여럿일 수 있다(겹쳐 놓인 두 상자가 한 면으로 이어진 경우, 대사와 멀리 떨어진 작은 기호 등).
    // 모델의 상자와 세로로 겹치는 덩이만 이 대사의 글자로 본다. 겹치는 것이 없으면 가장 가까운 덩이.
    val blocks = inkBlocks(inkPerRow, minInk = MIN_ROW_INK)
    val reach = (bb - bt) * 3 / 10
    val nearBox = blocks.filter { it.last >= bt - reach && it.first <= bb + reach }
        .ifEmpty { listOfNotNull(blocks.minByOrNull { abs((it.first + it.last) / 2 - (bt + bb) / 2) }) }
    val inkTop = nearBox.firstOrNull()?.first ?: 0
    val inkBottom = nearBox.lastOrNull()?.last ?: -1
    for (x in 0 until w) inkPerColumn[x] = 0
    for (y in inkTop..inkBottom) {
        if (rowRight[y] < 0) continue
        for (x in rowLeft[y]..rowRight[y]) if (label[y * w + x] != main) inkPerColumn[x]++
    }
    val (inkLeft, inkRight) = spreadOf(inkPerColumn)

    // 5. 덮을 범위: 말풍선 안쪽 전체가 아니라 "글자가 있는 자리 + 둘레 여유"만, 말풍선 모양 안에서.
    //    지워야 할 것은 원문뿐이다. 안쪽 전체를 덮으면, 영역이 말풍선이 아니라 넓은 흰 면(그림이 옅게 깔린 배경 등)일 때
    //    그 위의 그림까지 지워진다. 보통의 말풍선에서는 덮는 색이 말풍선 색과 같아 어느 쪽이든 똑같이 보인다.
    val hasInk = inkRight >= inkLeft && inkBottom >= inkTop
    val marginX = if (hasInk) max(MIN_COVER_MARGIN, ((inkRight - inkLeft + 1) * COVER_MARGIN_X).toInt()) else 0
    val marginY = if (hasInk) max(MIN_COVER_MARGIN, ((inkBottom - inkTop + 1) * COVER_MARGIN_Y).toInt()) else 0
    val keepLeft = if (hasInk) inkLeft - marginX else regionLeft
    val keepRight = if (hasInk) inkRight + marginX else regionRight
    val keepTop = if (hasInk) inkTop - marginY else regionTop
    val keepBottom = if (hasInk) inkBottom + marginY else regionBottom
    fun leftOf(y: Int) = max(rowLeft[y], keepLeft)
    fun rightOf(y: Int) = min(rowRight[y], keepRight)
    val coverRows = rows.filter { it in keepTop..keepBottom && leftOf(it) <= rightOf(it) }
    if (coverRows.size < 4) return null

    // 줄마다의 왼쪽 끝을 따라 내려갔다가 오른쪽 끝을 따라 올라오는 다각형
    val step = max(1, coverRows.size / OUTLINE_ROWS)
    val picked = coverRows.filterIndexed { index, _ -> index % step == 0 || index == coverRows.lastIndex }
    val outline = IntArray(picked.size * 4)
    picked.forEachIndexed { index, y ->
        // 맨 아랫줄은 그 줄의 아래 끝까지 덮는다
        val edgeY = if (index == picked.lastIndex) y + 1 else y
        outline[index * 2] = leftOf(y); outline[index * 2 + 1] = edgeY
        val mirror = (picked.size * 2 - 1 - index) * 2
        outline[mirror] = rightOf(y) + 1; outline[mirror + 1] = edgeY
    }

    // 6. 글 자리: 원문이 있던 곳을 가운데 두고, 덮개보다 넉넉하게 — 말풍선 안에서. 덮개 크기에 맞추면 원문이 짧을 때
    //    (큰 말풍선 안의 한두 마디) 번역을 깨알같이 줄여야 들어간다. 덮개 밖으로 나간 글은 말풍선 바탕 위에 놓일 뿐이다.
    val roomX = if (hasInk) max(MIN_TEXT_ROOM, ((inkRight - inkLeft + 1) * TEXT_ROOM_X).toInt()) else 0
    val roomY = if (hasInk) max(MIN_TEXT_ROOM, ((inkBottom - inkTop + 1) * TEXT_ROOM_Y).toInt()) else 0
    val roomLeft = if (hasInk) inkLeft - roomX else regionLeft
    val roomRight = if (hasInk) inkRight + roomX else regionRight
    val roomTop = if (hasInk) inkTop - roomY else regionTop
    val roomBottom = if (hasInk) inkBottom + roomY else regionBottom
    fun roomLeftOf(y: Int) = max(rowLeft[y], roomLeft)
    fun roomRightOf(y: Int) = min(rowRight[y], roomRight)
    val roomRows = rows.filter { it in roomTop..roomBottom && roomLeftOf(it) <= roomRightOf(it) }
    //    그 안의 몸통(넓은 줄들)에서 위아래를 조금 덜어 낸 띠. 가로는 "대부분의 줄"에 들어가는 범위로 잡는다
    //    — 모든 줄에 다 들어가는 범위로 잡으면 가장자리가 들쭉날쭉한 말풍선(붓 자국 모양 등)에서 지나치게 좁아진다.
    val widestRoom = roomRows.maxOf { roomRightOf(it) - roomLeftOf(it) + 1 }
    val body = roomRows.filter { roomRightOf(it) - roomLeftOf(it) + 1 >= widestRoom * WIDE_ROW_RATIO }
    val inset = ((body.last() - body.first()) * TEXT_BAND_INSET).toInt()
    val textTop = body.first() + inset
    val textBottom = body.last() - inset
    val band = body.filter { it in textTop..textBottom }
    if (band.isEmpty()) return null
    val pad = (widestRoom * 0.03f).toInt()
    val textLeft = band.map { roomLeftOf(it) }.sorted()[band.size * 3 / 4] + pad
    val textRight = band.map { roomRightOf(it) }.sorted()[band.size / 4] - pad
    if (textRight - textLeft < widestRoom * 0.3f || textBottom - textTop < 4) return null

    // 7. 덮을 색. 위쪽 4분의 1과 아래쪽 4분의 1의 평균색이 다르면 그러데이션이다.
    // 평균이 아니라 가운데값: 글자 둘레의 번진 픽셀이 조금만 섞여도 평균은 흰 바탕을 254로 끌어내리고, 그 한 단계가 네모로 비친다
    fun middleColor(fromRow: Int, toRow: Int): Int {
        val tally = ColorTally()
        for (y in fromRow..toRow step 2) {
            if (rowRight[y] < 0) continue
            for (x in rowLeft[y]..rowRight[y] step 2) if (label[y * w + x] == main) tally.add(px[y * w + x])
        }
        return tally.median() ?: ((0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB)
    }
    // 덮는 범위 안에서 잰다 — 덮개가 말풍선의 일부만 덮으므로 바로 그 자리의 색과 같아야 경계가 보이지 않는다
    val coverTop = coverRows.first()
    val coverBottom = coverRows.last()
    val whole = middleColor(coverTop, coverBottom)

    // 바탕이 한 색이 아니면(그러데이션) 덮는 범위를 칸으로 나눠 칸마다의 색을 잰다. 위아래 두 색만 재면
    // 비스듬하거나 둥글게 퍼지는 그러데이션에서 덮은 자리가 네모나게 비쳐 보인다.
    val coverLeft = coverRows.minOf { leftOf(it) }
    val coverRight = coverRows.maxOf { rightOf(it) }
    val spanX = (coverRight - coverLeft).coerceAtLeast(1)
    val spanY = (coverBottom - coverTop).coerceAtLeast(1)
    // 점 하나의 색: 그 둘레(점 간격의 절반 안쪽)에 있는 바탕 픽셀들의 평균. 글자는 바탕이 아니라 빠진다.
    val reachX = (spanX / (TONE_GRID - 1) / 2).coerceAtLeast(2)
    val reachY = (spanY / (TONE_GRID - 1) / 2).coerceAtLeast(2)
    val cells = IntArray(TONE_GRID * TONE_GRID) { node ->
        val nodeX = coverLeft + spanX * (node % TONE_GRID) / (TONE_GRID - 1)
        val nodeY = coverTop + spanY * (node / TONE_GRID) / (TONE_GRID - 1)
        var r = 0L; var g = 0L; var bl2 = 0L; var n = 0
        for (y in (nodeY - reachY).coerceAtLeast(0)..(nodeY + reachY).coerceAtMost(h - 1)) {
            for (x in (nodeX - reachX).coerceAtLeast(0)..(nodeX + reachX).coerceAtMost(w - 1)) {
                if (label[y * w + x] != main) continue
                val c = px[y * w + x]
                r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; bl2 += c and 0xFF; n++
            }
        }
        if (n == 0) 0 else (0xFF shl 24) or (((r + n / 2) / n).toInt() shl 16) or (((g + n / 2) / n).toInt() shl 8) or ((bl2 + n / 2) / n).toInt()
    }
    // 글자에 가려 바탕이 안 보인 점은 이웃 점의 색으로 채운다(채워진 점에서 바깥으로 번져 가며)
    repeat(TONE_GRID * 2) {
        val before = cells.copyOf()
        for (cell in cells.indices) {
            if (before[cell] != 0) continue
            var r = 0; var g = 0; var bl2 = 0; var n = 0
            val cx = cell % TONE_GRID; val cy = cell / TONE_GRID
            for (dy in -1..1) for (dx in -1..1) {
                val nx = cx + dx; val ny = cy + dy
                if (nx !in 0 until TONE_GRID || ny !in 0 until TONE_GRID) continue
                val c = before[ny * TONE_GRID + nx]
                if (c != 0) { r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; bl2 += c and 0xFF; n++ }
            }
            if (n > 0) cells[cell] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (bl2 / n)
        }
    }
    val graded = cells.any { c ->
        c != 0 && (
            abs(((c shr 16) and 0xFF) - ((whole shr 16) and 0xFF)) > GRADIENT_MIN_DIFFERENCE ||
                abs(((c shr 8) and 0xFF) - ((whole shr 8) and 0xFF)) > GRADIENT_MIN_DIFFERENCE ||
                abs((c and 0xFF) - (whole and 0xFF)) > GRADIENT_MIN_DIFFERENCE
            )
    }

    return BubbleRegion(
        background = whole,
        tones = if (graded) IntArray(cells.size) { if (cells[it] == 0) whole else cells[it] } else null,
        left = regionLeft, top = regionTop, right = regionRight, bottom = regionBottom,
        outline = outline,
        textLeft = textLeft, textTop = textTop, textRight = textRight, textBottom = textBottom,
        inkShare = (spanned - filled).toFloat() / spanned,
        inkWidth = inkRight - inkLeft + 1,
        inkHeight = inkBottom - inkTop + 1,
    )
}

/** 잉크가 minInk점 이상인 가로줄이 이어진 구간들(글줄). rowInk[y]는 y번째 줄의 잉크 점 수. */
private fun inkLines(rowInk: IntArray, minInk: Int): List<IntRange> {
    val lines = ArrayList<IntRange>()
    var start = -1
    for (y in 0..rowInk.size) {
        val inked = y < rowInk.size && rowInk[y] >= minInk
        if (inked && start < 0) start = y
        if (!inked && start >= 0) { lines += start until y; start = -1 }
    }
    return lines
}

/** 글줄을 글 덩이로 묶는다: 줄 간격이 줄 높이만 한 이웃 줄끼리 한 덩이. */
private fun inkBlocks(rowInk: IntArray, minInk: Int): List<IntRange> {
    val lines = inkLines(rowInk, minInk)
    if (lines.isEmpty()) return emptyList()
    val blocks = ArrayList<IntRange>()
    var blockStart = lines.first().first
    var previous = lines.first()
    for (line in lines.drop(1)) {
        val lineHeight = max(previous.last - previous.first + 1, line.last - line.first + 1)
        if (line.first - previous.last - 1 > max(3f, lineHeight * LINE_GAP_RATIO)) {
            blocks += blockStart..previous.last
            blockStart = line.first
        }
        previous = line
    }
    blocks += blockStart..previous.last
    return blocks
}

/**
 * 그 범위에서 가장 흔한 색 (빨강, 초록, 파랑). 채널당 16단계로 뭉쳐서 세되, 한 칸만 보지 않고 이웃 칸(한 단계 차이)까지
 * 더해서 견준다 — 그러데이션 바탕은 여러 칸에 나뉘어 담겨서, 칸 하나만 보면 한 칸에 몰린 글자색(검정)에 진다.
 */
private fun dominantColor(grid: PixelGrid, left: Int, top: Int, right: Int, bottom: Int, step: Int): Triple<Int, Int, Int> {
    val w = grid.width
    val px = grid.pixels
    val bins = IntArray(4096)
    for (y in top..bottom step step) for (x in left..right step step) {
        val c = px[y * w + x]
        bins[((c shr 20) and 0xF shl 8) or ((c shr 12) and 0xF shl 4) or ((c shr 4) and 0xF)]++
    }
    var best = 0
    var bestCount = -1
    for (bin in bins.indices) {
        if (bins[bin] == 0) continue
        val r = bin shr 8; val g = (bin shr 4) and 0xF; val b = bin and 0xF
        var count = 0
        for (dr in -1..1) for (dg in -1..1) for (db in -1..1) {
            val nr = r + dr; val ng = g + dg; val nb = b + db
            if (nr in 0..15 && ng in 0..15 && nb in 0..15) count += bins[(nr shl 8) or (ng shl 4) or nb]
        }
        if (count > bestCount) { bestCount = count; best = bin }
    }
    val bestR = best shr 8; val bestG = (best shr 4) and 0xF; val bestB = best and 0xF
    val tally = ColorTally()
    for (y in top..bottom step step) for (x in left..right step step) {
        val c = px[y * w + x]
        if (abs(((c shr 20) and 0xF) - bestR) <= 1 && abs(((c shr 12) and 0xF) - bestG) <= 1 && abs(((c shr 4) and 0xF) - bestB) <= 1) {
            tally.add(c)
        }
    }
    val color = tally.median() ?: return Triple(0, 0, 0)
    return Triple((color shr 16) and 0xFF, (color shr 8) and 0xFF, color and 0xFF)
}

/** 모은 색의 채널별 가운데값. 바탕색을 잴 때 평균 대신 쓴다 — 섞여 든 몇 픽셀에 끌려가지 않는다. */
private class ColorTally {
    private val red = IntArray(256)
    private val green = IntArray(256)
    private val blue = IntArray(256)
    private var count = 0

    fun add(color: Int) {
        red[(color shr 16) and 0xFF]++; green[(color shr 8) and 0xFF]++; blue[color and 0xFF]++; count++
    }

    /** 하나도 안 모였으면 null */
    fun median(): Int? {
        if (count == 0) return null
        fun middle(levels: IntArray): Int {
            var seen = 0
            for (level in levels.indices) { seen += levels[level]; if (seen * 2 >= count) return level }
            return 255
        }
        return (0xFF shl 24) or (middle(red) shl 16) or (middle(green) shl 8) or middle(blue)
    }
}

/**
 * 점들이 퍼진 범위. 양 끝에서 전체의 3%씩은 버린다 — 말풍선 테두리에 걸린 점 몇 개가 범위를 부풀리지 않게.
 * counts[i]는 i번째 줄(또는 칸)에 있는 점의 수.
 */
private fun spreadOf(counts: IntArray): Pair<Int, Int> {
    val total = counts.sum()
    if (total == 0) return 0 to -1
    val trim = total * 3 / 100
    var first = 0
    var seen = 0
    while (seen + counts[first] <= trim) seen += counts[first++]
    var last = counts.lastIndex
    seen = 0
    while (seen + counts[last] <= trim) seen += counts[last--]
    return first to last
}

private const val GROW_STEP = 3

/**
 * 글 상자를 바탕이 이어지는 데까지 사방으로 넓힌다. 반환값은 [left, top, right, bottom].
 *
 * 글자 인식이 준 상자는 글자에 딱 붙어서, 그대로 덮으면 줄 끝의 마침표나 말줄임표가 상자 밖에 남고, 번역을 그 좁은 상자에
 * 맞추면 글씨가 작아진다. 둘레가 같은 바탕색인 동안은 넓혀도 표가 나지 않으므로, 뭔가(테두리·그림)에 닿을 때까지 넓힌다.
 * maxGrowX·maxGrowY는 한쪽으로 넓히는 한도(픽셀).
 * plainShare는 새로 넓히는 가장자리 줄에서 바탕색이어야 하는 몫이다. 0.9처럼 느슨하게 주면 줄 끝의 마침표·말줄임표(줄의 몇 점)는
 * 지나가서 함께 들어오고, 0.97처럼 엄격하게 주면 가느다란 집중선에서도 멈춘다 — 앞의 것은 "지울 범위", 뒤의 것은 "글을 놓을 빈자리"를
 * 잡을 때 쓴다.
 */
fun growOverPlain(
    grid: PixelGrid, left: Int, top: Int, right: Int, bottom: Int, background: Int, maxGrowX: Int, maxGrowY: Int,
    plainShare: Float,
): IntArray {
    val w = grid.width
    val h = grid.height
    val px = grid.pixels
    val bgR = (background shr 16) and 0xFF; val bgG = (background shr 8) and 0xFF; val bgB = background and 0xFF
    fun plain(c: Int) =
        abs(((c shr 16) and 0xFF) - bgR) <= COLOR_TOLERANCE && abs(((c shr 8) and 0xFF) - bgG) <= COLOR_TOLERANCE &&
            abs((c and 0xFF) - bgB) <= COLOR_TOLERANCE
    fun rowIsPlain(y: Int, from: Int, to: Int): Boolean {
        var ok = 0; var n = 0
        for (x in from..to step 2) { n++; if (plain(px[y * w + x])) ok++ }
        return n > 0 && ok >= n * plainShare
    }
    fun columnIsPlain(x: Int, from: Int, to: Int): Boolean {
        var ok = 0; var n = 0
        for (y in from..to step 2) { n++; if (plain(px[y * w + x])) ok++ }
        return n > 0 && ok >= n * plainShare
    }
    var l = left.coerceIn(0, w - 1); var r = right.coerceIn(l, w - 1)
    var t = top.coerceIn(0, h - 1); var b = bottom.coerceIn(t, h - 1)
    val minLeft = (l - maxGrowX).coerceAtLeast(0); val maxRight = (r + maxGrowX).coerceAtMost(w - 1)
    val minTop = (t - maxGrowY).coerceAtLeast(0); val maxBottom = (b + maxGrowY).coerceAtMost(h - 1)
    var canLeft = true; var canRight = true; var canUp = true; var canDown = true
    while (canLeft || canRight || canUp || canDown) {
        if (canLeft) { val next = l - GROW_STEP; if (next >= minLeft && columnIsPlain(next, t, b)) l = next else canLeft = false }
        if (canRight) { val next = r + GROW_STEP; if (next <= maxRight && columnIsPlain(next, t, b)) r = next else canRight = false }
        if (canUp) { val next = t - GROW_STEP; if (next >= minTop && rowIsPlain(next, l, r)) t = next else canUp = false }
        if (canDown) { val next = b + GROW_STEP; if (next <= maxBottom && rowIsPlain(next, l, r)) b = next else canDown = false }
    }
    return intArrayOf(l, t, r, b)
}

// 상자 없는 글을 찾을 때: 창의 이만큼은 한 가지 색(바탕)이어야 한다
private const val OPEN_BACKGROUND_SHARE = 0.72f
// 글줄로 보는 가로줄: 바탕색이 아닌 점이 살펴보는 너비의 이만큼(그리고 최소 몇 점)은 있어야 한다.
// 글자가 놓인 줄은 잉크가 촘촘하고, 글 둘레의 집중선·효과선은 한 줄에 몇 점만 걸친다.
private const val MIN_ROW_INK = 2
private const val MIN_ROW_INK_SHARE = 0.04f
// 줄 사이가 줄 높이의 이 배수 이하면 같은 글 덩이로 묶는다(문단 사이는 보통 이보다 훨씬 벌어진다)
private const val LINE_GAP_RATIO = 1.3f
// 글 덩이의 둘레 안에서 잉크가 차지하는 몫의 상한. 글자는 듬성듬성하다 — 이보다 빽빽하면 그림이다.
private const val MAX_TEXT_INK_SHARE = 0.5f

/**
 * 말풍선이나 상자 없이 고른 바탕(검은 화면의 흰 내레이션 등)에 놓인 글의 둘레를 찾는다.
 *
 * 닫힌 영역이 없으니 번져 나가는 방법은 못 쓴다. 대신 "바탕색이 아닌 점"을 글자로 보고, 가로줄마다 세어
 * 글줄 → 글 덩이로 묶은 뒤 모델의 상자에 가장 가까운 덩이를 고른다. 모델의 상자가 한 덩이만큼 위아래로
 * 밀려 있어도(실제로 그렇게 답하는 일이 잦다) 진짜 글 위에 번역이 놓인다.
 * 바탕이 고르지 않거나 가까운 덩이가 없으면 null.
 */
fun findOpenText(
    grid: PixelGrid, boxLeft: Int, boxTop: Int, boxRight: Int, boxBottom: Int, exactBox: Boolean = false,
): BubbleRegion? {
    val w = grid.width
    val h = grid.height
    val px = grid.pixels
    val boxWidth = (boxRight - boxLeft).coerceAtLeast(1)
    val boxHeight = (boxBottom - boxTop).coerceAtLeast(1)

    // 바탕색: 창 전체에서 가장 흔한 색
    val sampled = ((h - 1) / 3 + 1) * ((w - 1) / 3 + 1)
    val (bgR, bgG, bgB) = dominantColor(grid, 0, 0, w - 1, h - 1, step = 3)
    fun isInk(c: Int) =
        abs(((c shr 16) and 0xFF) - bgR) > COLOR_TOLERANCE ||
            abs(((c shr 8) and 0xFF) - bgG) > COLOR_TOLERANCE ||
            abs((c and 0xFF) - bgB) > COLOR_TOLERANCE
    var plain = 0
    for (y in 0 until h step 3) for (x in 0 until w step 3) if (!isInk(px[y * w + x])) plain++
    if (plain < sampled * OPEN_BACKGROUND_SHARE) return null

    // 글은 상자와 가로로는 대체로 겹친다. 그 범위(조금 넓혀서)만 본다 — 옆 컷의 그림이 끼어들지 않게.
    val colLeft = (boxLeft - boxWidth * 3 / 10).coerceIn(0, w - 1)
    val colRight = (boxRight + boxWidth * 3 / 10).coerceIn(colLeft, w - 1)
    val rowInk = IntArray(h)
    for (y in 0 until h) {
        var count = 0
        for (x in colLeft..colRight) if (isInk(px[y * w + x])) count++
        rowInk[y] = count
    }

    val enoughInk = max(MIN_ROW_INK, ((colRight - colLeft + 1) * MIN_ROW_INK_SHARE).toInt())
    val blocks = inkBlocks(rowInk, minInk = enoughInk)
    if (blocks.isEmpty()) return null

    // 상자에 가장 가까우면서 크기가 엇비슷한 덩이
    val boxCenter = (boxTop + boxBottom) / 2
    val block = blocks
        .filter { (it.last - it.first + 1) in (boxHeight * 0.35f).toInt()..(boxHeight * 2.6f).toInt() }
        .minByOrNull { abs((it.first + it.last) / 2 - boxCenter) }
        ?: return null
    if (abs((block.first + block.last) / 2 - boxCenter) > boxHeight * 1.6f) return null
    // 창의 위나 아래 끝에 닿은 덩이는 어디서 끝나는지 알 수 없다 — 글이 아니라 그림(컷)의 일부일 수 있다.
    // 글은 위아래에 바탕이 남는다.
    if (block.first <= 1 || block.last >= h - 2) return null

    // 가로 범위는 끝의 점 하나까지 잰다 — 마침표처럼 작은 글자가 줄 끝에 따로 떨어져 있다
    var inkLeft = Int.MAX_VALUE
    var inkRight = -1
    var inkCount = 0
    for (y in block) for (x in colLeft..colRight) if (isInk(px[y * w + x])) {
        if (x < inkLeft) inkLeft = x
        if (x > inkRight) inkRight = x
        inkCount++
    }
    if (inkRight < 0 || inkRight - inkLeft < boxWidth * 0.3f) return null
    // 모델의 상자가 글보다 좁거나 옆으로 밀려 있으면 글이 살펴본 범위 밖으로 이어진다. 글자가 끊기는 데(글자 사이보다
    // 훨씬 넓은 빈칸)까지 좌우로 따라간다 — 안 그러면 원문의 끝자락이 덮이지 않고 남는다.
    // 단, 멀리 가지는 않고(상자 너비의 절반까지), 위에서 아래까지 꽉 찬 세로줄(컷의 테두리·그림)을 만나면 멈춘다.
    val blockHeight = block.last - block.first + 1
    fun inkInColumn(x: Int): Int {
        var count = 0
        for (y in block) if (isInk(px[y * w + x])) count++
        return count
    }
    val blockLineHeight = inkLines(rowInk, enoughInk).filter { it.first >= block.first && it.last <= block.last }
        .maxOf { it.last - it.first + 1 }
    val widestGap = max(8, blockLineHeight * 12 / 10)
    // 상자가 기기의 글자 인식에서 온 것이면(정확하다) 따라갈 필요가 없다 — 따라가면 글 옆의 집중선까지 글로 알고 덮는다
    val farthest = if (exactBox) 0 else boxWidth / 2
    val startRight = inkRight
    var x = inkRight + 1
    while (x < w && x - inkRight <= widestGap && x - startRight <= farthest) {
        val ink = inkInColumn(x)
        if (ink > blockHeight * 6 / 10) break
        if (ink > 0) { inkRight = x; inkCount += ink }
        x++
    }
    val startLeft = inkLeft
    x = inkLeft - 1
    while (x >= 0 && inkLeft - x <= widestGap && startLeft - x <= farthest) {
        val ink = inkInColumn(x)
        if (ink > blockHeight * 6 / 10) break
        if (ink > 0) { inkLeft = x; inkCount += ink }
        x--
    }
    // 글자는 듬성듬성하다. 둘레 안이 잉크로 빽빽하면 글이 아니라 그림이다.
    if (inkCount > (inkRight - inkLeft + 1L) * blockHeight * MAX_TEXT_INK_SHARE) return null

    // 글자 둘레에 줄 높이의 일부만큼 여유를 둔다(획의 번진 가장자리까지 지워지게)
    val lineHeight = inkLines(rowInk, enoughInk).filter { it.first >= block.first && it.last <= block.last }
        .maxOf { it.last - it.first + 1 }
    val pad = max(3, lineHeight * 4 / 10)
    val left = (inkLeft - pad).coerceAtLeast(0)
    val right = (inkRight + pad).coerceAtMost(w - 1)
    val top = (block.first - pad).coerceAtLeast(0)
    val bottom = (block.last + pad).coerceAtMost(h - 1)
    return BubbleRegion(
        background = (0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB,
        left = left, top = top, right = right, bottom = bottom,
        outline = intArrayOf(left, top, left, bottom + 1, right + 1, bottom + 1, right + 1, top),
        textLeft = left, textTop = top, textRight = right, textBottom = bottom,
        inkShare = inkCount.toFloat() / ((right - left + 1) * (bottom - top + 1)),
    )
}
