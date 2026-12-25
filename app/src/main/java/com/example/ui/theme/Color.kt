package com.example.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// NEMOTRADE AI — semantic colour system with Light (Arabic cream / emerald /
// gold, the original identity, values unchanged) and Dark (deep green-black)
// palettes.
//
// ~2,500 call sites across 34 files reference the legacy token names below,
// many of them inside Canvas draw lambdas and other non-composable contexts.
// The names therefore stay plain properties, but each one now resolves
// through the active [NemotradeColors] palette held in snapshot state:
// reading a token inside composition subscribes that scope, so flipping the
// palette recomposes the UI, while Canvas/non-composable reads simply see
// the current palette. [LocalNemotradeColors] exposes the same palette to
// composables that prefer the CompositionLocal.
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

/** Semantic palette. Every legacy token name maps to one of these roles. */
data class NemotradeColors(
  val isDark: Boolean,
  val background: Color,
  val inset: Color,
  val deepInset: Color,
  val card: Color,
  val elevated: Color,
  val glassStrong: Color,
  val border: Color,
  val borderStrong: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val textMuted: Color,
  val emerald: Color,
  val emeraldDeep: Color,
  val emeraldBright: Color,
  val emeraldSoft: Color,
  val teal: Color,
  val gold: Color,
  val goldLight: Color,
  val goldText: Color,
  val goldDeepText: Color,
  val goldSoftBg: Color,
  val profit: Color,
  val profitBg: Color,
  val loss: Color,
  val lossBg: Color,
  val warning: Color,
  val warningBg: Color,
  /** Content drawn on emerald/accent fills (buttons, selected chips). */
  val onAccent: Color,
  /** Content drawn on gold fills — dark ink in both modes. */
  val onGold: Color,
  val onHeroText: Color,
  val onHeroMuted: Color,
  val onHeroGold: Color,
  val vwapLine: Color
)

/** Light palette: the original cream/emerald/gold values, byte for byte. */
val LightNemotradeColors = NemotradeColors(
  isDark = false,
  background = Color(0xFFF7F5EE),
  inset = Color(0xFFF0EBDC),
  deepInset = Color(0xFFE9E1CC),
  card = Color(0xFFFFFFFF),
  elevated = Color(0xFFF4F0E2),
  glassStrong = Color(0xFFFBF9F1),
  border = Color(0xFFE2D9BE),
  borderStrong = Color(0xFFCDBE96),
  textPrimary = Color(0xFF12271E),
  textSecondary = Color(0xFF43584D),
  textMuted = Color(0xFF5F7267),
  emerald = Color(0xFF0B6E4F),
  emeraldDeep = Color(0xFF064E38),
  emeraldBright = Color(0xFF12805C),
  emeraldSoft = Color(0xFF2E8B6A),
  teal = Color(0xFF0F766E),
  gold = Color(0xFFC99A2E),
  goldLight = Color(0xFFF5C86B),
  goldText = Color(0xFF8F6B14),
  goldDeepText = Color(0xFF6E520E),
  goldSoftBg = Color(0xFFFBF0D3),
  profit = Color(0xFF0A7A44),
  profitBg = Color(0xFFE0F2E6),
  loss = Color(0xFFC6283C),
  lossBg = Color(0xFFFBE7EA),
  warning = Color(0xFF96690A),
  warningBg = Color(0xFFFBF0D3),
  onAccent = Color(0xFFFFFFFF),
  onGold = Color(0xFF12271E),
  onHeroText = Color(0xFFFFFFFF),
  onHeroMuted = Color(0xFFCFE8DB),
  onHeroGold = Color(0xFFF5C86B),
  vwapLine = Color(0xFFB45309)
)

