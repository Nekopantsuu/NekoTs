package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.browser.isSameSite
import com.kanenashitogeari.nekots.data.hostOf
import com.kanenashitogeari.nekots.data.normalizeUrl
import com.kanenashitogeari.nekots.update.isNewerVersion
import com.kanenashitogeari.nekots.update.plainNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallRulesTest {
    @Test
    fun `버전 비교는 숫자로 한다`() {
        assertTrue(isNewerVersion("1.0.1", "1.0.0"))
        assertTrue(isNewerVersion("1.2.10", "1.2.9"))
        assertTrue(isNewerVersion("v2.0.0", "1.9.9"))
        assertFalse(isNewerVersion("1.0.0", "1.0.0"))
        assertFalse(isNewerVersion("1.0.0", "1.0.1"))
        // 디버그 꼬리표는 무시한다
        assertFalse(isNewerVersion("1.0.0", "1.0.0-debug"))
        assertTrue(isNewerVersion("1.1", "1.0.5"))
    }

    @Test
    fun `주소는 https를 붙여 다듬는다`() {
        assertEquals("https://manga.example.com", normalizeUrl(" manga.example.com "))
        assertEquals("http://old.example.com/list", normalizeUrl("http://old.example.com/list"))
        assertEquals("https://example.co.kr/a?b=1", normalizeUrl("https://example.co.kr/a?b=1"))
        assertEquals("https://localhost:8080", normalizeUrl("localhost:8080"))
    }

    @Test
    fun `주소로 볼 수 없으면 null`() {
        assertNull(normalizeUrl(""))
        assertNull(normalizeUrl("만화 사이트"))
        assertNull(normalizeUrl("abc"))
        assertNull(normalizeUrl("my site.com"))
    }

    @Test
    fun `목록에는 www를 뗀 호스트를 보인다`() {
        assertEquals("example.com", hostOf("https://www.example.com/a/b"))
        assertEquals("m.example.co.kr", hostOf("https://m.example.co.kr"))
    }

    @Test
    fun `같은 사이트 판정 - 쿠키를 붙여도 되는 그림 서버인가`() {
        assertTrue(isSameSite("https://img.example.com/1.jpg", "https://www.example.com/read/1"))
        assertTrue(isSameSite("https://cdn.example.co.kr/1.jpg", "https://example.co.kr/read"))
        assertFalse(isSameSite("https://other.com/1.jpg", "https://example.com/read"))
        // co.kr 아래의 서로 다른 회사는 다른 사이트다
        assertFalse(isSameSite("https://a.co.kr/1.jpg", "https://b.co.kr/read"))
        assertFalse(isSameSite("not a url", "https://example.com"))
    }

    @Test
    fun `릴리스 설명에서 마크다운 기호를 걷어낸다`() {
        val markdown = """
            ## What's Changed
            * 번역 글자 크기 조정 by @someone in https://github.com/o/r/pull/3
            - **긴 그림**을 `조각`내어 번역

            <details>
            **Full Changelog**: https://github.com/o/r/compare/v1.0.0...v1.0.1
            [링크 글자](https://example.com) 확인
        """.trimIndent()
        assertEquals(
            "번역 글자 크기 조정 by @someone in https://github.com/o/r/pull/3\n· 긴 그림을 조각내어 번역\n링크 글자 확인",
            plainNotes(markdown),
        )
    }
}
