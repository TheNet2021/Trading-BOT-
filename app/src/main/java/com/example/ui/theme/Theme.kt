package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemeAccentPreset(val id: String, val label: String) {
  CYBER_VIOLET("CYBER_VIOLET", "Cyber Violet"),
  ELECTRIC_BLUE("ELECTRIC_BLUE", "Electric Blue"),
  INSTITUTIONAL("INSTITUTIONAL", "Institutional");

  companion object {
    fun fromId(raw: String): ThemeAccentPreset =
      entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: CYBER_VIOLET
  }
}

data class NemotradeAccentTokens(
  val primary: Color = ElectricPurple,
  val primaryDeep: Color = DeepViolet,
  val secondary: Color = ElectricBlue,
  val glow: Color = SoftVioletGlow,
  val heroGradient: Brush = HeroGradient,
  val accentBorder: Brush = NavyGlassBorder
)

val LocalNemotradeAccents = staticCompositionLocalOf { NemotradeAccentTokens() }

object ColorTokens {
  val SubtleBorder = CardBorderNavy.copy(alpha = 0.72f)
}

private val NemotradeShapes = Shapes(
  small = RoundedCornerShape(12.dp),
  medium = RoundedCornerShape(20.dp),
  large = RoundedCornerShape(32.dp),
  extraLarge = RoundedCornerShape(40.dp)
)

@Composable
fun NemotradeTheme(
  isArabic: Boolean = false,
  accentPreset: ThemeAccentPreset = ThemeAccentPreset.CYBER_VIOLET,
  content: @Composable () -> Unit
) {
  val accents = when (accentPreset) {
    ThemeAccentPreset.CYBER_VIOLET -> NemotradeAccentTokens(
      primary = ElectricPurple,
      primaryDeep = DeepViolet,
      secondary = ElectricBlue,
      glow = SoftVioletGlow,
      heroGradient = HeroGradient,
      accentBorder = NavyGlassBorder
    )
    ThemeAccentPreset.ELECTRIC_BLUE -> NemotradeAccentTokens(
      primary = ElectricBlue,
      primaryDeep = DeepElectricBlue,
      secondary = CyanGlow,
      glow = ElectricBlue,
      heroGradient = Brush.linearGradient(
        colors = listOf(
          DeepBlack,
          ObsidianSurface,
          DeepElectricBlue.copy(alpha = 0.15f),
          DeepBlack
        )
      ),
      accentBorder = Brush.linearGradient(
        colors = listOf(
          ElectricBlue.copy(alpha = 0.55f),
          CardBorderNavy.copy(alpha = 0.4f),
          CyanGlow.copy(alpha = 0.45f)
        )
      )
    )
    ThemeAccentPreset.INSTITUTIONAL -> NemotradeAccentTokens(
      primary = InstitutionalIndigo,
      primaryDeep = DeepViolet,
      secondary = CyanGlow,
      glow = ElectricBlue,
      heroGradient = Brush.linearGradient(
        colors = listOf(
          DeepBlack,
          ObsidianSurface,
          InstitutionalIndigo.copy(alpha = 0.15f),
          DeepBlack
        )
      ),
      accentBorder = Brush.linearGradient(
        colors = listOf(
          InstitutionalIndigo.copy(alpha = 0.55f),
          CardBorderNavy.copy(alpha = 0.4f),
          CyanGlow.copy(alpha = 0.45f)
        )
      )
    )
  }

  val colorScheme = darkColorScheme(
    primary = accents.primary,
    onPrimary = TextPrimary,
    primaryContainer = accents.primaryDeep,
    onPrimaryContainer = TextPrimary,
    secondary = accents.secondary,
    onSecondary = DeepBlack,
    secondaryContainer = ElevatedNavySurface,
    onSecondaryContainer = accents.secondary,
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

  CompositionLocalProvider(LocalNemotradeAccents provides accents) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = nemotradeTypography(isArabic),
      shapes = NemotradeShapes,
      content = content
    )
  }
}