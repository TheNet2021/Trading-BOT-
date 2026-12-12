package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LocalNemotradeAccents
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SubtleBorderGlow
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import kotlinx.coroutines.delay

@Composable
fun TerminalCard(
  modifier: Modifier = Modifier,
  borderColor: Color = CardBorderNavy,
  containerColor: Color = DarkNavySurface,
  padding: Dp = 16.dp,
  onClick: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit
) {
  val shape = RoundedCornerShape(18.dp)
  val clickableModifier = if (onClick != null) {
    modifier.clip(shape).clickable(onClick = onClick)
  } else {
    modifier
  }
  Card(
    modifier = clickableModifier.fillMaxWidth(),
    shape = shape,
    colors = CardDefaults.cardColors(containerColor = containerColor),
    border = BorderStroke(1.dp, borderColor),
    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(padding),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      content = content
    )
  }
}

@Composable
fun GlowHeroCard(
  modifier: Modifier = Modifier,
  padding: Dp = 18.dp,
  content: @Composable ColumnScope.() -> Unit
) {
  val accents = LocalNemotradeAccents.current
  val shape = RoundedCornerShape(22.dp)
  Box(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape)
      .background(
        Brush.linearGradient(
          listOf(
            ObsidianSurface,
            DarkNavySurface,
            accents.primaryDeep.copy(alpha = 0.24f)
          )
        )
      )
      .border(
        width = 1.dp,
        brush = Brush.linearGradient(
          listOf(
            accents.primary.copy(alpha = 0.55f),
            CardBorderNavy,
            accents.secondary.copy(alpha = 0.45f)
          )
        ),
        shape = shape
      )
      .padding(padding)
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      content = content
    )
  }
}

@Composable
fun StatusPill(
  text: String,
  color: Color,
  modifier: Modifier = Modifier
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(999.dp),
    color = color.copy(alpha = 0.14f),
    border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = color,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
    )
  }
}

@Composable
fun LiveStreamPill(
  isLiveWs: Boolean,
  label: String,
  modifier: Modifier = Modifier
) {
  val pulse = rememberInfiniteTransition(label = "ws_pulse")
  val dotAlpha by pulse.animateFloat(
    initialValue = 0.35f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(900),
      repeatMode = RepeatMode.Reverse
    ),
    label = "ws_alpha"
  )
  val dotColor = if (isLiveWs) ProfitEmerald else WarningAmber
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(999.dp),
    color = ElevatedNavySurface,
    border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f))
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
      Box(
        modifier = Modifier
          .size(7.dp)
          .alpha(if (isLiveWs) dotAlpha else 1f)
          .clip(CircleShape)
          .background(dotColor)
      )
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = dotColor,
        maxLines = 1
      )
    }
  }
}

@Composable
fun PriceFlashText(
  price: Double,
  formatted: String,
  style: TextStyle = MaterialTheme.typography.titleMedium,
  baseColor: Color = TextPrimary,
  modifier: Modifier = Modifier
) {
  var prevPrice by remember { mutableDoubleStateOf(price) }
  var flashDir by remember { mutableStateOf(0) }

  LaunchedEffect(price) {
    if (prevPrice > 0.0 && price > 0.0 && price != prevPrice) {
      flashDir = if (price > prevPrice) 1 else -1
      prevPrice = price
      delay(480L)
      flashDir = 0
    } else {
      prevPrice = price
    }
  }

  val targetColor = when (flashDir) {
    1 -> ProfitEmerald
    -1 -> LossCrimson
    else -> baseColor
  }
  val animatedColor by animateColorAsState(
    targetValue = targetColor,
    animationSpec = tween(220),
    label = "price_flash"
  )

  Text(
    text = formatted,
    style = style,
    color = animatedColor,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier
  )
}

@Composable
fun SectionHeaderRow(
  title: String,
  subtitle: String? = null,
  trailing: (@Composable () -> Unit)? = null
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = TextPrimary
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary
        )
      }
    }
    if (trailing != null) {
      Spacer(Modifier.width(8.dp))
      trailing()
    }
  }
}

@Composable
fun SegmentedTabRow(
  options: List<Pair<String, String>>,
  selectedKey: String,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val accents = LocalNemotradeAccents.current
  val haptics = LocalHapticFeedback.current
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(14.dp))
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp)
  ) {
    options.forEach { (key, label) ->
      val selected = key == selectedKey
      Box(
        modifier = Modifier
          .weight(1f)
          .height(38.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(if (selected) accents.primary.copy(alpha = 0.22f) else Color.Transparent)
          .border(
            width = if (selected) 1.dp else 0.dp,
            color = if (selected) accents.primary.copy(alpha = 0.65f) else Color.Transparent,
            shape = RoundedCornerShape(10.dp)
          )
          .clickable {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSelect(key)
          },
        contentAlignment = Alignment.Center
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelLarge,
          color = if (selected) TextPrimary else TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

@Composable
fun MetricKeyValueRow(
  label: String,
  value: String,
  valueColor: Color = TextPrimary
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
    Text(
      value,
      style = MaterialTheme.typography.labelMedium,
      color = valueColor,
      fontWeight = FontWeight.SemiBold
    )
  }
}

@Composable
fun SkeletonLoadingBlock(
  modifier: Modifier = Modifier,
  height: Dp = 76.dp
) {
  val inf = rememberInfiniteTransition(label = "skeleton")
  val alpha by inf.animateFloat(
    initialValue = 0.35f,
    targetValue = 0.7f,
    animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
    label = "skel_alpha"
  )
  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(height)
      .clip(RoundedCornerShape(16.dp))
      .background(ElevatedNavySurface.copy(alpha = alpha))
      .border(1.dp, SubtleBorderGlow.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
  )
}

@Composable
fun EmptyStatePanel(
  title: String,
  subtitle: String,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null
) {
  TerminalCard(padding = 20.dp) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
      if (actionLabel != null && onAction != null) {
        Spacer(Modifier.height(4.dp))
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = LocalNemotradeAccents.current.primary.copy(alpha = 0.18f),
          border = BorderStroke(1.dp, LocalNemotradeAccents.current.primary.copy(alpha = 0.55f)),
          modifier = Modifier.clickable(onClick = onAction)
        ) {
          Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelLarge,
            color = LocalNemotradeAccents.current.glow,
            modifier = Modifier.padding(PaddingValues(horizontal = 16.dp, vertical = 10.dp))
          )
        }
      }
    }
  }
}

@Composable
fun SecurityGuardBanner(futuresNote: String, keyNote: String) {
  val accents = LocalNemotradeAccents.current
  TerminalCard(
    containerColor = ObsidianSurface,
    borderColor = accents.secondary.copy(alpha = 0.35f),
    padding = 12.dp
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      StatusPill("USD-M FUTURES", ProfitEmerald)
      StatusPill("NO WITHDRAWAL", accents.secondary)
      StatusPill("ZERO SECRETS IN APK", accents.primary)
    }
    Text(futuresNote, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
    Text(keyNote, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
  }
}
