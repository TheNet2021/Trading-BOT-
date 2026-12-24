package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * User-selectable appearance. LIGHT is the default for installs that never
 * chose (the Arabic cream identity); SYSTEM follows the device.
 */
enum class ThemeMode {
  LIGHT,
  DARK,
  SYSTEM;

  companion object {
    fun fromId(raw: String?): ThemeMode =
      entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: LIGHT
  }
}

/** Pure mode resolution, unit-tested: SYSTEM defers to the device setting. */
fun resolveDarkTheme(mode: ThemeMode, systemInDarkTheme: Boolean): Boolean =
  when (mode) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> systemInDarkTheme
  }

fun paletteFor(dark: Boolean): NemotradeColors =
  if (dark) DarkNemotradeColors else LightNemotradeColors

/**
 * Accent presets kept for settings compatibility (stored ids must not change).
 * All presets live inside the emerald/gold identity in both modes; they only
 * shift which accent leads, so switching can never break contrast in either
 * language direction.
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
  val primary: Color = LightNemotradeColors.emerald,
  val primaryDeep: Color = LightNemotradeColors.emeraldDeep,
  val secondary: Color = LightNemotradeColors.goldText,
  val glow: Color = LightNemotradeColors.emeraldSoft,
  val heroGradient: Brush = Brush.linearGradient(
    listOf(
      LightNemotradeColors.emeraldDeep,
      LightNemotradeColors.emerald,
      LightNemotradeColors.emeraldBright
    )
  ),
  val accentBorder: Brush = Brush.linearGradient(
    listOf(
      LightNemotradeColors.gold.copy(alpha = 0.65f),
      LightNemotradeColors.border,
      LightNemotradeColors.emerald.copy(alpha = 0.45f)
    )
  )
)

val LocalNemotradeAccents = staticCompositionLocalOf { NemotradeAccentTokens() }

object ColorTokens {
  val SubtleBorder: Color get() = WarmBorder.copy(alpha = 0.85f)
}

/** Large, soft corners everywhere — the identity's signature. */
private val NemotradeShapes = Shapes(
  extraSmall = RoundedCornerShape(10.dp),
  small = RoundedCornerShape(14.dp),
  medium = RoundedCornerShape(22.dp),
  large = RoundedCornerShape(28.dp),
  extraLarge = RoundedCornerShape(36.dp)
)

private fun accentsFor(preset: ThemeAccentPreset, c: NemotradeColors): NemotradeAccentTokens {
  val hero = Brush.linearGradient(
    colors = listOf(c.emeraldDeep, c.emerald, c.emeraldBright)
  )
  return when (preset) {
    ThemeAccentPreset.CYBER_VIOLET -> NemotradeAccentTokens(
      primary = c.emerald,
      primaryDeep = c.emeraldDeep,
      secondary = c.goldText,
      glow = c.emeraldSoft,
      heroGradient = hero,
      accentBorder = Brush.linearGradient(
        colors = listOf(c.gold.copy(alpha = 0.65f), c.border, c.emerald.copy(alpha = 0.45f))
      )
    )
    ThemeAccentPreset.ELECTRIC_BLUE -> NemotradeAccentTokens(
      primary = c.goldText,
      primaryDeep = c.goldDeepText,
      secondary = c.emerald,
      glow = c.gold,
      heroGradient = hero,
      accentBorder = Brush.linearGradient(
        colors = listOf(c.gold.copy(alpha = 0.75f), c.border, c.emerald.copy(alpha = 0.45f))
      )
    )
    ThemeAccentPreset.INSTITUTIONAL -> NemotradeAccentTokens(
      primary = c.emeraldDeep,
      primaryDeep = c.emeraldDeep,
      secondary = c.teal,
      glow = c.emerald,
      heroGradient = Brush.linearGradient(
        colors = listOf(c.emeraldDeep, c.emeraldDeep, c.emerald)
      ),
      accentBorder = Brush.linearGradient(
        colors = listOf(c.emerald.copy(alpha = 0.55f), c.border, c.gold.copy(alpha = 0.55f))
      )
    )
  }
}

