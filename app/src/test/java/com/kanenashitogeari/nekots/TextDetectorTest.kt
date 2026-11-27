package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.translate.OcrBlock
import com.kanenashitogeari.nekots.translate.TextLine
import com.kanenashitogeari.nekots.translate.linesFromMap
import com.kanenashitogeari.nekots.translate.missedPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextDetectorTest {
    /** width×height 확률 지도. 네모마다 (left, top, right, bottom, 확률)로 칠한다. */
    private fun mapOf(width: Int, height: Int, vararg patches: List<Number>): FloatArray {
        val map = FloatArray(width * height)
        for ((left, top, right, bottom, value) in patches) {
            for (y in top.toInt()..bottom.toInt()) for (x in left.toInt()..right.toInt()) map[y * width + x] = value.toFloat()
        }
        return map
    }

    @Test
    fun `확률 지도에서 이어진 덩어리마다 글줄 하나를 뽑는다`() {
        val map = mapOf(
            200, 100,
            listOf(20, 20, 119, 29, 0.9f),    // 글줄 (100×10)
            listOf(20, 40, 99, 49, 0.9f),     // 그 아랫줄 — 떨어져 있으니 따로
            listOf(150, 70, 190, 80, 0.45f),  // 기준은 넘지만 확률이 낮다 → 버린다
            listOf(5, 90, 6, 91, 0.9f),       // 너무 작다 → 버린다
        )
        val lines = linesFromMap(map, 200, 100, scaleX = 1f, scaleY = 1f).sortedBy { it.top }

        assertEquals(2, lines.size)
        // 모델이 가늘게 칠한 만큼 사방으로 넓힌다: 100×10 → 넓이×1.5÷둘레 = 6.8px
        val first = lines.first()
        assertTrue("위로 넓힘 (${first.top})", first.top in 12..14)
        assertTrue("왼쪽으로 넓힘 (${first.left})", first.left in 12..14)
        assertTrue("오른쪽으로 넓힘 (${first.right})", first.right in 125..128)
        assertTrue(first.score > 0.85f)
    }

    @Test
    fun `지도 좌표를 그림 좌표로 되돌린다`() {
        val map = mapOf(100, 50, listOf(10, 10, 59, 14, 0.9f))
        // 그림이 지도의 두 배 크기
        val line = linesFromMap(map, 100, 50, scaleX = 2f, scaleY = 2f).single()
        assertTrue("(${line.left},${line.top})-(${line.right},${line.bottom})", line.left in 10..16 && line.right in 122..130 && line.bottom in 32..38)
    }

    @Test
    fun `주 인식기가 이미 찾은 글과 큰 효과음은 놓친 자리가 아니다`() {
        val lines = listOf(
            // 주 인식기가 찾은 말풍선의 두 줄
            TextLine(100, 100, 300, 118, 0.98f), TextLine(110, 120, 290, 138, 0.97f),
            // 주 인식기가 놓친 대사 세 줄(한 말풍선)
            TextLine(400, 500, 560, 512, 0.96f), TextLine(396, 514, 564, 526, 0.95f), TextLine(410, 528, 550, 540, 0.95f),
            // 큰 효과음
            TextLine(200, 700, 480, 830, 0.99f),
        )
        val found = listOf(OcrBlock(102, 102, 298, 136, "ALREADY READ", lineHeight = 16))

        val places = missedPlaces(lines, found, imageWidth = 720)

        assertEquals(1, places.size)
        val place = places.single()
        // 세 줄이 한 자리로 묶인다
        assertEquals(listOf(396, 500, 564, 540), listOf(place.left, place.top, place.right, place.bottom))
        assertEquals("", place.text)
    }

    @Test
    fun `다시 읽어 볼 자리는 확률이 높은 것부터 몇 곳만`() {
        // 서로 떨어진 글줄 열 개
        val lines = (0 until 10).map { TextLine(50, 100 + it * 80, 250, 114 + it * 80, 0.7f + it * 0.02f) }
        val places = missedPlaces(lines, emptyList(), imageWidth = 720)
        assertEquals(6, places.size)
        // 확률이 가장 낮은 맨 위 네 줄이 빠진다
        assertEquals(100 + 4 * 80, places.minOf { it.top })
    }
}
