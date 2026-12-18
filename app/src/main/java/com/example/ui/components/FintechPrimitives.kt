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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassGradient
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassSurfaceStrong
import com.example.ui.theme.LocalNemotradeAccents
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun GlassCard(
  modifier: Modifier = Modifier,
  border: Boolean = false,
  borderColor: Color = CardBorderNavy.copy(alpha = 0.5f),
  glowColor: Color = Color.Transparent,
  content: @Composable (Modifier) -> Unit
) {
  val accents = LocalNemotradeAccents.current
  Box(
    modifier = modifier
      .background(
        Brush.linearGradient(
          colors = if (glowColor == Color.Transparent) listOf() else listOf(
            glowColor.copy(alpha = 0.08f),
            Color.Transparent
          ),
          start = Alignment.TopCenter,
          end = Alignment.BottomCenter
        )
      )
  ) {
    Card(
      modifier = Modifier
        .background(GlassSurface)
        .border(
          if (border) BorderStroke(width = 1.dp, color = borderColor) else BorderStroke(0.dp, color = Color.Transparent),
          RoundedCornerShape(20.dp)
        ),
      elevation = CardDefaults.Elevation.zero
    ) {
      content(modifier)
    }
  }
}

@Composable
fun GradientHeroCard(
  modifier: Modifier = Modifier,
  title: String,
  subtitle: String? = null,
  accent: Color = ElectricPurple,
  content: @Composable (Modifier) -> Unit
) {
  val accents = LocalNemotradeAccents.current
  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(200.dp)
      .background(
        Brush.linearGradient(
          colors = listOf(
            accent.copy(alpha = 0.40f),
            CardBorderNavy.copy(alpha = 0.20f),
            accent.copy(alpha = 0.25f)
          ),
          start = Alignment(0f, 0f),
          end = Alignment(1f, 1f)
        )
      )
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.Top(alignment = Alignment.CenterStart),
      horizontalAlignment = Start
    ) {
      Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        color = TextPrimary,
        fontWeight = FontWeight.SemiBold
      )
      if (subtitle != null) {
        Text(
          subtitle,
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
      }
      Spacer(modifier = Modifier.height(8.dp))
      content(Modifier.padding(16.dp))
    }
  }
}

@Composable
fun AnimatedMetric(
  value: String,
  label: String,
  accent: Color = ElectricBlue,
  showTrend: Boolean = false,
  trendDirection: Int = 1
) {
  val accents = LocalNemotradeAccents.current
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Column(
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.Start
    ) {
      Text(
        value,
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
        fontWeight = FontWeight.SemiBold
      )
      Text(
        label,
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted
      )
    }
    if (showTrend) {
      Text(
        trendDirection > 0 ? "▲" : "▼",
        style = MaterialTheme.typography.labelSmall,
        color = trendDirection > 0 ? ProfitEmerald : LossCrimson,
        fontWeight = FontWeight.Bold
      )
    }
  }
}

@Composable
fun SectionHeaderRow(
  title: String,
  subtitle: String? = null,
  modifier: Modifier = Modifier
) {
  Column(modifier = modifier.fillMaxWidth()) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelLarge,
      color = TextPrimary,
      fontWeight = FontWeight.Bold
    )
    if (!subtitle.isNullOrBlank()) {
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary
      )
    }
  }
}

@Composable
fun GlowPill(
  text: String,
  accent: Color = ElectricPurple,
  modifier: Modifier = Modifier
) {
  val accents = LocalNemotradeAccents.current
  Surface(
    modifier = modifier
      .background(
        Brush.linearGradient(
          colors = listOf(
            accent.copy(alpha = 0.30f),
            CardBorderNavy.copy(alpha = 0.15f)
          )
        )
      ),
    elevation = 0.dp
  ) {
    Text(
      text,
      style = MaterialTheme.typography.labelSmall,
      color = accent,
      fontWeight = FontWeight.SemiBold
    )
  }
}

