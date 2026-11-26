package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.translate.PixelGrid
import com.kanenashitogeari.nekots.translate.TONE_GRID
import com.kanenashitogeari.nekots.translate.growOverPlain
import com.kanenashitogeari.nekots.translate.findBubble
import com.kanenashitogeari.nekots.translate.findOpenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val WHITE = 0xFFFFFFFF.toInt()
private const val BLACK = 0xFF000000.toInt()
private const val ART = 0xFFB08060.toInt()

/** 색을 칠해 가며 시험용 그림을 만든다 */
private class Canvas(val width: Int, val height: Int, fill: Int) {
    val pixels = IntArray(width * height) { fill }
    fun rect(l: Int, t: Int, r: Int, b: Int, color: Int) {
        for (y in t..b) for (x in l..r) pixels[y * width + x] = color
    }
    /** 검은 테두리를 두른 타원 말풍선 */
    fun bubble(cx: Int, cy: Int, rx: Int, ry: Int, fill: Int = WHITE) {
        for (y in 0 until height) for (x in 0 until width) {
            val d = (x - cx).toDouble() * (x - cx) / (rx * rx) + (y - cy).toDouble() * (y - cy) / (ry * ry)
            if (d <= 1.0) pixels[y * width + x] = if (d > 0.9) BLACK else fill
        }
    }
    /** 글자 흉내: 띄엄띄엄 놓인 토막들. 실제 글자처럼 자리의 4분의 1쯤만 잉크다. */
    fun text(l: Int, t: Int, r: Int, b: Int, color: Int = BLACK) {
        for (y in t..b step 8) for (x in l..r - 10 step 20) rect(x, y, x + 10, y + 3, color)
    }
    fun grid() = PixelGrid(width, height, pixels)
}

class BubbleShapeTest {
    @Test
    fun `어긋난 상자에서도 말풍선 안쪽 전체를 찾는다`() {
        val canvas = Canvas(400, 300, ART).apply {
            bubble(200, 150, 140, 90)
            text(130, 120, 270, 180)
        }
        // 모델의 상자가 오른쪽 아래로 밀리고 글보다 작다
        val region = findBubble(canvas.grid(), 180, 150, 300, 200)!!

        assertEquals(WHITE, region.background)
        // 안쪽 영역은 테두리 바로 안까지(타원 반지름의 약 95%)
        assertTrue(abs(region.left - 67) <= 6 && abs(region.right - 333) <= 6)
        assertTrue(abs(region.top - 65) <= 6 && abs(region.bottom - 235) <= 6)
        // 글 자리는 원문 글자를 전부 품고, 말풍선 밖으로 나가지 않는다
        assertTrue(region.textLeft >= region.left && region.textRight <= region.right)
        assertTrue(region.textTop in 66..120 && region.textBottom in 180..234)
        assertTrue(region.textRight - region.textLeft > 140)
    }

    @Test
    fun `덮을 모양은 말풍선 안쪽만 덮는다 - 테두리와 바깥 그림은 건드리지 않는다`() {
        val canvas = Canvas(400, 300, ART).apply { bubble(200, 150, 140, 90); text(130, 120, 270, 180) }
        val region = findBubble(canvas.grid(), 150, 110, 250, 190)!!
        val points = region.outline.toList().chunked(2)
        // 다각형의 모든 꼭짓점이 흰 안쪽이거나 그 바로 옆(테두리 안쪽 가장자리)이다
        points.forEach { (x, y) ->
            val d = (x - 200.0) * (x - 200.0) / (140.0 * 140.0) + (y - 150.0) * (y - 150.0) / (90.0 * 90.0)
            assertTrue("꼭짓점 ($x,$y)이 말풍선 밖", d <= 0.93)
        }
        // 위에서 아래로, 다시 아래에서 위로 한 바퀴
        assertTrue(points.size >= 20)
        assertEquals(points.first()[1], points.last()[1])
    }

    @Test
    fun `네모난 내레이션 상자와 어두운 배경도 찾는다`() {
        val navy = 0xFF141446.toInt()
        val canvas = Canvas(400, 200, ART).apply {
            rect(50, 40, 350, 160, navy)
            text(90, 80, 310, 120, WHITE)
        }
        val region = findBubble(canvas.grid(), 100, 70, 300, 130)!!
        assertEquals(navy, region.background)
        assertEquals(50, region.left); assertEquals(350, region.right)
        assertEquals(40, region.top); assertEquals(160, region.bottom)
    }

    @Test
    fun `꼬리는 덮되 글 자리에서는 뺀다`() {
        val canvas = Canvas(400, 400, ART).apply {
            bubble(200, 150, 140, 90)
            rect(190, 225, 210, 330, WHITE)   // 아래로 길게 뻗은 꼬리(테두리 없이 이어 붙임)
            text(130, 120, 270, 180)
        }
        val region = findBubble(canvas.grid(), 130, 110, 270, 190)!!
        assertTrue("꼬리 끝까지 영역에 든다", region.bottom >= 325)
        assertTrue("글 자리는 몸통 안", region.textBottom <= 235)
    }

