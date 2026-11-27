package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.llm.Lang
import com.kanenashitogeari.nekots.translate.Bubble
import com.kanenashitogeari.nekots.translate.OcrBlock
import com.kanenashitogeari.nekots.translate.StoryContext
import com.kanenashitogeari.nekots.translate.StoryLine
import com.kanenashitogeari.nekots.translate.borrowDepth
import com.kanenashitogeari.nekots.translate.systemPrompt
import com.kanenashitogeari.nekots.translate.userPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryContextTest {
    private fun bubble(text: String, source: String = "") =
        Bubble(x = 0f, y = 0f, w = 0.1f, h = 0.1f, t = text, bg = "#ffffff", fg = "#000000", src = source)

    private fun StoryContext.translationsBefore(order: Long) = before(order).map { it.translation }

    @Test
    fun `끝난 순서가 아니라 페이지에서의 위치 순서로 앞 대사를 준다`() {
        val story = StoryContext()
        // 아래 그림(3000)이 위 그림(1000)보다 먼저 끝났다
        story.put(3000, listOf(bubble("셋째")))
        story.put(1000, listOf(bubble("첫째"), bubble("둘째")))

        assertEquals(listOf("첫째", "둘째"), story.translationsBefore(3000))
        assertEquals(listOf("첫째", "둘째", "셋째"), story.translationsBefore(5000))
        // 맨 위 그림은 앞 대사가 없다
        assertEquals(emptyList<String>(), story.translationsBefore(1000))
    }

    @Test
    fun `같은 그림을 다시 번역하면 그 자리의 줄이 바뀐다`() {
        val story = StoryContext()
        story.put(1000, listOf(bubble("옛 번역")))
        story.put(1000, listOf(bubble("새 번역")))
        assertEquals(listOf("새 번역"), story.translationsBefore(2000))
    }

    @Test
    fun `가까운 줄만 남기고, 줄바꿈은 한 줄로 편다`() {
        val story = StoryContext()
        (1..30).forEach { story.put(it * 100L, listOf(bubble("줄 $it"))) }
        story.put(5000, listOf(bubble("두 줄로\n나뉜 대사")))
        val lines = story.translationsBefore(9000)
        assertEquals(20, lines.size)
        assertEquals("두 줄로 나뉜 대사", lines.last())
        assertEquals("줄 12", lines.first())
    }

    @Test
    fun `다음 화로 넘어가면 앞 화의 끝 대사만 맨 앞에 남는다`() {
        val story = StoryContext()
        (1..12).forEach { story.put(it * 100L, listOf(bubble("앞 화 $it"))) }
        // 아직 번역이 안 끝난 줄은 다음 화로 가져가지 않는다
        story.putSource(1300, listOf("STILL WAITING"))
        story.startNewPage()
        story.put(100, listOf(bubble("새 화 1")))

        val lines = story.translationsBefore(200)
        assertEquals(9, lines.size)
        assertEquals("앞 화 5", lines.first())
        assertEquals("새 화 1", lines.last())
    }

    @Test
    fun `번역이 아직 안 끝난 앞 장면은 원문만이라도 준다`() {
        val story = StoryContext()
        story.put(1000, listOf(bubble("왔어?", source = "YOU CAME?")))
        // 바로 앞 장은 글자만 읽었고 번역은 아직 돌고 있다
        story.putSource(2000, listOf("WHERE WERE YOU?"))
        assertEquals(
            listOf(StoryLine("YOU CAME?", "왔어?"), StoryLine("WHERE WERE YOU?", "")),
            story.before(3000),
        )

        // 번역이 끝나면 그 자리가 번역으로 바뀐다
        story.put(2000, listOf(bubble("어디 갔었어?", source = "WHERE WERE YOU?")))
        assertEquals(StoryLine("WHERE WERE YOU?", "어디 갔었어?"), story.before(3000).last())

        // 다시 번역하는 동안에는 앞서 끝난 번역을 원문만으로 덮어쓰지 않는다
        story.putSource(2000, listOf("WHERE WERE YOU?"))
        assertEquals("어디 갔었어?", story.before(3000).last().translation)
    }

    @Test
    fun `앞 대사는 원문과 번역의 짝으로 보낸다`() {
        val korean = Lang("한국어", "Korean")
        val story = StoryContext().apply {
            put(1000, listOf(bubble("민수야, 왔어?", source = "MINSU, YOU CAME?"), bubble("위치를 짐작한 대사")))
            putSource(2000, listOf("WHERE WERE YOU?"))
        }
        val prompt = userPrompt(korean, story, 3000, listOf(OcrBlock(0, 0, 10, 10, "I WAS BUSY.", 10)))

        assertTrue(prompt.contains("- MINSU, YOU CAME? => 민수야, 왔어?\n"))
        // 원문을 모르는 줄은 번역만, 번역이 안 끝난 줄은 원문만
        assertTrue(prompt.contains("- 위치를 짐작한 대사\n"))
        assertTrue(prompt.contains("- WHERE WERE YOU? => (not translated yet)\n"))
        assertTrue(prompt.contains("1: I WAS BUSY.\n"))
        // 앞 대사가 없으면 그 단락은 아예 없다
        assertFalse(userPrompt(korean, StoryContext(), 3000, emptyList()).contains("=>"))
    }

    @Test
    fun `말투 지침은 번역할 언어의 것만 들어간다`() {
        val korean = systemPrompt(Lang("한국어", "Korean"))
        assertTrue(korean.contains("존댓말과 반말"))
        assertFalse(korean.contains("敬語"))
        assertTrue(systemPrompt(Lang("日本語", "Japanese")).contains("敬語"))
        // 따로 적지 않은 언어도 공통 규칙과 답 형식은 그대로다
        val thai = systemPrompt(Lang("ไทย", "Thai"))
        assertTrue(thai.contains("into Thai") && thai.contains("Rules for \"items\"") && !thai.contains("존댓말"))
    }

    @Test
    fun `이웃 그림에서는 걸쳐 있는 덩어리가 끝나는 줄까지만 빌린다`() {
        // 경계에서 0~39줄은 말풍선이 걸쳐 있고 40번째 줄부터 여백
        assertEquals(40, borrowDepth(available = 1000, cap = 500) { depth -> depth >= 40 })
        // 끝없이 그림이 이어지면 상한까지만
        assertEquals(500, borrowDepth(available = 1000, cap = 500) { false })
        // 이웃 그림이 상한보다 짧으면 그 높이까지
        assertEquals(120, borrowDepth(available = 120, cap = 500) { false })
        // 이웃의 첫 줄이 여백이면 빌릴 것이 없다
        assertEquals(0, borrowDepth(available = 1000, cap = 500) { true })
    }
}
