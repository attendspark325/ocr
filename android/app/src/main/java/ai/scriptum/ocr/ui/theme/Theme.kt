package ai.scriptum.ocr.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

val BrandBlue = Color(0xFF1E5EFF)
val BrandTeal = Color(0xFF00BFA5)
val SuccessGreen = Color(0xFF16A34A)
val WarningAmber = Color(0xFFD97706)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE5FF),
    onPrimaryContainer = Color(0xFF001A5C),
    secondary = Color(0xFF4F5B7A),
    secondaryContainer = Color(0xFFE2E7F7),
    tertiary = BrandTeal,
    tertiaryContainer = Color(0xFFC9F5EC),
    background = Color(0xFFF7F8FC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEEF1F8),
    surfaceContainer = Color(0xFFF1F3F9),
    surfaceContainerHigh = Color(0xFFEAEDF5),
    surfaceContainerLow = Color(0xFFF9FAFD),
    onSurfaceVariant = Color(0xFF515A6E),
    outline = Color(0xFFC3C8D6),
    outlineVariant = Color(0xFFDDE1EB),
    error = Color(0xFFD32F2F),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB3C6FF),
    onPrimary = Color(0xFF002A8F),
    primaryContainer = Color(0xFF0B3AB8),
    onPrimaryContainer = Color(0xFFDCE5FF),
    secondary = Color(0xFFBEC6E0),
    tertiary = Color(0xFF5FE0C8),
    background = Color(0xFF0F1420),
    surface = Color(0xFF141A27),
    surfaceVariant = Color(0xFF242C3D),
    surfaceContainer = Color(0xFF1A2130),
    surfaceContainerHigh = Color(0xFF222A3A),
    surfaceContainerLow = Color(0xFF161C29),
    onSurfaceVariant = Color(0xFFC0C6D6),
    outline = Color(0xFF4A5367),
    outlineVariant = Color(0xFF343C4E),
)

private val AppTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(lineHeight = 24.sp),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val MonoStyle = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 13.sp)

@Composable
fun ScriptumTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
}
