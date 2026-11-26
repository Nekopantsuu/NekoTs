package com.kanenashitogeari.nekots.translate

import kotlin.math.abs

// 세로가 가로의 이 배수를 넘으면 자른다. 모델은 그림을 일정 크기로 줄여서 보기 때문에
// 웹툰처럼 긴 그림을 통째로 보내면 글자가 뭉개져 읽지 못한다.
private const val MAX_TILE_ASPECT = 1.8f
private const val TARGET_TILE_ASPECT = 1.4f
// 자를 위치를 목표 지점 위아래로 이만큼(조각 높이 대비) 옮겨 가며 찾는다
private const val CUT_SEARCH_RATIO = 0.25f
// 마지막에 이보다 짧은 꼬리가 남으면 자르지 않고 앞 조각에 붙인다(가로 대비)
private const val MIN_TAIL_ASPECT = 0.4f

/**
 * 긴 그림을 어디서 자를지 정한다. 반환값은 조각마다의 세로 범위.
 * 말풍선 한가운데를 가르지 않도록, 목표 지점 근처에서 가장 "조용한" 가로줄(컷 사이 여백)을 고른다.
 * rowBusyness(y)는 그 줄이 얼마나 복잡한지 — 단색 여백이면 0에 가깝다.
 */
fun planTiles(width: Int, height: Int, rowBusyness: (Int) -> Int): List<IntRange> {
    val maxTile = (width * MAX_TILE_ASPECT).toInt()
    if (height <= maxTile) return listOf(0 until height)

    val target = (width * TARGET_TILE_ASPECT).toInt()
    val search = (target * CUT_SEARCH_RATIO).toInt()
    val cuts = mutableListOf(0)
    while (height - cuts.last() > maxTile) {
        val ideal = cuts.last() + target
        var best = ideal
        var bestScore = Int.MAX_VALUE
        var y = ideal - search
        while (y <= ideal + search && y < height) {
            val score = rowBusyness(y)
            if (score < bestScore || (score == bestScore && abs(y - ideal) < abs(best - ideal))) {
                best = y
                bestScore = score
            }
            y += 2
        }
        if (height - best < width * MIN_TAIL_ASPECT) break
        cuts += best
    }
    return cuts.mapIndexed { index, top -> top until (cuts.getOrNull(index + 1) ?: height) }
}
