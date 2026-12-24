package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamInset
import com.example.ui.theme.EmeraldGradient
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldDeep
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldSheenGradient
import com.example.ui.theme.GoldSoftBg
import com.example.ui.theme.HeroEmeraldGradient
import com.example.ui.theme.InkGreen
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.OnHeroText
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarningAmber
import kotlin.math.max
import kotlin.math.min

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// DesignKit — shared building blocks of the Arabic light identity.
// Direction-safety contract (acceptance condition: switching language must
// never break buttons or layout):
//  - No fixed widths around text; chips/tabs wrap (FlowRow) or share weight.
//  - Every tappable element is at least 48dp tall.
//  - Button labels may wrap to 2 lines instead of being clipped/ellipsized
//    into unreadability; single-line labels ellipsize gracefully.
//  - Numbers, amounts and symbols are rendered LTR (LtrContent / ltrIsolate)
//    so "$4.55" and "BTCUSDT" stay readable inside Arabic sentences.
//  - Charts (Sparkline, rings, meters) draw in physical coordinates and are
//    never mirrored by RTL.
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

/** Wraps [value] in Unicode bidi isolates so it renders LTR inside RTL text. */
fun ltrIsolate(value: String): String = "\u2066$value\u2069"

/** Forces LTR layout for numbers/symbols/charts inside an RTL screen. */
@Composable
fun LtrContent(content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    content()
  }
}

/** Soft white card: large corners, warm hairline, gentle shadow. */
@Composable
fun SoftCard(
  modifier: Modifier = Modifier,
  containerColor: Color = CardWhite,
  borderColor: Color = WarmBorder,
  cornerRadius: Dp = 24.dp,
  contentPadding: PaddingValues = PaddingValues(16.dp),
  onClick: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit
) {
  val shape = RoundedCornerShape(cornerRadius)
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .shadow(elevation = 3.dp, shape = shape, clip = false)
      .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
    shape = shape,
    color = containerColor,
    border = BorderStroke(1.dp, borderColor),
    shadowElevation = 0.dp
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(contentPadding),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      content = content
    )
  }
}

/** Section title with an optional gold tick and a trailing action. */
@Composable
fun SectionTitle(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    Box(
      modifier = Modifier
        .width(4.dp)
        .height(22.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(Brush.verticalGradient(listOf(GoldLight, GoldAccent)))
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = InkGreen,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = InkSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
    if (!actionLabel.isNullOrBlank() && onAction != null) {
      Box(
        modifier = Modifier
          .heightIn(min = 48.dp)
          .clip(RoundedCornerShape(999.dp))
          .clickable(onClick = onAction)
          .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
      ) {
        Text(
          text = actionLabel,
          style = MaterialTheme.typography.labelLarge,
          color = EmeraldPrimary,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

/**
 * Status chip. Non-interactive chips size to their text (never a fixed
 * width); interactive chips get a 48dp touch target.
 */
@Composable
fun StatusChip(
  text: String,
  color: Color = EmeraldPrimary,
  modifier: Modifier = Modifier,
  filled: Boolean = false,
  onClick: (() -> Unit)? = null
) {
  val shape = RoundedCornerShape(999.dp)
  Box(
    modifier = modifier
      .then(if (onClick != null) Modifier.heightIn(min = 48.dp) else Modifier)
      .clip(shape)
      .background(if (filled) color else color.copy(alpha = 0.13f))
      .border(1.dp, color.copy(alpha = if (filled) 0f else 0.45f), shape)
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(horizontal = 12.dp, vertical = 7.dp),
    contentAlignment = Alignment.Center
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium,
      color = if (filled) OnHeroText else color,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.Center
    )
  }
}

/** Wrapping row of chips — long Arabic/English labels wrap, never squeeze. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipFlowRow(
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit
) {
  FlowRow(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    content()
  }
}

/**
 * Primary gradient button (emerald by default). Minimum 52dp tall, label may
 * wrap to two lines so long Arabic/English text is never clipped when the
 * language flips.
 */
@Composable
fun GradientButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  gradient: Brush = EmeraldGradient,
  contentColor: Color = OnHeroText,
  leadingIcon: ImageVector? = null,
  isLoading: Boolean = false
) {
  val shape = RoundedCornerShape(18.dp)
  Box(
    modifier = modifier
      .heightIn(min = 52.dp)
      .shadow(elevation = if (enabled) 4.dp else 0.dp, shape = shape, clip = false)
      .clip(shape)
      .background(if (enabled) gradient else Brush.linearGradient(listOf(CreamInset, CreamInset)))
      .clickable(enabled = enabled && !isLoading, onClick = onClick)
      .padding(horizontal = 18.dp, vertical = 12.dp)
      .semantics { role = Role.Button },
    contentAlignment = Alignment.Center
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center
    ) {
      if (isLoading) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          strokeWidth = 2.dp,
          color = if (enabled) contentColor else InkMuted
        )
        Spacer(modifier = Modifier.width(8.dp))
      } else if (leadingIcon != null) {
        Icon(
          imageVector = leadingIcon,
          contentDescription = null,
          tint = if (enabled) contentColor else InkMuted,
          modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
      }
      Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) contentColor else InkMuted,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center
      )
    }
  }
}

