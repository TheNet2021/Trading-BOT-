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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassSurfaceStrong
import com.example.ui.theme.LocalNemotradeAccents
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import kotlinx.coroutines.delay

@Composable
fun GlassCard(
  modifier: Modifier = Modifier,
  borderColor: Color = CardBorderNavy.copy(alpha = 0.65f),
  glowColor: Color = Color.Transparent,
  content: @Composable ColumnScope.() -> Unit
) {
  val shape = RoundedCornerShape(20.dp)
  Surface(
    modifier = modifier,
    shape = shape,
    color = GlassSurface.copy(alpha = 0.88f),
    tonalElevation = 2.dp,
    shadowElevation = 0.dp,
    border = BorderStroke(1.dp, borderColor)
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .then(
          if (glowColor != Color.Transparent) {
            Modifier.background(
              Brush.verticalGradient(
                colors = listOf(glowColor, Color.Transparent)
              )
            )
          } else {
            Modifier
          }
        ),
      content = content
    )
  }
}

@Composable
fun GlowHeroCard(
  modifier: Modifier = Modifier,
  borderColor: Color? = null,
  content: @Composable ColumnScope.() -> Unit
) {
  val accents = LocalNemotradeAccents.current
  val shape = RoundedCornerShape(24.dp)
  val strokeBrush = if (borderColor != null) {
    Brush.linearGradient(listOf(borderColor, borderColor.copy(alpha = 0.45f)))
  } else {
    accents.accentBorder
  }
  Box(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape)
      .background(
        Brush.linearGradient(
          colors = listOf(
            accents.primary.copy(alpha = 0.16f),
            DarkNavySurface,
            accents.secondary.copy(alpha = 0.12f)
          ),
          start = Offset(0f, 0f),
          end = Offset(900f, 600f)
        )
      )
      .border(1.dp, strokeBrush, shape)
      .padding(16.dp)
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      content = content
    )
  }
}

@Composable
fun TerminalCard(
  modifier: Modifier = Modifier,
  containerColor: Color = DarkNavySurface,
  borderColor: Color = CardBorderNavy,
  padding: Dp = 14.dp,
  onClick: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit
) {
  val shape = RoundedCornerShape(18.dp)
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape)
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    shape = shape,
    color = containerColor,
    border = BorderStroke(1.dp, borderColor),
    shadowElevation = 0.dp
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(padding),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      content = content
    )
  }
}

@Composable
fun MetricKeyValueRow(
  label: String,
  value: String,
  valueColor: Color = TextPrimary,
  modifier: Modifier = Modifier
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = TextMuted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f).padding(end = 8.dp)
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = valueColor,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
fun StatusPill(
  text: String,
  color: Color = ElectricPurple,
  modifier: Modifier = Modifier
) {
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(999.dp))
      .background(color.copy(alpha = 0.16f))
      .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
      .padding(horizontal = 9.dp, vertical = 4.dp),
    contentAlignment = Alignment.Center
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = color,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
fun GlowPill(
  text: String,
  accent: Color = ElectricPurple,
  modifier: Modifier = Modifier
) {
  StatusPill(text = text, color = accent, modifier = modifier)
}

@Composable
fun LiveStreamPill(
  isConnected: Boolean,
  syncLabel: String = "",
  modifier: Modifier = Modifier
) {
  val tint = if (isConnected) ProfitEmerald else WarningAmber
  val label = buildString {
    append(if (isConnected) "WS LIVE" else "POLL")
    if (syncLabel.isNotBlank()) {
      append(" • ")
      append(syncLabel)
    }
  }
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(999.dp))
      .background(tint.copy(alpha = 0.14f))
      .border(1.dp, tint.copy(alpha = 0.40f), RoundedCornerShape(999.dp))
      .padding(horizontal = 9.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp)
  ) {
    Box(
      modifier = Modifier
        .size(7.dp)
        .clip(CircleShape)
        .background(tint)
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = tint,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1
    )
  }
}

