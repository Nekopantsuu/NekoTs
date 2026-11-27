package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.translate.BubbleFormatException
import com.kanenashitogeari.nekots.translate.OcrBlock
import com.kanenashitogeari.nekots.translate.bandsOf
import com.kanenashitogeari.nekots.translate.dropRepeats
import com.kanenashitogeari.nekots.translate.mergeBlocks
import com.kanenashitogeari.nekots.translate.parseAnswer
import com.kanenashitogeari.nekots.translate.parseBubbles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleParserTest {
    @Test
    fun `약속한 형식 - 0에서 1000 사이 좌표를 비율로 바꾼다`() {
        val bubbles = parseBubbles("""{"items":[{"box":[100,200,300,600],"dst":"안녕"}]}""", 800, 1200)
        assertEquals(1, bubbles.size)
        with(bubbles[0]) {
            assertEquals(0.2f, left, 0.001f)
            assertEquals(0.1f, top, 0.001f)
            assertEquals(0.6f, right, 0.001f)
            assertEquals(0.3f, bottom, 0.001f)
            assertEquals("안녕", text)
        }
    }

    @Test
    fun `코드 블록으로 감싸고 앞뒤에 말을 붙여도 읽는다`() {
        val raw = "번역 결과입니다:\n```json\n{\"items\":[{\"box\":[0,0,500,500],\"dst\":\"가\"}]}\n```\n끝."
        assertEquals("가", parseBubbles(raw, 100, 100).single().text)
    }

    @Test
    fun `배열만 주거나 키 이름이 달라도 읽는다`() {
        val raw = """[{"box_2d":[10,10,200,200],"translation":"나"},{"bbox":[300,300,500,500],"text":"다"}]"""
        assertEquals(listOf("나", "다"), parseBubbles(raw, 100, 100).map { it.text })
    }

    @Test
    fun `좌표가 픽셀이면 보낸 그림 크기로 나눈다`() {
        // 1000을 넘는 값이 있으면 픽셀로 본다: 가로 2000, 세로 3000 그림
        val bubble = parseBubbles("""{"items":[{"box":[1500,500,3000,1000],"dst":"라"}]}""", 2000, 3000).single()
        assertEquals(0.25f, bubble.left, 0.001f)
        assertEquals(0.5f, bubble.top, 0.001f)
        assertEquals(0.5f, bubble.right, 0.001f)
        assertEquals(1f, bubble.bottom, 0.001f)
    }

    @Test
    fun `좌표가 0에서 1 사이 비율이면 그대로 쓴다`() {
        val bubble = parseBubbles("""{"items":[{"box":[0.1,0.2,0.3,0.4],"dst":"마"}]}""", 500, 500).single()
        assertEquals(0.2f, bubble.left, 0.001f)
        assertEquals(0.3f, bubble.bottom, 0.001f)
    }

    @Test
    fun `뒤집힌 좌표는 바로잡고 범위를 넘으면 자른다`() {
        val bubble = parseBubbles("""{"items":[{"box":[400,900,100,-50],"dst":"바"}]}""", 100, 100).single()
        assertEquals(0f, bubble.left, 0.001f)
        assertEquals(0.1f, bubble.top, 0.001f)
        assertEquals(0.9f, bubble.right, 0.001f)
        assertEquals(0.4f, bubble.bottom, 0.001f)
    }

    @Test
    fun `글이 비었거나 상자가 없거나 너무 작은 항목은 버린다`() {
        val raw = """{"items":[
            {"box":[0,0,500,500],"dst":"  "},
            {"dst":"상자 없음"},
            {"box":[10,10,11,11],"dst":"점"},
            {"box":[0,0,500],"dst":"좌표 셋"},
            {"box":[0,0,500,500],"dst":"남는 것"}
        ]}"""
        assertEquals(listOf("남는 것"), parseBubbles(raw, 100, 100).map { it.text })
    }

    @Test
    fun `글이 없는 그림은 빈 목록`() {
        assertTrue(parseBubbles("""{"items":[]}""", 100, 100).isEmpty())
    }

    @Test
    fun `JSON이 아니면 형식 오류`() {
        assertThrows(BubbleFormatException::class.java) { parseBubbles("죄송하지만 이 그림은 번역할 수 없습니다.", 100, 100) }
        assertThrows(BubbleFormatException::class.java) { parseBubbles("""{"error":"no"}""", 100, 100) }
    }

    @Test
    fun `번호를 붙여 보낸 글 덩이의 번역은 번호로, 모델이 따로 찾은 글은 위치로 읽는다`() {
        val raw = """{"items":[{"id":1,"dst":"안녕"},{"id":2,"dst":""},{"id":"3","dst":"잘 가"}],
            "extra":[{"box":[100,200,300,600],"dst":"기기가 못 찾은 글"}]}"""
        val answer = parseAnswer(raw, 800, 1200)

        assertEquals(mapOf(1 to "안녕", 2 to "", 3 to "잘 가"), answer.byId)
        assertEquals(listOf("기기가 못 찾은 글"), answer.located.map { it.text })
        assertEquals(0.2f, answer.located.single().left, 0.001f)
    }

    @Test
    fun `따로 찾은 글이 없으면 위치 목록은 비어 있다`() {
        val answer = parseAnswer("""{"items":[{"id":1,"dst":"가"}],"extra":[]}""", 100, 100)
        assertEquals(mapOf(1 to "가"), answer.byId)
        assertTrue(answer.located.isEmpty())
    }

    @Test
    fun `한 말풍선의 글이 위아래 두 덩이로 나뉘어 읽히면 합친다`() {
        val merged = mergeBlocks(
            listOf(
                OcrBlock(100, 100, 300, 140, "HOW GOOD TO HAVE", lineHeight = 18),
                OcrBlock(120, 148, 280, 170, "COME TO OUR TOWN!", lineHeight = 18),
                // 한참 아래의 다른 말풍선
                OcrBlock(110, 400, 290, 440, "THANK YOU", lineHeight = 18),
                // 옆에 나란히 놓인 다른 말풍선(가로로 겹치지 않는다)
                OcrBlock(500, 110, 700, 150, "WHAT?!", lineHeight = 18),
            ),
        )
        assertEquals(3, merged.size)
        val joined = merged.first { it.text.startsWith("HOW") }
        assertEquals("HOW GOOD TO HAVE COME TO OUR TOWN!", joined.text)
        assertEquals(100, joined.left); assertEquals(100, joined.top)
        assertEquals(300, joined.right); assertEquals(170, joined.bottom)
    }

    @Test
    fun `대사 위에 걸쳐 그린 큰 효과음은 대사와 합치지 않는다`() {
        val merged = mergeBlocks(
            listOf(
                // 효과음이 말풍선 윗부분에 겹쳐 있다(간격이 없다)
                OcrBlock(190, 600, 440, 700, "CLACK", lineHeight = 100),
                OcrBlock(140, 690, 300, 730, "OKAY, TIME TO GO! I'M HEADING OUT!", lineHeight = 17),
            ),
        )
        assertEquals(listOf("CLACK", "OKAY, TIME TO GO! I'M HEADING OUT!"), merged.map { it.text })
    }

    @Test
    fun `글자 없이 점만 있는 줄은 높이가 작아도 앞 대사에 잇는다`() {
        val merged = mergeBlocks(
            listOf(
                OcrBlock(100, 100, 300, 140, "I THOUGHT SO", lineHeight = 18),
                OcrBlock(180, 146, 220, 152, "...", lineHeight = 5),
            ),
        )
        assertEquals(listOf("I THOUGHT SO ..."), merged.map { it.text })
    }

    @Test
    fun `글자를 읽을 띠 - 겹치게 자르고 그림 끝까지 덮는다`() {
        assertEquals(listOf(0 until 800), bandsOf(720, 800))   // 띠 하나보다 조금 큰 정도는 통째로
        val bands = bandsOf(720, 2000)
        assertEquals(0, bands.first().first)
        assertEquals(1999, bands.last().last)
        bands.zipWithNext().forEach { (a, b) -> assertTrue("이웃 띠가 겹친다", b.first < a.last) }
        assertTrue(bands.all { it.last - it.first + 1 == 720 })
    }

    @Test
    fun `겹친 띠에서 두 번 읽힌 글은 큰 쪽만 남긴다`() {
        val kept = dropRepeats(
            listOf(
                OcrBlock(100, 480, 300, 500, "HOW GOOD", lineHeight = 18),              // 윗띠에서 잘려 읽힌 것
                OcrBlock(100, 480, 300, 540, "HOW GOOD TO HAVE YOU", lineHeight = 18),  // 아랫띠에서 온전히 읽힌 것
                OcrBlock(400, 900, 600, 940, "THANK YOU", lineHeight = 18),
            ),
        )
        assertEquals(setOf("HOW GOOD TO HAVE YOU", "THANK YOU"), kept.map { it.text }.toSet())
    }
}