/**
 * Language switcher: «العربية | English». Each label is written in its own
 * language and each half shares the width equally, so the control looks
 * identical in RTL and LTR — only the selected side changes.
 */
@Composable
fun LanguageSwitcher(
  language: String,
  onLanguageChanged: (String) -> Unit,
  modifier: Modifier = Modifier,
  compact: Boolean = false
) {
  val shape = RoundedCornerShape(999.dp)
  Row(
    modifier = modifier
      .clip(shape)
      .background(CreamInset)
      .border(1.dp, WarmBorder, shape)
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    LanguageOption(
      label = "العربية",
      selected = language == "ar",
      compact = compact,
      modifier = Modifier.weight(1f)
    ) { onLanguageChanged("ar") }
    LanguageOption(
      label = "English",
      selected = language == "en",
      compact = compact,
      modifier = Modifier.weight(1f)
    ) { onLanguageChanged("en") }
  }
}

@Composable
private fun LanguageOption(
  label: String,
  selected: Boolean,
  compact: Boolean,
  modifier: Modifier = Modifier,
  onClick: () -> Unit
) {
  val shape = RoundedCornerShape(999.dp)
  Box(
    modifier = modifier
      .heightIn(min = 48.dp)
      .clip(shape)
      .background(
        if (selected) EmeraldGradient
        else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
      )
      .clickable(onClick = onClick)
      .padding(horizontal = if (compact) 10.dp else 16.dp, vertical = 10.dp)
      .semantics {
        role = Role.Button
        contentDescription = label
      },
    contentAlignment = Alignment.Center
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      color = if (selected) OnHeroText else InkSecondary,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.Center
    )
  }
}

/**
 * Horizontal risk/confidence meter. [fraction] is clamped to 0..1; the fill
 * animates gently and the percentage is always LTR.
 */
@Composable
fun RiskMeter(
  fraction: Float,
  modifier: Modifier = Modifier,
  label: String? = null,
  valueLabel: String? = null,
  lowColor: Color = ProfitEmerald,
  highColor: Color = LossCrimson
) {
  val clamped = fraction.coerceIn(0f, 1f)
  val animated by animateFloatAsState(
    targetValue = clamped,
    animationSpec = tween(durationMillis = 600),
    label = "risk_meter"
  )
  val fillColor = when {
    clamped < 0.4f -> lowColor
    clamped < 0.7f -> WarningAmber
    else -> highColor
  }
  Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (!label.isNullOrBlank() || !valueLabel.isNullOrBlank()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        if (!label.isNullOrBlank()) {
          Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = InkSecondary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
          )
        }
        if (!valueLabel.isNullOrBlank()) {
          LtrContent {
            Text(
              text = valueLabel,
              style = MaterialTheme.typography.labelMedium,
              color = fillColor,
              fontWeight = FontWeight.Bold,
              maxLines = 1
            )
          }
        }
      }
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(10.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(CreamInset)
    ) {
      // Fill is anchored to the start edge so it grows with reading
      // direction in both RTL and LTR (progress semantics, not a chart).
      Box(
        modifier = Modifier
          .fillMaxWidth(animated.coerceAtLeast(0.02f))
          .height(10.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(Brush.horizontalGradient(listOf(lowColor, fillColor)))
      )
    }
  }
}

/** Circular confidence ring with an LTR percentage in the center. */
@Composable
fun ConfidenceRing(
  fraction: Float,
  modifier: Modifier = Modifier,
  size: Dp = 84.dp,
  color: Color = EmeraldPrimary,
  centerLabel: String? = null,
  caption: String? = null
) {
  val clamped = fraction.coerceIn(0f, 1f)
  val animated by animateFloatAsState(
    targetValue = clamped,
    animationSpec = tween(durationMillis = 700),
    label = "confidence_ring"
  )
  Column(
    modifier = modifier,
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp)
  ) {
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
      Canvas(modifier = Modifier.size(size)) {
        val stroke = size.toPx() * 0.11f
        val inset = stroke / 2f
        val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
        drawArc(
          color = CreamInset,
          startAngle = -90f,
          sweepAngle = 360f,
          useCenter = false,
          topLeft = Offset(inset, inset),
          size = arcSize,
          style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawArc(
          brush = Brush.sweepGradient(listOf(color, GoldAccent, color)),
          startAngle = -90f,
          sweepAngle = 360f * animated,
          useCenter = false,
          topLeft = Offset(inset, inset),
          size = arcSize,
          style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
      }
      LtrContent {
        Text(
          text = centerLabel ?: "${(clamped * 100).toInt()}%",
          style = MaterialTheme.typography.titleMedium,
          color = InkGreen,
          fontWeight = FontWeight.ExtraBold,
          maxLines = 1
        )
      }
    }
    if (!caption.isNullOrBlank()) {
      Text(
        text = caption,
        style = MaterialTheme.typography.labelSmall,
        color = InkMuted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center
      )
    }
  }
}

