package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.translate.Bubble
import com.kanenashitogeari.nekots.translate.StoryContext
import com.kanenashitogeari.nekots.translate.borrowDepth
import org.junit.Assert.assertEquals
import org.junit.Test

class StoryContextTest {
    private fun bubble(text: String) = Bubble(x = 0f, y = 0f, w = 0.1f, h = 0.1f, t = text, bg = "#ffffff", fg = "#000000")

    @Test
    fun `끝난 순서가 아니라 페이지에서의 위치 순서로 앞 대사를 준다`() {
        val story = StoryContext()
        // 아래 그림(3000)이 위 그림(1000)보다 먼저 끝났다
        story.put(3000, listOf(bubble("셋째")))
        story.put(1000, listOf(bubble("첫째"), bubble("둘째")))

        assertEquals(listOf("첫째", "둘째"), story.before(3000))
        assertEquals(listOf("첫째", "둘째", "셋째"), story.before(5000))
        // 맨 위 그림은 앞 대사가 없다
        assertEquals(emptyList<String>(), story.before(1000))
    }

    @Test
    fun `같은 그림을 다시 번역하면 그 자리의 줄이 바뀐다`() {
        val story = StoryContext()
        story.put(1000, listOf(bubble("옛 번역")))
        story.put(1000, listOf(bubble("새 번역")))
        assertEquals(listOf("새 번역"), story.before(2000))
    }

    @Test
    fun `가까운 줄만 남기고, 줄바꿈은 한 줄로 편다`() {
        val story = StoryContext()
        (1..30).forEach { story.put(it * 100L, listOf(bubble("줄 $it"))) }
        story.put(5000, listOf(bubble("두 줄로\n나뉜 대사")))
        val lines = story.before(9000)
        assertEquals(20, lines.size)
        assertEquals("두 줄로 나뉜 대사", lines.last())
        assertEquals("줄 12", lines.first())
    }

    @Test
    fun `다음 화로 넘어가면 앞 화의 끝 대사만 맨 앞에 남는다`() {
        val story = StoryContext()
        (1..12).forEach { story.put(it * 100L, listOf(bubble("앞 화 $it"))) }
        story.startNewPage()
        story.put(100, listOf(bubble("새 화 1")))

        val lines = story.before(200)
        assertEquals(9, lines.size)
        assertEquals("앞 화 5", lines.first())
        assertEquals("새 화 1", lines.last())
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
