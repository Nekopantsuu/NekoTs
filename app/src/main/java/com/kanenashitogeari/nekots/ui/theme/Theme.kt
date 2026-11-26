package com.kanenashitogeari.nekots.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 색은 삼색 고양이에서 가져왔다: 먹색(털), 종이색(배), 감색(무늬).
 * 화면은 거의 먹과 종이 두 색으로만 그리고, 감색은 "지금 켜져 있다/눌러 볼 것"에만 쓴다.
 */
val Ink = Color(0xFF1E1B18)
val Paper = Color(0xFFFBF8F3)
val Persimmon = Color(0xFFE2702F)
private val PersimmonSoft = Color(0xFFF08A4B)

private val LightColors = lightColorScheme(
    primary = Ink,
    onPrimary = Paper,
    primaryContainer = Color(0xFFEFE9DF),
    onPrimaryContainer = Ink,
    secondary = Persimmon,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBE7D9),
    onSecondaryContainer = Color(0xFF6A2D0C),
    tertiary = Persimmon,
    onTertiary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFF1ECE3),
    onSurfaceVariant = Color(0xFF6B635A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F3EC),
    surfaceContainer = Color(0xFFF4EFE7),
    surfaceContainerHigh = Color(0xFFEFE9DF),
    surfaceContainerHighest = Color(0xFFE9E2D6),
    outline = Color(0xFFB5AC9F),
    outlineVariant = Color(0xFFE4DDD1),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFFBE4E1),
    onErrorContainer = Color(0xFF7A1610),
    inverseSurface = Ink,
    inverseOnSurface = Paper,
    inversePrimary = PersimmonSoft,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFEFE8DD),
    onPrimary = Color(0xFF161412),
    primaryContainer = Color(0xFF2E2A26),
    onPrimaryContainer = Color(0xFFEFE8DD),
    secondary = PersimmonSoft,
    onSecondary = Color(0xFF2A1203),
    secondaryContainer = Color(0xFF4A2410),
    onSecondaryContainer = Color(0xFFFFDCC6),
    tertiary = PersimmonSoft,
    onTertiary = Color(0xFF2A1203),
    background = Color(0xFF161412),
    onBackground = Color(0xFFEFE8DD),
    surface = Color(0xFF161412),
    onSurface = Color(0xFFEFE8DD),
    surfaceVariant = Color(0xFF2A2622),
    onSurfaceVariant = Color(0xFFA89F93),
    surfaceContainerLowest = Color(0xFF1E1B18),
    surfaceContainerLow = Color(0xFF1B1916),
    surfaceContainer = Color(0xFF211E1B),
    surfaceContainerHigh = Color(0xFF2A2622),
    surfaceContainerHighest = Color(0xFF34302B),
    outline = Color(0xFF6E665C),
    outlineVariant = Color(0xFF34302B),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFF9DEDC),
    inverseSurface = Color(0xFFEFE8DD),
    inverseOnSurface = Color(0xFF161412),
    inversePrimary = Persimmon,
)

private val NekoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

// 기본 글꼴(기기의 한글 글꼴)을 쓰되, 제목은 굵고 촘촘하게 본문은 넉넉하게 잡는다.
private val NekoTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, letterSpacing = (-0.1).sp),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(lineHeight = 20.sp, letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(lineHeight = 17.sp, letterSpacing = 0.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    )
}

@Composable
fun NekoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        shapes = NekoShapes,
        typography = NekoTypography,
        content = content,
    )
}