/**
 * Mini sparkline from real data points. Drawn left-to-right in physical
 * coordinates (charts never mirror). Renders nothing for <2 points.
 */
@Composable
fun Sparkline(
  points: List<Double>,
  modifier: Modifier = Modifier,
  lineColor: Color = GoldLight,
  fillAlpha: Float = 0.28f,
  height: Dp = 44.dp
) {
  if (points.size < 2) return
  Canvas(
    modifier = modifier
      .fillMaxWidth()
      .height(height)
  ) {
    val minV = points.min()
    val maxV = points.max()
    val range = max(maxV - minV, 1e-9)
    val stepX = size.width / (points.size - 1).toFloat()
    val padY = size.height * 0.12f
    val usableH = size.height - padY * 2f
    fun yOf(v: Double): Float = padY + (1f - ((v - minV) / range).toFloat()) * usableH

    val linePath = Path()
    points.forEachIndexed { i, v ->
      val x = stepX * i
      val y = yOf(v)
      if (i == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
    }
    val fillPath = Path().apply {
      addPath(linePath)
      lineTo(size.width, size.height)
      lineTo(0f, size.height)
      close()
    }
    drawPath(
      path = fillPath,
      brush = Brush.verticalGradient(
        listOf(lineColor.copy(alpha = fillAlpha), Color.Transparent)
      )
    )
    drawPath(
      path = linePath,
      color = lineColor,
      style = Stroke(width = 2.5f, cap = StrokeCap.Round)
    )
    val lastY = yOf(points.last())
    drawCircle(color = lineColor, radius = 4f, center = Offset(size.width, lastY))
    drawCircle(color = Color.White, radius = 2f, center = Offset(size.width, lastY))
  }
}

/** Friendly empty state: gold-tinted icon medallion, clear copy, optional CTA. */
@Composable
fun FriendlyEmptyState(
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
  icon: ImageVector = Icons.Default.Info,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null
) {
  SoftCard(modifier = modifier, contentPadding = PaddingValues(20.dp)) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      Box(
        modifier = Modifier
          .size(56.dp)
          .clip(CircleShape)
          .background(GoldSoftBg)
          .border(1.dp, GoldAccent.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = GoldDeep,
          modifier = Modifier.size(26.dp)
        )
      }
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = InkGreen,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = InkSecondary,
        textAlign = TextAlign.Center
      )
      if (!actionLabel.isNullOrBlank() && onAction != null) {
        Spacer(modifier = Modifier.height(4.dp))
        GradientButton(
          text = actionLabel,
          onClick = onAction,
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}

/**
 * Animated money/number text: counts smoothly to the real value, always LTR.
 * [format] receives the animated value.
 */
@Composable
fun AnimatedNumberText(
  value: Double,
  format: (Double) -> String,
  modifier: Modifier = Modifier,
  color: Color = InkGreen,
  style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.displaySmall
) {
  val animated by animateFloatAsState(
    targetValue = value.toFloat(),
    animationSpec = tween(durationMillis = 650),
    label = "animated_number"
  )
  LtrContent {
    Text(
      text = format(animated.toDouble()),
      style = style,
      color = color,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = modifier
    )
  }
}

/** Small helper: fraction of [value] between [min] and [max], clamped. */
fun fractionBetween(value: Double, min: Double, max: Double): Float {
  if (max <= min) return 0f
  return min(1.0, max(0.0, (value - min) / (max - min))).toFloat()
}

/**
 * Emerald gradient hero card (balance / portfolio). Content must use
 * OnHeroText / OnHeroMuted / OnHeroGold for contrast. A gold sheen and two
 * soft decorative rings give depth without hurting readability; decorative
 * elements are physical (never mirrored) and clipped to the card.
 */
@Composable
fun EmeraldHeroCard(
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(20.dp),
  content: @Composable ColumnScope.() -> Unit
) {
  val shape = RoundedCornerShape(28.dp)
  Box(
    modifier = modifier
      .fillMaxWidth()
      .shadow(elevation = 8.dp, shape = shape, clip = false)
      .clip(shape)
      .background(HeroEmeraldGradient)
      .border(1.dp, GoldAccent.copy(alpha = 0.45f), shape)
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(120.dp)
        .background(GoldSheenGradient)
    )
    Canvas(modifier = Modifier.fillMaxWidth().height(170.dp)) {
      drawCircle(
        color = Color.White.copy(alpha = 0.07f),
        radius = 130f,
        center = Offset(size.width - 30f, -40f)
      )
      drawCircle(
        color = GoldLight.copy(alpha = 0.16f),
        radius = 74f,
        center = Offset(size.width - 30f, -40f),
        style = Stroke(width = 2f)
      )
      drawCircle(
        color = Color.White.copy(alpha = 0.05f),
        radius = 90f,
        center = Offset(10f, size.height + 30f)
      )
    }
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(contentPadding),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      content = content
    )
  }
}
