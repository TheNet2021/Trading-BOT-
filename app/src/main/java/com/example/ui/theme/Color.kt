package com.example.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// NEMOTRADE AI — Arabic light design system ("التصور الثالث")
// Cream canvas, deep emerald + gold, soft white cards, dark-green ink.
//
// The legacy token *names* are intentionally preserved: ~35 files reference
// them, so remapping the values re-skins the whole app (including module
// screens that only inherit the theme) without touching their logic.
// Semantic mapping of the legacy names:
//   DeepBlack          -> app background (cream). Also used as the content
//                         color on emerald/accent buttons, where cream reads
//                         as near-white — correct in both roles.
//   ObsidianSurface    -> inset surface (fields, chips, inner rows)
//   DarkNavySurface    -> card surface (white)
//   ElevatedNavySurface-> warm tinted surface / disabled container
//   CardBorderNavy     -> warm hairline border
//   ElectricPurple     -> primary emerald
//   ElectricBlue       -> deep gold (dark enough for text on white)
//   CyanGlow           -> deep teal (secondary accent, readable on white)
//   TextPrimary        -> dark-green ink
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

// Core palette (new, descriptive names — prefer these in new code)
val CreamBackground = Color(0xFFF7F5EE)
val CreamInset = Color(0xFFF0EBDC)
val CreamDeep = Color(0xFFE9E1CC)
val CardWhite = Color(0xFFFFFFFF)
val WarmTintSurface = Color(0xFFF4F0E2)
val WarmBorder = Color(0xFFE2D9BE)
val WarmBorderStrong = Color(0xFFCDBE96)
val InkGreen = Color(0xFF12271E)
val InkSecondary = Color(0xFF43584D)
val InkMuted = Color(0xFF5F7267)
val EmeraldPrimary = Color(0xFF0B6E4F)
val EmeraldDeep = Color(0xFF064E38)
val EmeraldBright = Color(0xFF12805C)
val EmeraldSoft = Color(0xFF2E8B6A)
val TealAccent = Color(0xFF0F766E)
val GoldAccent = Color(0xFFC99A2E)
val GoldLight = Color(0xFFF5C86B)
val GoldDeep = Color(0xFF8F6B14) // gold dark enough for text/icons on white
val GoldSoftBg = Color(0xFFFBF0D3)
val OnHeroText = Color(0xFFFFFFFF)
val OnHeroMuted = Color(0xFFCFE8DB)
val OnHeroGold = Color(0xFFF5C86B)

// Background hierarchy — legacy names, light values
val DeepBlack = CreamBackground
val ObsidianSurface = CreamInset
val MidnightNavy = CreamDeep
val DarkNavySurface = CardWhite
val ElevatedNavySurface = WarmTintSurface
val GlassOverlaySurface = CardWhite
val CardBorderNavy = WarmBorder
val SubtleBorderGlow = WarmBorderStrong

// Soft card surfaces (formerly "glass")
val GlassSurface = CardWhite
val GlassSurfaceStrong = Color(0xFFFBF9F1)
val GlassBorder = WarmBorder

// Accent presets (legacy names -> emerald / gold / teal)
val ElectricPurple = EmeraldPrimary
val DeepViolet = EmeraldDeep
val SoftVioletGlow = EmeraldSoft
val ElectricBlue = GoldDeep
val DeepElectricBlue = Color(0xFF6E520E)
val CyanGlow = TealAccent
val InstitutionalIndigo = EmeraldPrimary

// Accent glow variants (for borders / shadows)
val PurpleGlow = Color(0x330B6E4F)
val BlueGlow = Color(0x33C99A2E)
val CyanGlowTint = Color(0x2E0F766E)

// Financial semantic colors — tuned for contrast on cream/white
val ProfitEmerald = Color(0xFF0A7A44)
val ProfitEmeraldBg = Color(0xFFE0F2E6)
val LossCrimson = Color(0xFFC6283C)
val LossCrimsonBg = Color(0xFFFBE7EA)
val WarningAmber = Color(0xFF96690A)
val WarningAmberBg = GoldSoftBg

// Text colors
val TextPrimary = InkGreen
val TextSecondary = InkSecondary
val TextMuted = InkMuted
val TextOnAccent = Color(0xFFFFFFFF)

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// Gradients
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

val DeepBlackSolid = SolidColor(DeepBlack)
val ObsidianSolid = SolidColor(ObsidianSurface)

/** Emerald hero gradient for the balance card and other hero surfaces. */
val HeroEmeraldGradient = Brush.linearGradient(
  colors = listOf(EmeraldDeep, EmeraldPrimary, EmeraldBright),
  start = Offset(0f, 0f),
  end = Offset(900f, 700f)
)

/** Subtle gold sheen used on top of the hero / premium accents. */
val GoldSheenGradient = Brush.linearGradient(
  colors = listOf(GoldLight.copy(alpha = 0.55f), GoldAccent.copy(alpha = 0.10f), Color.Transparent),
  start = Offset(0f, 0f),
  end = Offset(800f, 500f)
)

val GoldGradient = Brush.linearGradient(
  colors = listOf(GoldLight, GoldAccent)
)

val EmeraldGradient = Brush.linearGradient(
  colors = listOf(EmeraldBright, EmeraldPrimary, EmeraldDeep)
)

/** Legacy hero gradient — now the emerald hero. */
val HeroGradient = HeroEmeraldGradient

val GlassGradient = Brush.linearGradient(
  colors = listOf(CardWhite, GlassSurfaceStrong)
)

val AccentGlowGradient = Brush.linearGradient(
  colors = listOf(
    EmeraldPrimary.copy(alpha = 0.20f),
    GoldAccent.copy(alpha = 0.16f),
    TealAccent.copy(alpha = 0.18f)
  )
)

val ProfitGradient = Brush.linearGradient(
  colors = listOf(ProfitEmerald.copy(alpha = 0.20f), ProfitEmeraldBg.copy(alpha = 0.55f))
)

val LossGradient = Brush.linearGradient(
  colors = listOf(LossCrimson.copy(alpha = 0.16f), LossCrimsonBg.copy(alpha = 0.55f))
)

/** Legacy border brush — now a gold-to-emerald hairline. */
val NavyGlassBorder = Brush.linearGradient(
  colors = listOf(
    GoldAccent.copy(alpha = 0.65f),
    WarmBorder,
    EmeraldPrimary.copy(alpha = 0.45f)
  )
)