    @Test
    fun `그림 위의 효과음은 말풍선이 아니다`() {
        // 바탕이 고르지 않다: 세로 줄무늬 그림 위에 글자
        val canvas = Canvas(300, 200, ART).apply {
            for (x in 0 until 300 step 8) rect(x, 0, x + 3, 199, 0xFF305070.toInt())
            for (x in 4 until 300 step 16) rect(x, 0, x + 3, 199, 0xFF80A040.toInt())
            text(100, 60, 200, 140, WHITE)
        }
        assertNull(findBubble(canvas.grid(), 90, 50, 210, 150))
    }

    @Test
    fun `굵은 글자 자체를 말풍선으로 착각하지 않는다`() {
        // 고른 바탕(그림) 위에 흰 글자가 상자를 절반 넘게 채운다 — 가장 흔한 색이 글자색이 되는 경우
        val canvas = Canvas(300, 200, ART).apply {
            for (x in 60..220 step 40) rect(x, 60, x + 26, 140, WHITE)
        }
        assertNull(findBubble(canvas.grid(), 60, 60, 246, 140))
    }

    @Test
    fun `테두리 없이 흰 여백에 놓인 글은 말풍선이 아니다`() {
        val canvas = Canvas(400, 300, WHITE).apply { text(130, 120, 270, 180) }
        assertNull(findBubble(canvas.grid(), 120, 110, 280, 190))
    }

    @Test
    fun `그림 끝에 잘린 말풍선은 그 변에 닿아도 된다`() {
        val canvas = Canvas(300, 300, ART).apply { bubble(40, 150, 140, 90); text(10, 120, 120, 180) }
        assertNull(findBubble(canvas.grid(), 10, 110, 120, 190))
        val region = findBubble(canvas.grid(), 10, 110, 120, 190, imageEdgeLeft = true)!!
        assertEquals(0, region.left)
    }

    @Test
    fun `말풍선 안에 글이 얼마나 있는지 알려 준다 - 빈 영역과 구분하려고`() {
        val withText = Canvas(400, 300, ART).apply { bubble(200, 150, 140, 90); text(130, 120, 270, 180) }
        val empty = Canvas(400, 300, ART).apply { bubble(200, 150, 140, 90) }
        assertTrue(findBubble(withText.grid(), 150, 110, 250, 190)!!.inkShare > 0.02f)
        assertTrue(findBubble(empty.grid(), 150, 110, 250, 190)!!.inkShare < 0.005f)
    }

    @Test
    fun `그러데이션으로 칠한 말풍선도 전체를 찾고 위아래 색을 알려 준다`() {
        val canvas = Canvas(400, 300, ART).apply {
            bubble(200, 150, 140, 90)
            // 위는 밝은 회청색, 아래로 갈수록 어두워진다(한 줄에 한 단계씩)
            for (y in 0 until 300) for (x in 0 until 400) if (pixels[y * 400 + x] == WHITE) {
                val shade = 230 - (y - 60) * 100 / 180
                pixels[y * 400 + x] = (0xFF shl 24) or ((shade - 20) shl 16) or ((shade - 10) shl 8) or shade
            }
            text(130, 120, 270, 180)
        }
        val region = findBubble(canvas.grid(), 150, 110, 250, 190)!!

        assertTrue("위아래 끝까지 잡힌다", region.top <= 72 && region.bottom >= 228)
        // 덮는 범위의 색을 칸별로 알려 준다: 맨 윗줄 칸이 맨 아랫줄 칸보다 밝다
        val tones = region.tones!!
        assertEquals(TONE_GRID * TONE_GRID, tones.size)
        val topRow = tones.take(TONE_GRID).map { it and 0xFF }.average()
        val bottomRow = tones.takeLast(TONE_GRID).map { it and 0xFF }.average()
        assertTrue("위가 아래보다 밝다 ($topRow / $bottomRow)", topRow - bottomRow > 15)
    }

    @Test
    fun `한 색으로 칠한 말풍선은 색 모눈이 없다`() {
        val canvas = Canvas(400, 300, ART).apply { bubble(200, 150, 140, 90); text(130, 120, 270, 180) }
        assertNull(findBubble(canvas.grid(), 150, 110, 250, 190)!!.tones)
    }