@Composable
fun PriceFlashText(
  price: Double,
  formatted: String,
  style: TextStyle = MaterialTheme.typography.titleMedium,
  modifier: Modifier = Modifier,
  baseColor: Color = TextPrimary
) {
  var prevPrice by remember { mutableDoubleStateOf(price) }
  var flashTarget by remember { mutableStateOf(baseColor) }

  LaunchedEffect(price) {
    if (price > 0.0 && prevPrice > 0.0 && price != prevPrice) {
      flashTarget = if (price > prevPrice) ProfitEmerald else LossCrimson
      prevPrice = price
      delay(480L)
      flashTarget = baseColor
    } else {
      prevPrice = price
      flashTarget = baseColor
    }
  }

  val animatedColor by animateColorAsState(
    targetValue = flashTarget,
    animationSpec = tween(durationMillis = 220),
    label = "price_flash_color"
  )

  Text(
    text = formatted,
    style = style,
    color = animatedColor,
    fontWeight = FontWeight.Bold,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier
  )
}

@Composable
fun SectionHeaderRow(
  title: String,
  subtitle: String? = null,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
  modifier: Modifier = Modifier
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
        fontWeight = FontWeight.Bold
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary
        )
      }
    }
    if (!actionLabel.isNullOrBlank() && onAction != null) {
      TextButton(
        onClick = onAction,
        modifier = Modifier.heightIn(min = 48.dp)
      ) {
        Text(actionLabel, color = ElectricBlue, fontWeight = FontWeight.SemiBold)
      }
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
  val useScroll = options.size > 3
  val rowModifier = modifier
    .fillMaxWidth()
    .clip(RoundedCornerShape(14.dp))
    .background(ObsidianSurface)
    .border(1.dp, CardBorderNavy, RoundedCornerShape(14.dp))
    .padding(4.dp)

  Row(
    modifier = if (useScroll) rowModifier.horizontalScroll(rememberScrollState()) else rowModifier,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    options.forEach { (key, label) ->
      val selected = key == selectedKey
      val itemMod = (if (useScroll) Modifier else Modifier.weight(1f))
        .heightIn(min = 48.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(if (selected) accents.primary.copy(alpha = 0.22f) else Color.Transparent)
        .border(
          width = 1.dp,
          color = if (selected) accents.primary.copy(alpha = 0.7f) else Color.Transparent,
          shape = RoundedCornerShape(10.dp)
        )
        .clickable { onSelect(key) }
        .padding(horizontal = 12.dp, vertical = 10.dp)

      Box(
        modifier = itemMod,
        contentAlignment = Alignment.Center
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          color = if (selected) TextPrimary else TextSecondary,
          fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

@Composable
fun EmptyStatePanel(
  title: String,
  subtitle: String,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
  icon: ImageVector = Icons.Default.Info,
  modifier: Modifier = Modifier
) {
  TerminalCard(
    modifier = modifier,
    containerColor = DarkNavySurface,
    borderColor = CardBorderNavy,
    padding = 18.dp
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(CircleShape)
          .background(ElectricBlue.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = icon,
          contentDescription = title,
          tint = ElectricBlue,
          modifier = Modifier.size(22.dp)
        )
      }
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
        fontWeight = FontWeight.Bold
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary
      )
      if (!actionLabel.isNullOrBlank() && onAction != null) {
        Spacer(modifier = Modifier.height(4.dp))
        PremiumOutlinedButton(
          text = actionLabel,
          onClick = onAction,
          accentColor = ElectricBlue,
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}

@Composable
fun PremiumButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  accentColor: Color = ElectricPurple,
  leadingIcon: ImageVector? = null,
  isLoading: Boolean = false
) {
  Button(
    onClick = onClick,
    enabled = enabled && !isLoading,
    modifier = modifier.heightIn(min = 48.dp),
    shape = RoundedCornerShape(14.dp),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    colors = ButtonDefaults.buttonColors(
      containerColor = accentColor,
      contentColor = DeepBlack,
      disabledContainerColor = ElevatedNavySurface,
      disabledContentColor = TextMuted
    )
  ) {
    if (isLoading) {
      CircularProgressIndicator(
        modifier = Modifier.size(18.dp),
        strokeWidth = 2.dp,
        color = if (enabled) DeepBlack else TextMuted
      )
      Spacer(modifier = Modifier.width(8.dp))
    } else if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        modifier = Modifier.size(18.dp)
      )
      Spacer(modifier = Modifier.width(8.dp))
    }
    Text(
      text = text,
      fontWeight = FontWeight.Bold,
      fontSize = 14.sp,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
fun PremiumOutlinedButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  accentColor: Color = ElectricBlue,
  leadingIcon: ImageVector? = null,
  isLoading: Boolean = false
) {
  OutlinedButton(
    onClick = onClick,
    enabled = enabled && !isLoading,
    modifier = modifier.heightIn(min = 48.dp),
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(
      width = 1.dp,
      color = if (enabled) accentColor.copy(alpha = 0.72f) else CardBorderNavy
    ),
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    colors = ButtonDefaults.outlinedButtonColors(
      containerColor = accentColor.copy(alpha = 0.08f),
      contentColor = accentColor,
      disabledContainerColor = Color.Transparent,
      disabledContentColor = TextMuted
    )
  ) {
    if (isLoading) {
      CircularProgressIndicator(
        modifier = Modifier.size(16.dp),
        strokeWidth = 2.dp,
        color = accentColor
      )
      Spacer(modifier = Modifier.width(8.dp))
    } else if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        modifier = Modifier.size(18.dp)
      )
      Spacer(modifier = Modifier.width(6.dp))
    }
    Text(
      text = text,
      fontWeight = FontWeight.SemiBold,
      fontSize = 13.sp,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
fun PremiumSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  label: String? = null,
  modifier: Modifier = Modifier
) {
  Row(
    modifier = modifier.heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    if (!label.isNullOrBlank()) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = TextSecondary
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange
    )
  }
}

@Composable
fun PremiumTextField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  placeholder: String? = null,
  leadingIcon: ImageVector? = null,
  visualTransformation: VisualTransformation = VisualTransformation.None,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  minLines: Int = 1,
  singleLine: Boolean = minLines == 1,
  accentColor: Color = ElectricBlue
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(label) },
    placeholder = if (!placeholder.isNullOrBlank()) ({ Text(placeholder, color = TextMuted) }) else null,
    leadingIcon = if (leadingIcon != null) ({ Icon(leadingIcon, contentDescription = null, tint = accentColor) }) else null,
    enabled = enabled,
    singleLine = singleLine,
    minLines = minLines,
    visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions,
    shape = RoundedCornerShape(14.dp),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = accentColor,
      unfocusedBorderColor = CardBorderNavy,
      focusedTextColor = TextPrimary,
      unfocusedTextColor = TextPrimary,
      focusedContainerColor = ObsidianSurface,
      unfocusedContainerColor = ObsidianSurface,
      focusedLabelColor = accentColor,
      unfocusedLabelColor = TextSecondary
    ),
    modifier = modifier
  )
}

