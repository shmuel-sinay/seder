package il.songsorter.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

// כחול-ים עמוק עם ענבר מדוד. רקע קר ונקי, קווי מתאר דקים במקום צללים.
private val Light = lightColorScheme(
    primary = Color(0xFF0F4C5C), onPrimary = Color.White,
    primaryContainer = Color(0xFFD4E8EC), onPrimaryContainer = Color(0xFF062A33),
    secondary = Color(0xFF3F73B5), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE7F4), onSecondaryContainer = Color(0xFF10294A),
    tertiary = Color(0xFFB77900), tertiaryContainer = Color(0xFFFCEBC4), onTertiaryContainer = Color(0xFF442B00),
    error = Color(0xFFC2412F), errorContainer = Color(0xFFF9DDD8), onErrorContainer = Color(0xFF5C1B10),
    background = Color(0xFFF5F7F8), onBackground = Color(0xFF14191B),
    surface = Color.White, onSurface = Color(0xFF14191B),
    surfaceVariant = Color(0xFFE9EDEF), onSurfaceVariant = Color(0xFF5B666B),
    outline = Color(0xFFD5DBDE), outlineVariant = Color(0xFFE4E8EA),
    surfaceContainer = Color(0xFFEFF2F3), surfaceContainerHigh = Color(0xFFE9EDEF),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7CCADB), onPrimary = Color(0xFF00363F),
    primaryContainer = Color(0xFF14424D), onPrimaryContainer = Color(0xFFD4E8EC),
    secondary = Color(0xFF9DBCE0), onSecondary = Color(0xFF0B2745),
    secondaryContainer = Color(0xFF233B58), onSecondaryContainer = Color(0xFFDCE7F4),
    tertiary = Color(0xFFE6B84F), tertiaryContainer = Color(0xFF4A3708), onTertiaryContainer = Color(0xFFFCEBC4),
    error = Color(0xFFFFB4A5), errorContainer = Color(0xFF5C1B10), onErrorContainer = Color(0xFFF9DDD8),
    background = Color(0xFF0E1315), onBackground = Color(0xFFE4E8EA),
    surface = Color(0xFF161D20), onSurface = Color(0xFFE4E8EA),
    surfaceVariant = Color(0xFF232C30), onSurfaceVariant = Color(0xFFA3AFB4),
    outline = Color(0xFF384348), outlineVariant = Color(0xFF2A3338),
    surfaceContainer = Color(0xFF1B2326), surfaceContainerHigh = Color(0xFF232C30),
)

object StatusColors {
    val ready = Color(0xFF1E8E5A)
    val review = Color(0xFFD99A1E)
    val unknown = Color(0xFFC2412F)
    val duplicate = Color(0xFF3F73B5)
    val skipped = Color(0xFF8A949A)
}

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun SongSorterTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppTypography, shapes = AppShapes) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
    }
}
