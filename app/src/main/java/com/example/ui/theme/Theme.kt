package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Accent presets kept for settings compatibility (stored ids must not change).
 * All presets now live inside the emerald/gold light identity; they only
 * shift which accent leads, so switching can never resurrect the dark theme
 * or break contrast in either language direction.
 */
enum class ThemeAccentPreset(val id: String, val label: String) {
  CYBER_VIOLET("CYBER_VIOLET", "Emerald & Gold"),
  ELECTRIC_BLUE("ELECTRIC_BLUE", "Gold Lead"),
  INSTITUTIONAL("INSTITUTIONAL", "Deep Emerald");

  companion object {
    fun fromId(raw: String): ThemeAccentPreset =
      entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: CYBER_VIOLET
  }
}

data class NemotradeAccentTokens(
  val primary: Color = EmeraldPrimary,
  val primaryDeep: Color = EmeraldDeep,
  val secondary: Color = GoldDeep,
  val glow: Color = EmeraldSoft,
  val heroGradient: Brush = HeroEmeraldGradient,
  val accentBorder: Brush = NavyGlassBorder
)

val LocalNemotradeAccents = staticCompositionLocalOf { NemotradeAccentTokens() }

object ColorTokens {
  val SubtleBorder = WarmBorder.copy(alpha = 0.85f)
}

/** Large, soft corners everywhere — the light identity's signature. */
private val NemotradeShapes = Shapes(
  extraSmall = RoundedCornerShape(10.dp),
  small = RoundedCornerShape(14.dp),
  medium = RoundedCornerShape(22.dp),
  large = RoundedCornerShape(28.dp),
  extraLarge = RoundedCornerShape(36.dp)
)

@Composable
fun NemotradeTheme(
  isArabic: Boolean = true,
  accentPreset: ThemeAccentPreset = ThemeAccentPreset.CYBER_VIOLET,
  content: @Composable () -> Unit
) {
  val accents = when (accentPreset) {
    ThemeAccentPreset.CYBER_VIOLET -> NemotradeAccentTokens(
      primary = EmeraldPrimary,
      primaryDeep = EmeraldDeep,
      secondary = GoldDeep,
      glow = EmeraldSoft,
      heroGradient = HeroEmeraldGradient,
      accentBorder = NavyGlassBorder
    )
    ThemeAccentPreset.ELECTRIC_BLUE -> NemotradeAccentTokens(
      primary = GoldDeep,
      primaryDeep = Color(0xFF6E520E),
      secondary = EmeraldPrimary,
      glow = GoldAccent,
      heroGradient = HeroEmeraldGradient,
      accentBorder = Brush.linearGradient(
        colors = listOf(
          GoldAccent.copy(alpha = 0.75f),
          WarmBorder,
          EmeraldPrimary.copy(alpha = 0.45f)
        )
      )
    )
    ThemeAccentPreset.INSTITUTIONAL -> NemotradeAccentTokens(
      primary = EmeraldDeep,
      primaryDeep = Color(0xFF04382A),
      secondary = TealAccent,
      glow = EmeraldPrimary,
      heroGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF04382A), EmeraldDeep, EmeraldPrimary)
      ),
      accentBorder = Brush.linearGradient(
        colors = listOf(
          EmeraldPrimary.copy(alpha = 0.55f),
          WarmBorder,
          GoldAccent.copy(alpha = 0.55f)
        )
      )
    )
  }

  val colorScheme = lightColorScheme(
    primary = accents.primary,
    onPrimary = TextOnAccent,
    primaryContainer = ProfitEmeraldBg,
    onPrimaryContainer = EmeraldDeep,
    secondary = accents.secondary,
    onSecondary = TextOnAccent,
    secondaryContainer = GoldSoftBg,
    onSecondaryContainer = GoldDeep,
    tertiary = TealAccent,
    onTertiary = TextOnAccent,
    tertiaryContainer = Color(0xFFDDF0EC),
    onTertiaryContainer = Color(0xFF0A4A44),
    background = CreamBackground,
    onBackground = InkGreen,
    surface = CardWhite,
    onSurface = InkGreen,
    surfaceVariant = WarmTintSurface,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = CardWhite,
    surfaceContainerLow = GlassSurfaceStrong,
    surfaceContainer = WarmTintSurface,
    surfaceContainerHigh = CreamInset,
    surfaceContainerHighest = CreamDeep,
    outline = WarmBorderStrong,
    outlineVariant = ColorTokens.SubtleBorder,
    error = LossCrimson,
    onError = TextOnAccent,
    errorContainer = LossCrimsonBg,
    onErrorContainer = Color(0xFF7A1626),
    scrim = InkGreen.copy(alpha = 0.45f),
    inverseSurface = EmeraldDeep,
    inverseOnSurface = OnHeroText,
    inversePrimary = GoldLight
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
