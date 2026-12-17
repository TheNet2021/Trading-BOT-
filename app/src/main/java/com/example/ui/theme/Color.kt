package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// Background hierarchy — premium dark navy / obsidian
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
val DeepBlack = Color(0xFF05070E)
val ObsidianSurface = Color(0xFF0A0E19)
val MidnightNavy = Color(0xFF0B101D)
val DarkNavySurface = Color(0xFF101626)
val ElevatedNavySurface = Color(0xFF172035)
val GlassOverlaySurface = Color(0xFF1E2942)
val CardBorderNavy = Color(0xFF232F4B)
val SubtleBorderGlow = Color(0xFF314166)

// Glass / frosted surfaces
val GlassSurface = Color(0xFF161E34)
val GlassSurfaceStrong = Color(0xFF11182B)
val GlassBorder = Color(0xFF2D3A5F)

// Accent presets (Violet / Electric Blue / Cyan)
val ElectricPurple = Color(0xFF8B5CF6)
val DeepViolet = Color(0xFF6D28D9)
val SoftVioletGlow = Color(0xFFA78BFA)
val ElectricBlue = Color(0xFF38BDF8)
val DeepElectricBlue = Color(0xFF0284C7)
val CyanGlow = Color(0xFF06B6D4)
val InstitutionalIndigo = Color(0xFF6366F1)

// Accent glow variants (for borders / shadows)
val PurpleGlow = Color(0x598B5CF6)
val BlueGlow = Color(0x5938BDF8)
val CyanGlowTint = Color(0x4D06B6D4)

// Financial semantic colors
val ProfitEmerald = Color(0xFF00D084)
val ProfitEmeraldBg = Color(0xFF072A22)
val LossCrimson = Color(0xFFFF4D67)
val LossCrimsonBg = Color(0xFF2D121D)
val WarningAmber = Color(0xFFF59E0B)
val WarningAmberBg = Color(0xFF2B200B)

// Text colors
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF94A3B8)
val TextMuted = Color(0xFF64748B)
val TextOnAccent = Color(0xFF05070E)

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// Premium gradients
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

val DeepBlackSolid = SolidColor(DeepBlack)
val ObsidianSolid = SolidColor(ObsidianSurface)

val HeroGradient = Brush.linearGradient(
  colors = listOf(DeepBlack, ObsidianSurface, MidnightNavy, DeepBlack)
)

val GlassGradient = Brush.linearGradient(
  colors = listOf(
    GlassSurface.copy(alpha = 0.85f),
    GlassSurfaceStrong.copy(alpha = 0.90f)
  )
)

val AccentGlowGradient = Brush.linearGradient(
  colors = listOf(
    ElectricPurple.copy(alpha = 0.50f),
    CardBorderNavy.copy(alpha = 0.30f),
    ElectricBlue.copy(alpha = 0.45f)
  )
)

val ProfitGradient = Brush.linearGradient(
  colors = listOf(ProfitEmerald.copy(alpha = 0.55f), ProfitEmeraldBg.copy(alpha = 0.30f))
)

val LossGradient = Brush.linearGradient(
  colors = listOf(LossCrimson.copy(alpha = 0.55f), LossCrimsonBg.copy(alpha = 0.30f))
)

val NavyGlassBorder = Brush.linearGradient(
  colors = listOf(
    ElectricPurple.copy(alpha = 0.55f),
    CardBorderNavy.copy(alpha = 0.40f),
    ElectricBlue.copy(alpha = 0.45f)
  )
)