/** Dark palette: deep green-black surfaces, same emerald/gold identity. */
val DarkNemotradeColors = NemotradeColors(
  isDark = true,
  background = Color(0xFF07120E),
  inset = Color(0xFF0A1A13),
  deepInset = Color(0xFF08160F),
  card = Color(0xFF0D1F17),
  elevated = Color(0xFF163326),
  glassStrong = Color(0xFF10261B),
  border = Color(0xFF24473A),
  borderStrong = Color(0xFF35614E),
  textPrimary = Color(0xFFF2EFE3),
  textSecondary = Color(0xFFB9C8BE),
  textMuted = Color(0xFF8FA79A),
  emerald = Color(0xFF1FA97A),
  emeraldDeep = Color(0xFF0B4A35),
  emeraldBright = Color(0xFF27C48D),
  emeraldSoft = Color(0xFF3ED598),
  teal = Color(0xFF2EC4B6),
  gold = Color(0xFFD9AE4A),
  goldLight = Color(0xFFF5C86B),
  goldText = Color(0xFFE8C476),
  goldDeepText = Color(0xFFE8C476),
  goldSoftBg = Color(0xFF33270E),
  profit = Color(0xFF2FD68F),
  profitBg = Color(0xFF0E2E22),
  loss = Color(0xFFFF7A90),
  lossBg = Color(0xFF3A1620),
  warning = Color(0xFFF2C14E),
  warningBg = Color(0xFF33270E),
  onAccent = Color(0xFF04120C),
  onGold = Color(0xFF12271E),
  onHeroText = Color(0xFFFFFFFF),
  onHeroMuted = Color(0xFFCFE8DB),
  onHeroGold = Color(0xFFF5C86B),
  vwapLine = Color(0xFFF2C14E)
)

/**
 * The active palette. [NemotradeTheme] writes it; every legacy token below
 * reads it. Snapshot state, so composition reads subscribe and recompose on
 * a mode flip, and draw-phase reads see the current value.
 */
object NemotradePaletteState {
  var current: NemotradeColors by mutableStateOf(LightNemotradeColors)
}

val LocalNemotradeColors = staticCompositionLocalOf { LightNemotradeColors }

private val palette: NemotradeColors get() = NemotradePaletteState.current

// Core palette (descriptive names — prefer these in new code)
val CreamBackground: Color get() = palette.background
val CreamInset: Color get() = palette.inset
val CreamDeep: Color get() = palette.deepInset
val CardWhite: Color get() = palette.card
val WarmTintSurface: Color get() = palette.elevated
val WarmBorder: Color get() = palette.border
val WarmBorderStrong: Color get() = palette.borderStrong
val InkGreen: Color get() = palette.textPrimary
val InkSecondary: Color get() = palette.textSecondary
val InkMuted: Color get() = palette.textMuted
val EmeraldPrimary: Color get() = palette.emerald
val EmeraldDeep: Color get() = palette.emeraldDeep
val EmeraldBright: Color get() = palette.emeraldBright
val EmeraldSoft: Color get() = palette.emeraldSoft
val TealAccent: Color get() = palette.teal
val GoldAccent: Color get() = palette.gold
val GoldLight: Color get() = palette.goldLight
val GoldDeep: Color get() = palette.goldText
val GoldSoftBg: Color get() = palette.goldSoftBg
val OnHeroText: Color get() = palette.onHeroText
val OnHeroMuted: Color get() = palette.onHeroMuted
val OnHeroGold: Color get() = palette.onHeroGold
val OnAccent: Color get() = palette.onAccent
val OnGold: Color get() = palette.onGold
val VwapAmber: Color get() = palette.vwapLine

// Background hierarchy — legacy names
val DeepBlack: Color get() = palette.background
val ObsidianSurface: Color get() = palette.inset
val MidnightNavy: Color get() = palette.deepInset
val DarkNavySurface: Color get() = palette.card
val ElevatedNavySurface: Color get() = palette.elevated
val GlassOverlaySurface: Color get() = palette.card
val CardBorderNavy: Color get() = palette.border
val SubtleBorderGlow: Color get() = palette.borderStrong

