package com.kanenashitogeari.nekots

import com.kanenashitogeari.nekots.translate.planTiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlicerTest {
    @Test
    fun `보통 만화 한 쪽은 자르지 않는다`() {
        assertEquals(listOf(0 until 1600), planTiles(1100, 1600) { 100 })
    }

    @Test
    fun `긴 그림은 빈틈없이 이어지는 조각으로 나눈다`() {
        val tiles = planTiles(800, 12_000) { 100 }
        assertEquals(0, tiles.first().first)
        assertEquals(11_999, tiles.last().last)
        tiles.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
        // 어느 조각도 모델이 글자를 못 읽을 만큼 길지 않다(가로의 2.2배 이하)
        assertTrue(tiles.all { it.last - it.first + 1 <= 800 * 2.2 })
    }

    @Test
    fun `목표 지점 근처의 조용한 줄(컷 사이 여백)에서 자른다`() {
        // 가로 1000 → 목표 1400, 위아래 350 안에서 찾는다. 1200번 줄만 여백이다.
        val tiles = planTiles(1000, 4000) { y -> if (y == 1200) 0 else 200 }
        assertEquals(1200, tiles[1].first)
    }

    @Test
    fun `어디나 똑같이 복잡하면 목표 지점에서 자른다`() {
        val tiles = planTiles(1000, 4000) { 50 }
        assertEquals(1400, tiles[1].first)
    }

    @Test
    fun `끝에 짧은 꼬리가 남으면 앞 조각에 붙인다`() {
        // 세로 1900: 1400에서 자르면 500이 남는데(가로의 0.4배 이상) 1700 근처에서 자르면 꼬리가 너무 짧다
        val tiles = planTiles(1000, 1900) { y -> if (y == 1700) 0 else 200 }
        assertEquals(1, tiles.size)
    }
}
