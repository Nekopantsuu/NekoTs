package com.kanenashitogeari.nekots.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

/*
 * 앱의 고양이는 전부 여기서 그린다. 모양은 런처 아이콘(res/drawable/ic_launcher_foreground.xml)과 같은
 * 삼색 고양이 얼굴 하나로 통일한다 — 먹색 머리, 감색 귀, 배경색 눈.
 * 좌표는 50×50 모눈 기준이고 그릴 때 크기에 맞춰 늘린다.
 */
private const val GRID = 50f

enum class CatMood { Awake, Asleep, Working }

private fun headPath() = Path().apply {
    moveTo(2f, 28f)
    lineTo(3.5f, 3.5f)
    quadraticTo(3.8f, 0.6f, 6.4f, 2.2f)
    lineTo(19.5f, 12.2f)
    quadraticTo(25f, 10.8f, 30.5f, 12.2f)
    lineTo(43.6f, 2.2f)
    quadraticTo(46.2f, 0.6f, 46.5f, 3.5f)
    lineTo(48f, 28f)
    cubicTo(49.5f, 41f, 39f, 50f, 25f, 50f)
    cubicTo(11f, 50f, 0.5f, 41f, 2f, 28f)
    close()
}

private fun earPatchPath() = Path().apply {
    moveTo(34.2f, 13.6f)
    lineTo(42.6f, 7.2f)
    lineTo(43.4f, 18.4f)
    quadraticTo(39.4f, 15f, 34.2f, 13.6f)
    close()
}

/** 50×50 모눈에 고양이 얼굴을 그린다. lookX는 일하는 중에 눈이 좌우로 움직이는 정도(-1~1). */
private fun DrawScope.drawCatHead(fur: Color, eyes: Color, accent: Color, mood: CatMood, lookX: Float = 0f) {
    drawPath(headPath(), fur)
    drawPath(earPatchPath(), accent)
    when (mood) {
        CatMood.Asleep -> listOf(15.5f, 34.5f).forEach { cx ->
            // 감은 눈: 아래로 볼록한 짧은 곡선
            val lid = Path().apply {
                moveTo(cx - 4f, 29.5f)
                quadraticTo(cx, 33.5f, cx + 4f, 29.5f)
            }
            drawPath(lid, eyes, style = Stroke(width = 1.8f, cap = StrokeCap.Round))
        }
        else -> listOf(15.5f, 34.5f).forEach { cx ->
            drawOval(eyes, topLeft = Offset(cx - 3f + lookX * 1.6f, 25.6f), size = Size(6f, 8.8f))
        }
    }
    val nose = Path().apply {
        moveTo(22.6f, 37.2f); lineTo(27.4f, 37.2f); lineTo(25f, 40f); close()
    }
    drawPath(nose, accent)
}

/** 고양이 얼굴. 워드마크 옆, 번역 버튼 등에 쓴다. eyes는 놓이는 자리의 배경색을 준다. */
@Composable
fun CatFace(
    modifier: Modifier = Modifier,
    fur: Color = LocalContentColor.current,
    eyes: Color = MaterialTheme.colorScheme.background,
    accent: Color = MaterialTheme.colorScheme.secondary,
    mood: CatMood = CatMood.Awake,
) {
    val lookX = if (mood == CatMood.Working) {
        val transition = rememberInfiniteTransition(label = "cat-look")
        val value by transition.animateFloat(
            initialValue = -1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "cat-look-x",
        )
        value
    } else 0f

    Canvas(modifier.aspectRatio(1f)) {
        scale(size.minDimension / GRID, pivot = Offset.Zero) {
            drawCatHead(fur, eyes, accent, mood, lookX)
        }
    }
}

/**
 * 식빵 자세로 조는 고양이. 빈 화면(등록한 사이트가 없을 때)에 둔다.
 * 200×130 모눈에 그린다: 왼쪽에 머리, 오른쪽으로 둥근 몸통과 말린 꼬리.
 */
@Composable
fun LoafCat(modifier: Modifier = Modifier) {
    val fur = MaterialTheme.colorScheme.onBackground
    val paper = MaterialTheme.colorScheme.background
    val accent = MaterialTheme.colorScheme.secondary
    val ground = MaterialTheme.colorScheme.outlineVariant

    Canvas(modifier.aspectRatio(200f / 130f)) {
        scale(size.width / 200f, pivot = Offset.Zero) {
            drawLine(ground, Offset(14f, 121f), Offset(190f, 121f), strokeWidth = 2f, cap = StrokeCap.Round)

            val body = Path().apply {
                moveTo(40f, 120f)
                cubicTo(34f, 120f, 30f, 114f, 32f, 104f)
                cubicTo(36f, 78f, 62f, 60f, 104f, 60f)
                cubicTo(146f, 60f, 172f, 80f, 172f, 104f)
                cubicTo(172f, 114f, 168f, 120f, 160f, 120f)
                close()
            }
            // 꼬리: 몸통 뒤에서 나와 위로 말린다
            val tail = Path().apply {
                moveTo(160f, 112f)
                cubicTo(186f, 114f, 192f, 92f, 178f, 84f)
            }
            drawPath(tail, fur, style = Stroke(width = 10f, cap = StrokeCap.Round))
            drawPath(body, fur)
            // 등에 얹힌 감색 무늬
            clipPath(body) {
                drawOval(accent, topLeft = Offset(112f, 50f), size = Size(44f, 30f))
            }

            translate(left = 22f, top = 36f) {
                scale(62f / GRID, pivot = Offset.Zero) {
                    drawCatHead(fur, paper, accent, CatMood.Asleep)
                }
            }
        }
    }
}

private fun DrawScope.drawPaw(center: Offset, unit: Float, color: Color) {
    drawOval(color, topLeft = Offset(center.x - unit * 0.9f, center.y - unit * 0.2f), size = Size(unit * 1.8f, unit * 1.5f))
    listOf(-1.05f to 0.0f, -0.38f to -0.72f, 0.38f to -0.72f, 1.05f to 0.0f).forEach { (dx, dy) ->
        drawCircle(color, radius = unit * 0.36f, center = Offset(center.x + unit * dx, center.y - unit * 0.55f + unit * dy))
    }
}

/** 기다리는 동안 보여 주는 발자국 셋. 왼쪽부터 차례로 찍혔다 사라진다. */
@Composable
fun PawLoader(modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    val transition = rememberInfiniteTransition(label = "paws")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "paw-phase",
    )
    Canvas(modifier.size(width = 56.dp, height = 20.dp)) {
        val unit = size.height / 3.4f
        repeat(3) { index ->
            // phase가 이 발자국 차례를 지났으면 진하게, 아직이면 흐리게
            val alpha = (phase - index).coerceIn(0.18f, 1f)
            val y = size.height * (if (index % 2 == 0) 0.62f else 0.5f)
            drawPaw(Offset(size.width * (0.18f + index * 0.32f), y), unit, color.copy(alpha = alpha * color.alpha))
        }
    }
}