@Composable
fun SkeletonShimmer(
  modifier: Modifier = Modifier,
  width: Dp = 120.dp,
  height: Dp = 16.dp
) {
  val transition = rememberInfiniteTransition(label = "skeleton_shimmer")
  val alpha by transition.animateFloat(
    initialValue = 0.28f,
    targetValue = 0.65f,
    animationSpec = infiniteRepeatable(
      animation = tween(900),
      repeatMode = RepeatMode.Reverse
    ),
    label = "shimmer_alpha"
  )
  Box(
    modifier = modifier
      .width(width)
      .height(height)
      .clip(RoundedCornerShape(8.dp))
      .background(
        Brush.linearGradient(
          colors = listOf(
            GlassSurface.copy(alpha = alpha),
            GlassSurfaceStrong.copy(alpha = alpha * 0.7f),
            GlassSurface.copy(alpha = alpha)
          )
        )
      )
  )
}

@Composable
fun SecurityGuardBanner(
  futuresNote: String,
  keyNote: String
) {
  val accents = LocalNemotradeAccents.current
  TerminalCard(
    containerColor = ObsidianSurface,
    borderColor = accents.secondary.copy(alpha = 0.35f),
    padding = 12.dp
  ) {
    Row(
      modifier = Modifier.horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      StatusPill("USD-M FUTURES", ProfitEmerald)
      StatusPill("NO WITHDRAWAL", accents.secondary)
      StatusPill("ZERO SECRETS IN APK", accents.primary)
    }
    Text(
      text = futuresNote,
      style = MaterialTheme.typography.bodyMedium,
      color = TextSecondary
    )
    Text(
      text = keyNote,
      style = MaterialTheme.typography.bodyMedium,
      color = TextMuted
    )
  }
}