@Composable
fun PremiumButton(
  onClick: () -> Unit,
  text: String,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  accent: Color = ElectricPurple,
  backgroundColor: Color = ElectricPurple
) {
  Button(
    onClick = if (enabled) onClick else {},
    modifier = modifier
      .background(
        if (enabled) backgroundColor else CardBorderNavy.copy(alpha = 0.5f)
      )
      .padding(8.dp)
  ) {
    Text(
      text,
      color = if (enabled) Color.Black else TextMuted,
      fontWeight = FontWeight.SemiBold,
      fontSize = 14.sp
    )
  }
}

@Composable
fun PremiumOutlinedButton(
  onClick: () -> Unit,
  text: String,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  accent: Color = ElectricPurple
) {
  Button(
    onClick = if (enabled) onClick else {},
    modifier = modifier
      .background(Color.Transparent)
      .border(1.5.dp, accent, RoundedCornerShape(20.dp))
      .padding(8.dp)
  ) {
    Text(
      text,
      color = if (enabled) accent else TextMuted,
      fontWeight = FontWeight.SemiBold,
      fontSize = 14.sp
    )
  }
}

@Composable
fun PremiumSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  label: String? = null
) {
  Row(
    modifier = modifier.background(GlassSurface),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange
    )
    if (!label.isNullOrBlank()) {
      Text(
        text = label,
        color = TextPrimary,
        style = MaterialTheme.typography.labelMedium
      )
    }
  }
}

@Composable
fun PremiumTextField(
  value: String,
  onValueChange: (String) -> Unit,
  label: String,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  accent: Color = ElectricPurple,
  keyboardOptions: KeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(label, color = if (enabled) TextPrimary else TextMuted) },
    enabled = enabled,
    modifier = modifier
      .background(GlassSurface)
      .border(1.5.dp, if (enabled) accent else CardBorderNavy.copy(alpha = 0.5f), RoundedCornerShape(20.dp)),
    keyboardOptions = keyboardOptions
  )
}

@Composable
fun SkeletonShimmer(
  modifier: Modifier = Modifier,
  width: Dp = 120.dp,
  height: Dp = 16.dp
) {
  val isLoading = remember { mutableStateOf(true) }
  LaunchedEffect(Unit) {
    while (isLoading.value) {
      delay(1500)
      isLoading.value = false
      delay(1500)
      isLoading.value = true
    }
  }
  Surface(
    modifier = modifier
      .width(width)
      .height(height)
      .background(
        Brush.linearGradient(
          colors = listOf(
            GlassSurface.copy(alpha = 0.5f),
            GlassSurfaceStrong.copy(alpha = 0.3f),
            GlassSurface.copy(alpha = 0.5f)
          ),
          begin = Alignment(1f, 0f),
          end = Alignment(0f, 1f)
        )
      )
  ) {
    // shimmer is drawn via overlay gradient in the composable calling this
  }
}

@Composable
fun StatusPill(
  text: String,
  accent: Color = ElectricPurple,
  modifier: Modifier = Modifier
) {
  GlowPill(text = text, accent = accent, modifier = modifier)
}

@Composable
fun TerminalCard(
  modifier: Modifier = Modifier,
  containerColor: Color = ObsidianSurface,
  borderColor: Color = ElectricPurple.copy(alpha = 0.35f),
  padding: Dp = 12.dp,
  content: @Composable (Modifier) -> Unit
) {
  Surface(
    modifier = modifier
      .background(containerColor)
      .border(1.dp, borderColor, RoundedCornerShape(20.dp))
      .padding(padding)
  ) {
    content(modifier)
  }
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
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      StatusPill("USD-M FUTURES", ProfitEmerald)
      StatusPill("NO WITHDRAWAL", accents.secondary)
      StatusPill("ZERO SECRETS IN APK", accents.primary)
    }
    Text(
      futuresNote,
      style = MaterialTheme.typography.bodyMedium,
      color = TextSecondary
    )
    Text(
      keyNote,
      style = MaterialTheme.typography.bodyMedium,
      color = TextMuted
    )
  }
}