@Composable
fun NemotradeTheme(
  isArabic: Boolean = true,
  accentPreset: ThemeAccentPreset = ThemeAccentPreset.CYBER_VIOLET,
  themeMode: ThemeMode = ThemeMode.LIGHT,
  content: @Composable () -> Unit
) {
  val dark = resolveDarkTheme(themeMode, isSystemInDarkTheme())
  val colors = paletteFor(dark)

  // Publish the palette before composing children: legacy colour tokens read
  // it through snapshot state, so every screen (including Canvas draws)
  // switches together. Writing the same singleton is a no-op invalidation.
  if (NemotradePaletteState.current != colors) {
    NemotradePaletteState.current = colors
  }

  val view = LocalView.current
  SideEffect {
    val window = (view.context as? Activity)?.window ?: return@SideEffect
    window.statusBarColor = colors.background.toArgb()
    window.navigationBarColor = colors.background.toArgb()
    val controller = WindowCompat.getInsetsController(window, view)
    controller.isAppearanceLightStatusBars = !dark
    controller.isAppearanceLightNavigationBars = !dark
  }

  val accents = accentsFor(accentPreset, colors)
  val colorScheme = if (dark) {
    darkColorScheme(
      primary = accents.primary,
      onPrimary = colors.onAccent,
      primaryContainer = colors.profitBg,
      onPrimaryContainer = colors.profit,
      secondary = accents.secondary,
      onSecondary = colors.onGold,
      secondaryContainer = colors.goldSoftBg,
      onSecondaryContainer = colors.goldText,
      tertiary = colors.teal,
      onTertiary = colors.onAccent,
      tertiaryContainer = colors.inset,
      onTertiaryContainer = colors.teal,
      background = colors.background,
      onBackground = colors.textPrimary,
      surface = colors.card,
      onSurface = colors.textPrimary,
      surfaceVariant = colors.elevated,
      onSurfaceVariant = colors.textSecondary,
      surfaceContainerLowest = colors.background,
      surfaceContainerLow = colors.glassStrong,
      surfaceContainer = colors.elevated,
      surfaceContainerHigh = colors.inset,
      surfaceContainerHighest = colors.elevated,
      outline = colors.borderStrong,
      outlineVariant = colors.border,
      error = colors.loss,
      onError = colors.onAccent,
      errorContainer = colors.lossBg,
      onErrorContainer = colors.loss,
      scrim = Color.Black.copy(alpha = 0.55f),
      inverseSurface = colors.emeraldDeep,
      inverseOnSurface = colors.onHeroText,
      inversePrimary = colors.goldLight
    )
  } else {
    lightColorScheme(
      primary = accents.primary,
      onPrimary = colors.onAccent,
      primaryContainer = colors.profitBg,
      onPrimaryContainer = colors.emeraldDeep,
      secondary = accents.secondary,
      onSecondary = colors.onAccent,
      secondaryContainer = colors.goldSoftBg,
      onSecondaryContainer = colors.goldText,
      tertiary = colors.teal,
      onTertiary = colors.onAccent,
      tertiaryContainer = Color(0xFFDDF0EC),
      onTertiaryContainer = Color(0xFF0A4A44),
      background = colors.background,
      onBackground = colors.textPrimary,
      surface = colors.card,
      onSurface = colors.textPrimary,
      surfaceVariant = colors.elevated,
      onSurfaceVariant = colors.textSecondary,
      surfaceContainerLowest = colors.card,
      surfaceContainerLow = colors.glassStrong,
      surfaceContainer = colors.elevated,
      surfaceContainerHigh = colors.inset,
      surfaceContainerHighest = colors.deepInset,
      outline = colors.borderStrong,
      outlineVariant = colors.border.copy(alpha = 0.85f),
      error = colors.loss,
      onError = colors.onAccent,
      errorContainer = colors.lossBg,
      onErrorContainer = Color(0xFF7A1626),
      scrim = colors.textPrimary.copy(alpha = 0.45f),
      inverseSurface = colors.emeraldDeep,
      inverseOnSurface = colors.onHeroText,
      inversePrimary = colors.goldLight
    )
  }

  CompositionLocalProvider(
    LocalNemotradeAccents provides accents,
    LocalNemotradeColors provides colors
  ) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = nemotradeTypography(isArabic),
      shapes = NemotradeShapes,
      content = content
    )
  }
}