    @Test
    fun `글 상자를 바탕 따라 넓힌다 - 줄 끝의 점은 지나가고 테두리에서 멈춘다`() {
        // 검은 바탕. 글은 (150~250, 100~143), 그 오른쪽에 떨어진 마침표, 훨씬 오른쪽에 흰 세로 테두리
        val canvas = Canvas(500, 240, BLACK).apply {
            text(150, 100, 250, 140, WHITE)
            rect(262, 136, 265, 139, WHITE)
            rect(300, 0, 304, 239, WHITE)
        }
        // 글자 인식이 준 상자: 글자에 딱 붙어 있고 마침표는 빠졌다
        val grown = growOverPlain(canvas.grid(), 150, 100, 250, 144, BLACK, maxGrowX = 120, maxGrowY = 60, plainShare = 0.9f)

        assertTrue("마침표를 품는다", grown[2] >= 266)
        assertTrue("테두리는 넘지 않는다", grown[2] < 300)
        assertTrue("왼쪽·위·아래는 한도까지 (${grown.toList()})", grown[0] <= 36 && grown[1] <= 44 && grown[3] >= 198)

        // 글 놓을 빈자리를 찾을 때는 엄격하게: 점 하나에도 멈춘다
        val strict = growOverPlain(canvas.grid(), 150, 100, 250, 144, BLACK, maxGrowX = 120, maxGrowY = 60, plainShare = 0.97f)
        assertTrue("마침표 앞에서 멈춘다 (${strict.toList()})", strict[2] < 262)
    }

    @Test
    fun `바탕이 흰 컷 안의 대사 - 컷 전체가 아니라 대사가 있는 자리만 덮는다`() {
        // 테두리로 닫힌 흰 컷. 위쪽과 아래쪽에 선 그림이 있고 가운데에 대사가 있다.
        val panel = Canvas(600, 500, ART).apply {
            rect(20, 20, 580, 480, BLACK); rect(26, 26, 574, 474, WHITE)
            for (i in 0 until 5) rect(60 + i * 90, 60, 120 + i * 90, 64, BLACK)
            for (i in 0 until 5) rect(60 + i * 90, 430, 120 + i * 90, 434, BLACK)
            text(230, 230, 370, 270)
        }
        val region = findBubble(panel.grid(), 230, 225, 370, 275)!!

        // 영역은 컷 전체지만
        assertTrue(region.left <= 30 && region.right >= 570 && region.top <= 30 && region.bottom >= 470)
        // 이 대사의 글자는 가운데에만 있고
        assertTrue("글자 범위 ${region.inkWidth}x${region.inkHeight}", region.inkWidth in 120..160 && region.inkHeight in 35..60)
        // 덮개는 그 둘레까지만이다 — 위아래의 그림은 건드리지 않는다
        val ys = region.outline.filterIndexed { index, _ -> index % 2 == 1 }
        val xs = region.outline.filterIndexed { index, _ -> index % 2 == 0 }
        assertTrue("덮개 세로 ${ys.min()}..${ys.max()}", ys.min() > 150 && ys.max() < 350)
        assertTrue("덮개 가로 ${xs.min()}..${xs.max()}", xs.min() > 150 && xs.max() < 450)
        // 번역 글 자리는 덮개보다 넉넉하다
        assertTrue(region.textRight - region.textLeft > xs.max() - xs.min())
    }

    @Test
    fun `상자 없이 검은 바탕에 놓인 글 - 모델의 상자가 한 덩이만큼 밀려 있어도 진짜 글을 찾는다`() {
        val canvas = Canvas(600, 500, BLACK).apply { text(180, 100, 420, 150, WHITE) }
        // 모델은 글이 80픽셀 아래에 있다고 답했다
        val region = findOpenText(canvas.grid(), 180, 180, 420, 230)!!

        assertEquals(BLACK, region.background)
        assertTrue("글의 위아래를 품는다", region.top in 85..100 && region.bottom in 147..170)
        assertTrue("글의 좌우를 품는다", region.left in 165..180 && region.right in 410..435)
    }

    @Test
    fun `글 덩이가 둘이면 상자에 가까운 쪽을 고른다`() {
        val canvas = Canvas(600, 600, BLACK).apply {
            text(180, 80, 420, 130, WHITE)
            text(180, 380, 420, 430, WHITE)
        }
        val region = findOpenText(canvas.grid(), 180, 330, 420, 380)!!
        assertTrue(region.top in 360..380 && region.bottom in 425..450)
    }

    @Test
    fun `가까운 글이 없거나 바탕이 고르지 않으면 찾지 않는다`() {
        val farAway = Canvas(600, 800, BLACK).apply { text(180, 60, 420, 110, WHITE) }
        assertNull(findOpenText(farAway.grid(), 180, 500, 420, 550))

        val busy = Canvas(300, 200, ART).apply {
            for (x in 0 until 300 step 8) rect(x, 0, x + 3, 199, 0xFF305070.toInt())
            for (x in 4 until 300 step 16) rect(x, 0, x + 3, 199, 0xFF80A040.toInt())
        }
        assertNull(findOpenText(busy.grid(), 90, 50, 210, 150))
    }
}
