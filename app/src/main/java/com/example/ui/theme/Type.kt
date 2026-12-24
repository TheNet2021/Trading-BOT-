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
  val lineBoost = if (isArabic) 3.sp else 0.sp

  return Typography(
    displaySmall = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 32.sp,
      lineHeight = 40.sp + lineBoost,
      letterSpacing = displayTracking,
      fontFeatureSettings = "tnum"
    ),
    headlineMedium = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 26.sp,
      lineHeight = 32.sp + lineBoost,
      letterSpacing = headlineTracking
    ),
    headlineSmall = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 22.sp,
      lineHeight = 28.sp + lineBoost,
      letterSpacing = titleTracking
    ),
    titleLarge = TextStyle(
      fontFamily = displayFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 20.sp,
      lineHeight = 26.sp + lineBoost,
      letterSpacing = titleTracking
    ),
    titleMedium = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 16.sp,
      lineHeight = 22.sp + lineBoost
    ),
    titleSmall = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 14.sp,
      lineHeight = 19.sp + lineBoost
    ),
    bodyLarge = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 15.sp,
      lineHeight = 22.sp + lineBoost
    ),
    bodyMedium = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 14.sp,
      lineHeight = 20.sp + lineBoost
    ),
    bodySmall = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.Normal,
      fontSize = 12.5.sp,
      lineHeight = 17.sp + lineBoost
    ),
    labelLarge = TextStyle(
      fontFamily = bodyFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 14.sp,
      lineHeight = 19.sp + lineBoost
    ),
    labelMedium = TextStyle(
      fontFamily = monoFamily,
      fontWeight = FontWeight.Medium,
      fontSize = 13.sp,
      lineHeight = 18.sp + lineBoost,
      fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
      fontFamily = monoFamily,
      fontWeight = FontWeight.Medium,
      fontSize = 12.sp,
      lineHeight = 16.sp + lineBoost,
      fontFeatureSettings = "tnum"
    )
  )
}
