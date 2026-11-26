package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.translate.BubbleFormatException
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
}