// Soft card surfaces (formerly "glass")
val GlassSurface: Color get() = palette.card
val GlassSurfaceStrong: Color get() = palette.glassStrong
val GlassBorder: Color get() = palette.border

// Accent presets (legacy names -> emerald / gold / teal)
val ElectricPurple: Color get() = palette.emerald
val DeepViolet: Color get() = palette.emeraldDeep
val SoftVioletGlow: Color get() = palette.emeraldSoft
val ElectricBlue: Color get() = palette.goldText
val DeepElectricBlue: Color get() = palette.goldDeepText
val CyanGlow: Color get() = palette.teal
val InstitutionalIndigo: Color get() = palette.emerald

// Accent glow variants (for borders / shadows)
val PurpleGlow: Color get() = palette.emerald.copy(alpha = 0.20f)
val BlueGlow: Color get() = palette.gold.copy(alpha = 0.20f)
val CyanGlowTint: Color get() = palette.teal.copy(alpha = 0.18f)

// Financial semantic colors
val ProfitEmerald: Color get() = palette.profit
val ProfitEmeraldBg: Color get() = palette.profitBg
val LossCrimson: Color get() = palette.loss
val LossCrimsonBg: Color get() = palette.lossBg
val WarningAmber: Color get() = palette.warning
val WarningAmberBg: Color get() = palette.warningBg

// Text colors
val TextPrimary: Color get() = palette.textPrimary
val TextSecondary: Color get() = palette.textSecondary
val TextMuted: Color get() = palette.textMuted
val TextOnAccent: Color get() = palette.onAccent

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// Gradients (rebuilt from the active palette on each read)
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

val DeepBlackSolid: Brush get() = SolidColor(palette.background)
val ObsidianSolid: Brush get() = SolidColor(palette.inset)

/** Emerald hero gradient for the balance card and other hero surfaces. */
val HeroEmeraldGradient: Brush
  get() = Brush.linearGradient(
    colors = listOf(palette.emeraldDeep, palette.emerald, palette.emeraldBright),
    start = Offset(0f, 0f),
    end = Offset(900f, 700f)
  )

/** Subtle gold sheen used on top of the hero / premium accents. */
val GoldSheenGradient: Brush
  get() = Brush.linearGradient(
    colors = listOf(palette.goldLight.copy(alpha = 0.55f), palette.gold.copy(alpha = 0.10f), Color.Transparent),
    start = Offset(0f, 0f),
    end = Offset(800f, 500f)
  )

val GoldGradient: Brush
  get() = Brush.linearGradient(colors = listOf(palette.goldLight, palette.gold))

val EmeraldGradient: Brush
  get() = Brush.linearGradient(
    colors = listOf(palette.emeraldBright, palette.emerald, palette.emeraldDeep)
  )

/** Legacy hero gradient — now the emerald hero. */
val HeroGradient: Brush get() = HeroEmeraldGradient

val GlassGradient: Brush
  get() = Brush.linearGradient(colors = listOf(palette.card, palette.glassStrong))

val AccentGlowGradient: Brush
  get() = Brush.linearGradient(
    colors = listOf(
      palette.emerald.copy(alpha = 0.20f),
      palette.gold.copy(alpha = 0.16f),
      palette.teal.copy(alpha = 0.18f)
    )
  )

val ProfitGradient: Brush
  get() = Brush.linearGradient(
    colors = listOf(palette.profit.copy(alpha = 0.20f), palette.profitBg.copy(alpha = 0.55f))
  )

val LossGradient: Brush
  get() = Brush.linearGradient(
    colors = listOf(palette.loss.copy(alpha = 0.16f), palette.lossBg.copy(alpha = 0.55f))
  )

/** Legacy border brush — now a gold-to-emerald hairline. */
val NavyGlassBorder: Brush
  get() = Brush.linearGradient(
    colors = listOf(
      palette.gold.copy(alpha = 0.65f),
      palette.border,
      palette.emerald.copy(alpha = 0.45f)
    )
  )
