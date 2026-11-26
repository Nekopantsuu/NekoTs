package com.kanenashitogeari.nekots.translate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color

/**
 * 번역할 그림 한 장과, 위아래 이웃 그림에서 빌려 붙인 부분.
 * image의 [ownTop, ownTop + ownHeight) 줄이 원래 그림이고 그 밖은 빌린 부분이다.
 */
class Strip(val image: Bitmap, val ownTop: Int, val ownHeight: Int)

// 이웃에서 빌려 오는 높이의 상한(가로 대비). 잘린 말풍선의 나머지는 대개 이보다 짧다.
private const val MAX_BORROW_ASPECT = 0.5f
// 한 줄의 가장 밝은 점과 어두운 점의 차이가 이 이하면 "빈 줄"(컷 사이 여백)로 본다
private const val QUIET_ROW_RANGE = 20

/**
 * 웹툰 사이트는 긴 원고를 일정한 높이로 잘라 여러 장으로 올린다. 자르는 자리가 말풍선 한가운데면
 * 두 장 어느 쪽에서도 대사가 반 토막이라 번역이 엉뚱해진다. 그래서 경계에 뭔가 걸쳐 있으면(경계 줄이 빈 줄이 아니면)
 * 이웃 그림에서 그 덩어리가 끝나는 데까지를 빌려 붙여 한 장처럼 보이게 한다.
 * 누가 그 대사를 번역할지는 번역기가 정한다(대사의 가운데가 놓인 쪽).
 */
fun stitch(own: Bitmap, previous: Bitmap?, next: Bitmap?): Strip {
    val cap = (own.width * MAX_BORROW_ASPECT).toInt()
    // 같은 원고를 자른 조각끼리만 잇는다(가로가 다르면 다른 그림이다)
    val above = previous?.takeIf { it.width == own.width && !isQuietRow(own, 0) }
    val below = next?.takeIf { it.width == own.width && !isQuietRow(own, own.height - 1) }
    val borrowAbove = above?.let { p -> borrowDepth(p.height, cap) { depth -> isQuietRow(p, p.height - 1 - depth) } } ?: 0
    val borrowBelow = below?.let { n -> borrowDepth(n.height, cap) { depth -> isQuietRow(n, depth) } } ?: 0
    if (borrowAbove == 0 && borrowBelow == 0) return Strip(own, 0, own.height)

    val joined = Bitmap.createBitmap(own.width, borrowAbove + own.height + borrowBelow, Bitmap.Config.ARGB_8888)
    Canvas(joined).apply {
        if (above != null && borrowAbove > 0) drawBitmap(above, 0f, (borrowAbove - above.height).toFloat(), null)
        // 빌린 윗부분 위로 넘친 것은 아래에서 자기 그림이 덮는다
        drawBitmap(own, 0f, borrowAbove.toFloat(), null)
        if (below != null && borrowBelow > 0) {
            val part = Bitmap.createBitmap(below, 0, 0, below.width, borrowBelow)
            drawBitmap(part, 0f, (borrowAbove + own.height).toFloat(), null)
        }
    }
    return Strip(joined, borrowAbove, own.height)
}

/**
 * 경계에서 이웃 쪽으로 몇 줄을 빌릴지. 걸쳐 있는 덩어리가 끝나는 첫 빈 줄까지, 길어도 cap까지.
 * quietAt(depth)는 경계에서 depth줄 들어간 줄이 빈 줄인가.
 */
fun borrowDepth(available: Int, cap: Int, quietAt: (Int) -> Boolean): Int {
    val limit = minOf(available, cap)
    for (depth in 0 until limit) if (quietAt(depth)) return depth
    return limit
}

private fun isQuietRow(image: Bitmap, y: Int): Boolean {
    var darkest = 255
    var brightest = 0
    var x = 0
    while (x < image.width) {
        val c = image.getPixel(x, y)
        val value = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        if (value < darkest) darkest = value
        if (value > brightest) brightest = value
        if (brightest - darkest > QUIET_ROW_RANGE) return false
        x += 2
    }
    return true
}
