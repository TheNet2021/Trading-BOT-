package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val SpaceGroteskFamily = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal))
val PlusJakartaFamily = FontFamily(Font(R.font.plus_jakarta_sans, FontWeight.Normal))
val JetBrainsMonoFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))
val CairoFamily = FontFamily(Font(R.font.cairo, FontWeight.Normal))

/**
 * Typography for both directions.
 *
 * Arabic rules that keep buttons/labels intact when the language flips:
 *  - Cairo everywhere (including numbers/labels) so metrics stay stable.
 *  - letterSpacing is forced to 0 for Arabic: negative tracking disconnects
 *    joined Arabic letters and makes words look broken.
 *  - Slightly taller line heights for Arabic diacritics/ascenders so text is
 *    never clipped inside fixed-height chips and buttons.
 */
fun nemotradeTypography(isArabic: Boolean): Typography {
  val displayFamily = if (isArabic) CairoFamily else SpaceGroteskFamily
  val bodyFamily = if (isArabic) CairoFamily else PlusJakartaFamily
  val monoFamily = if (isArabic) CairoFamily else JetBrainsMonoFamily
  val displayTracking = if (isArabic) 0.sp else (-0.8).sp
  val headlineTracking = if (isArabic) 0.sp else (-0.4).sp
  val titleTracking = if (isArabic) 0.sp else (-0.2).sp
  val lineBoost = if (isArabic) 3f else 0f

  return Typography(
    displaySmall = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 32.sp,
      lineHeight = (40f + lineBoost).sp,
      letterSpacing = displayTracking,
      fontFeatureSettings = "tnum"
    ),
    headlineMedium = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 26.sp,
      lineHeight = (32f + lineBoost).sp,
      letterSpacing = headlineTracking
    ),
    headlineSmall = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 22.sp,
      lineHeight = (28f + lineBoost).sp,
      letterSpacing = titleTracking
    ),
    titleLarge = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 20.sp,
      lineHeight = (26f + lineBoost).sp,
      letterSpacing = titleTracking
    ),
    titleMedium = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 16.sp,
      lineHeight = (22f + lineBoost).sp
    ),
    titleSmall = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 14.sp,
      lineHeight = (19f + lineBoost).sp
    ),
    bodyLarge = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 15.sp,
      lineHeight = (22f + lineBoost).sp
    ),
    bodyMedium = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 14.sp,
      lineHeight = (20f + lineBoost).sp
    ),
    bodySmall = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 12.5.sp,
      lineHeight = (17f + lineBoost).sp
    ),
    labelLarge = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 14.sp,
      lineHeight = (19f + lineBoost).sp
    ),
    labelMedium = TextStyle(
      fontFamily = monoFamily,
      fontWeight = FontWeight.Medium,
      fontSize = 13.sp,
      lineHeight = (18f + lineBoost).sp,
      fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
      fontFamily = monoFamily,
      fontWeight = FontWeight.Medium,
      fontSize = 12.sp,
      lineHeight = (16f + lineBoost).sp,
      fontFeatureSettings = "tnum"
    )
  )
}
