package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.model.ThemeMode

private val LightColorScheme =
  lightColorScheme(
    primary = CoralPrimary,
    onPrimary = Color.White,
    primaryContainer = CoralSoftContainer,
    onPrimaryContainer = CoralOnSoftContainer,
    secondary = CoralPressed,
    onSecondary = Color.White,
    secondaryContainer = BgTertiaryLight,
    onSecondaryContainer = TextPrimaryLight,
    tertiary = StatusInfo,
    onTertiary = Color.White,
    tertiaryContainer = StatusInfoBg,
    onTertiaryContainer = StatusInfo,
    background = BgPrimaryLight,
    onBackground = TextPrimaryLight,
    surface = BgSecondaryLight,
    onSurface = TextPrimaryLight,
    surfaceVariant = BgTertiaryLight,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = BgPrimaryLight,
    surfaceContainerLow = BgSecondaryLight,
    surfaceContainer = BgTertiaryLight,
    surfaceContainerHigh = Color(0xFFECE6E1),
    outline = BorderWarmLight,
    outlineVariant = BorderWarmLight,
    error = StatusError,
    onError = Color.White,
    errorContainer = StatusErrorBg,
    onErrorContainer = StatusError,
  )

private val DarkColorScheme =
  darkColorScheme(
    primary = CoralPrimary,
    onPrimary = Color.White,
    primaryContainer = CoralDarkContainer,
    onPrimaryContainer = CoralOnDarkContainer,
    secondary = CoralPressed,
    onSecondary = Color.White,
    secondaryContainer = BgTertiaryDark,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = Color(0xFF79AEE3),
    onTertiary = Color(0xFF0E2238),
    background = BgPrimaryDark,
    onBackground = TextPrimaryDark,
    surface = BgSecondaryDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = BgTertiaryDark,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = BgPrimaryDark,
    surfaceContainerLow = BgSecondaryDark,
    surfaceContainer = BgTertiaryDark,
    surfaceContainerHigh = Color(0xFF342F2C),
    outline = BorderWarmDark,
    outlineVariant = BorderWarmDark,
    error = Color(0xFFE67878),
    onError = Color(0xFF420E0E),
    errorContainer = Color(0xFF4B1E1E),
    onErrorContainer = Color(0xFFFFDADA),
  )

val RustAnythingShapes =
  Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
  )

@Composable
fun RustAnythingTheme(
  themeMode: ThemeMode = ThemeMode.LIGHT,
  content: @Composable () -> Unit,
) {
  val useDark =
    when (themeMode) {
      ThemeMode.LIGHT -> false
      ThemeMode.DARK -> true
      ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
  val colorScheme = if (useDark) DarkColorScheme else LightColorScheme

  MaterialTheme(
    colorScheme = colorScheme,
    typography = Typography,
    shapes = RustAnythingShapes,
    content = content,
  )
}
