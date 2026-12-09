package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val NemotradeColorScheme = darkColorScheme(
  primary = ElectricPurple,
  onPrimary = TextPrimary,
  primaryContainer = DeepViolet,
  onPrimaryContainer = TextPrimary,
  secondary = ElectricBlue,
  onSecondary = DeepBlack,
  secondaryContainer = ElevatedNavySurface,
  onSecondaryContainer = ElectricBlue,
  tertiary = CyanGlow,
  onTertiary = DeepBlack,
  background = DeepBlack,
  onBackground = TextPrimary,
  surface = DarkNavySurface,
  onSurface = TextPrimary,
  surfaceVariant = ElevatedNavySurface,
  onSurfaceVariant = TextSecondary,
  outline = CardBorderNavy,
  outlineVariant = ColorTokens.SubtleBorder,
  error = LossCrimson,
  onError = TextPrimary
)

object ColorTokens {
  val SubtleBorder = CardBorderNavy.copy(alpha = 0.65f)
}

private val NemotradeShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(22.dp),
  extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NemotradeTheme(
  isArabic: Boolean = false,
  content: @Composable () -> Unit
) {
  MaterialTheme(
    colorScheme = NemotradeColorScheme,
    typography = nemotradeTypography(isArabic),
    shapes = NemotradeShapes,
    content = content
  )
}
