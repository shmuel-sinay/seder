package il.songsorter.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection

// סגנון "רגוע": ירוק מאופק, רקע חם בהיר, צבעי מצב מדודים. כהה כאפשרות.
private val Light = lightColorScheme(
    primary = Color(0xFF2F6B4F), onPrimary = Color.White,
    primaryContainer = Color(0xFFDFE7DC), onPrimaryContainer = Color(0xFF1F4A35),
    secondary = Color(0xFF4F7AA8), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E2EE), onSecondaryContainer = Color(0xFF1E3550),
    tertiary = Color(0xFF9A6B00), tertiaryContainer = Color(0xFFF3E3B8), onTertiaryContainer = Color(0xFF4A3300),
    error = Color(0xFFB3412F), errorContainer = Color(0xFFF6DAD5), onErrorContainer = Color(0xFF5C1B10),
    background = Color(0xFFF4F6F3), onBackground = Color(0xFF1A1C19),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF1A1C19),
    surfaceVariant = Color(0xFFE3E6E1), onSurfaceVariant = Color(0xFF5A6058),
    outline = Color(0xFFB4BAB0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FD0AE), onPrimary = Color(0xFF003826),
    primaryContainer = Color(0xFF1F4A35), onPrimaryContainer = Color(0xFFDFE7DC),
    secondary = Color(0xFF9DBCE0), onSecondary = Color(0xFF0B2745),
    secondaryContainer = Color(0xFF284460), onSecondaryContainer = Color(0xFFD9E2EE),
    tertiary = Color(0xFFE0B550), tertiaryContainer = Color(0xFF4A3A10), onTertiaryContainer = Color(0xFFF3E3B8),
    error = Color(0xFFFFB4A5), errorContainer = Color(0xFF5C1B10), onErrorContainer = Color(0xFFF6DAD5),
    background = Color(0xFF111411), onBackground = Color(0xFFE3E6E1),
    surface = Color(0xFF1A1D1A), onSurface = Color(0xFFE3E6E1),
    surfaceVariant = Color(0xFF2A2E29), onSurfaceVariant = Color(0xFFA9AFA5),
    outline = Color(0xFF50564E),
)

object StatusColors {
    val ready = Color(0xFF2F6B4F)
    val review = Color(0xFFC9962B)
    val unknown = Color(0xFFB3412F)
    val duplicate = Color(0xFF4F7AA8)
}

@Composable
fun SongSorterTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
    }
}
