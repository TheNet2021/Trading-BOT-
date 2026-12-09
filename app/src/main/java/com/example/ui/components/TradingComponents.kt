package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.AppStrings
import com.example.domain.CandleBar
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCompactChartPrice
import com.example.domain.formatCryptoPrice
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.DeepViolet
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun GlassSurfaceCard(
  modifier: Modifier = Modifier,
  borderColor: Color = CardBorderNavy,
  content: @Composable ColumnScope.() -> Unit
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(20.dp))
      .background(
        Brush.verticalGradient(
          listOf(ElevatedNavySurface.copy(alpha = 0.88f), DarkNavySurface.copy(alpha = 0.96f))
        )
      )
      .border(1.dp, borderColor, RoundedCornerShape(20.dp))
      .padding(16.dp),
    content = content
  )
}

@Composable
fun MetricTile(
  label: String,
  value: String,
  valueColor: Color = TextPrimary,
  subtitle: String? = null,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(16.dp))
      .background(DarkNavySurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(16.dp))
      .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp)
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    Text(
      text = value,
      style = MaterialTheme.typography.titleLarge,
      color = valueColor,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    if (subtitle != null) {
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
fun StatusPill(
  text: String,
  color: Color,
  modifier: Modifier = Modifier,
  pulse: Boolean = false
) {
  val dotAlpha = if (pulse) {
    val transition = rememberInfiniteTransition(label = "statusPulse")
    val anim by transition.animateFloat(
      initialValue = 0.35f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 850),
        repeatMode = RepeatMode.Reverse
      ),
      label = "pulseAlpha"
    )
    anim
  } else {
    1f
  }

  Surface(
    modifier = modifier,
    color = color.copy(alpha = 0.16f),
    shape = RoundedCornerShape(999.dp)
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      Box(
        modifier = Modifier
          .size(7.dp)
          .alpha(dotAlpha)
          .clip(CircleShape)
          .background(color)
      )
      Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
fun AllocationProgressBar(
  usedUsdt: Double,
  allocatedUsdt: Double,
  modifier: Modifier = Modifier
) {
  val ratio = if (allocatedUsdt > 0.0) (usedUsdt / allocatedUsdt).toFloat().coerceIn(0f, 1f) else 0f
  val pct = (ratio * 100f).roundToInt()
  val barColor = when {
    ratio >= 0.85f -> WarningAmber
    ratio >= 0.5f -> ElectricBlue
    else -> ElectricPurple
  }
  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Text("Capital Utilization", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      Text("$pct% ($${"%.0f".format(usedUsdt)} / $${"%.0f".format(allocatedUsdt)})", style = MaterialTheme.typography.labelSmall, color = barColor)
    }
    Spacer(Modifier.height(6.dp))
    LinearProgressIndicator(
      progress = { ratio },
      modifier = Modifier
        .fillMaxWidth()
        .height(7.dp)
        .clip(RoundedCornerShape(999.dp)),
      color = barColor,
      trackColor = DeepBlack
    )
  }
}

@Composable
fun EngineCommandCard(
  engineStatus: String,
  activeMode: String,
  lastActionSummary: String,
  isBusy: Boolean,
  strings: AppStrings,
  onStartClick: () -> Unit,
  onStopClick: () -> Unit,
  onEmergencyStopClick: () -> Unit,
  cycleCount: Long = 0L
) {
  val isRunning = engineStatus == "RUNNING"
  val isHalted = engineStatus == "EMERGENCY_HALT"
  val statusColor by animateColorAsState(
    targetValue = when {
      isRunning -> ProfitEmerald
      isHalted -> LossCrimson
      else -> WarningAmber
    },
    label = "engineStatusColor"
  )
  val statusText = when {
    isRunning -> strings.engineRunning
    isHalted -> strings.engineHalted
    else -> strings.engineStopped
  }

  GlassSurfaceCard(borderColor = statusColor.copy(alpha = 0.55f)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      StatusPill(text = statusText, color = statusColor, pulse = isRunning)
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (cycleCount > 0L) {
          StatusPill(text = "#$cycleCount", color = TextSecondary)
        }
        StatusPill(
          text = activeMode,
          color = when (activeMode) {
            "LIVE" -> LossCrimson
            "TESTNET" -> ElectricBlue
            else -> ElectricPurple
          }
        )
      }
    }

    if (isBusy) {
      Spacer(Modifier.height(10.dp))
      LinearProgressIndicator(
        modifier = Modifier
          .fillMaxWidth()
          .height(3.dp)
          .clip(RoundedCornerShape(999.dp)),
        color = ElectricBlue,
        trackColor = DeepBlack
      )
    }

    Spacer(Modifier.height(10.dp))

    Text(
      text = lastActionSummary,
      style = MaterialTheme.typography.bodyMedium,
      color = TextSecondary,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis
    )

    Spacer(Modifier.height(14.dp))

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Button(
        onClick = onStartClick,
        enabled = !isBusy && !isRunning,
        modifier = Modifier
          .weight(1f)
          .height(50.dp)
          .testTag("start_ai_button"),
        colors = ButtonDefaults.buttonColors(
          containerColor = ProfitEmerald,
          contentColor = DeepBlack,
          disabledContainerColor = ProfitEmerald.copy(alpha = 0.25f)
        ),
        shape = RoundedCornerShape(14.dp)
      ) {
        Icon(Icons.Default.PlayArrow, contentDescription = strings.startAi)
        Spacer(Modifier.width(4.dp))
        Text(strings.startAi, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }

      Button(
        onClick = onStopClick,
        enabled = !isBusy && isRunning,
        modifier = Modifier
          .weight(1f)
          .height(50.dp)
          .testTag("stop_ai_button"),
        colors = ButtonDefaults.buttonColors(
          containerColor = DeepViolet,
          contentColor = TextPrimary,
          disabledContainerColor = ElevatedNavySurface
        ),
        shape = RoundedCornerShape(14.dp)
      ) {
        Icon(Icons.Default.Stop, contentDescription = strings.stopAi)
        Spacer(Modifier.width(4.dp))
        Text(strings.stopAi, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }

    Spacer(Modifier.height(10.dp))

    OutlinedButton(
      onClick = onEmergencyStopClick,
      enabled = !isBusy,
      modifier = Modifier
        .fillMaxWidth()
        .height(48.dp)
        .testTag("emergency_stop_button"),
      colors = ButtonDefaults.outlinedButtonColors(contentColor = LossCrimson),
      border = androidx.compose.foundation.BorderStroke(1.5.dp, LossCrimson),
      shape = RoundedCornerShape(14.dp)
    ) {
      Icon(Icons.Default.Warning, contentDescription = strings.emergencyStop, tint = LossCrimson)
      Spacer(Modifier.width(8.dp))
      Text(strings.emergencyStop, fontWeight = FontWeight.Bold, color = LossCrimson)
    }
  }
}

@Composable
fun ModeSelectorRow(
  selectedMode: String,
  liveModeUnlocked: Boolean,
  strings: AppStrings,
  onModeSelected: (String) -> Unit
) {
  val modes = listOf(
    "PAPER" to strings.modePaper,
    "TESTNET" to strings.modeTestnet,
    "LIVE" to strings.modeLive
  )
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    modes.forEach { (key, label) ->
      val active = selectedMode == key
      val locked = key == "LIVE" && !liveModeUnlocked
      val accent = when (key) {
        "LIVE" -> LossCrimson
        "TESTNET" -> ElectricBlue
        else -> ElectricPurple
      }
      Row(
        modifier = Modifier
          .weight(1f)
          .height(48.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(if (active) accent.copy(alpha = 0.22f) else DarkNavySurface)
          .border(1.dp, if (active) accent else CardBorderNavy, RoundedCornerShape(12.dp))
          .clickable { onModeSelected(key) }
          .padding(horizontal = 8.dp)
          .testTag("mode_${key.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
      ) {
        if (locked) {
          Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = "Locked",
            tint = if (active) accent else TextMuted,
            modifier = Modifier.size(14.dp)
          )
          Spacer(Modifier.width(4.dp))
        }
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          color = if (active) accent else TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

// Shared formatters imported from com.example.domain.PriceFormatter

@Composable
fun CandlestickChart(
  candles: List<CandleBar>,
  modifier: Modifier = Modifier
) {
  if (candles.isEmpty()) {
    Box(
      modifier = modifier
        .fillMaxWidth()
        .height(240.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(DeepBlack)
        .border(1.dp, CardBorderNavy, RoundedCornerShape(16.dp)),
      contentAlignment = Alignment.Center
    ) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = ElectricBlue)
        Text("Loading live Binance Spot OHLCV telemetry...", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
      }
    }
    return
  }

  val visible = candles.takeLast(48)
  val closes = visible.map { it.close }
  val ema9 = TechnicalIndicators.computeEma(closes, 9)
  val ema21 = TechnicalIndicators.computeEma(closes, 21)
  var selectedIdx by remember(visible) { mutableStateOf<Int?>(null) }

  val minLow = visible.minOf { it.low }
  val maxHigh = visible.maxOf { it.high }
  val midPrice = (maxHigh + minLow) / 2.0
  val inspected = selectedIdx?.let { idx -> visible.getOrNull(idx) } ?: visible.last()

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(18.dp))
      .background(DeepBlack)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(18.dp))
      .padding(12.dp)
  ) {
    // Interactive OHLC readout bar
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = "O ${formatCryptoPrice(inspected.open)}  H ${formatCryptoPrice(inspected.high)}  L ${formatCryptoPrice(inspected.low)}  C ${formatCryptoPrice(inspected.close)}",
        style = MaterialTheme.typography.labelSmall,
        color = if (inspected.close >= inspected.open) ProfitEmerald else LossCrimson,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      if (selectedIdx != null) {
        Text(
          text = "Reset",
          style = MaterialTheme.typography.labelSmall,
          color = ElectricBlue,
          modifier = Modifier.clickable { selectedIdx = null }
        )
      }
    }
    Spacer(Modifier.height(6.dp))

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(225.dp)
    ) {
      Canvas(
        modifier = Modifier
          .fillMaxSize()
          .padding(end = 56.dp)
          .pointerInput(visible) {
            detectTapGestures { offset ->
              val stepX = size.width / visible.size.toFloat()
              val idx = (offset.x / stepX).toInt().coerceIn(0, visible.lastIndex)
              selectedIdx = if (selectedIdx == idx) null else idx
            }
          }
          .pointerInput(visible) {
            detectDragGestures(
              onDrag = { change, _ ->
                val stepX = size.width / visible.size.toFloat()
                val idx = (change.position.x / stepX).toInt().coerceIn(0, visible.lastIndex)
                selectedIdx = idx
              }
            )
          }
      ) {
        val range = max(maxHigh - minLow, 0.0001)
        val maxVol = max(visible.maxOf { it.volume }, 1.0)
        val chartHeight = size.height * 0.80f
        val volHeight = size.height * 0.16f
        val stepX = size.width / visible.size.toFloat()
        val bodyWidth = max(2f, stepX * 0.62f)

        for (g in 0..3) {
          val y = (chartHeight / 3f) * g
          drawLine(
            color = CardBorderNavy.copy(alpha = 0.45f),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1f
          )
        }

        fun yForPrice(price: Double): Float {
          return (chartHeight - ((price - minLow) / range).toFloat() * chartHeight)
        }

        // Last-price horizontal reference dashed line
        val lastY = yForPrice(visible.last().close)
        drawLine(
          color = CyanGlow.copy(alpha = 0.55f),
          start = Offset(0f, lastY),
          end = Offset(size.width, lastY),
          strokeWidth = 1.5f,
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
        )

        visible.forEachIndexed { idx, bar ->
          val centerX = idx * stepX + stepX / 2f
          val isUp = bar.close >= bar.open
          val color = if (isUp) ProfitEmerald else LossCrimson

          val highY = yForPrice(bar.high)
          val lowY = yForPrice(bar.low)
          drawLine(
            color = color,
            start = Offset(centerX, highY),
            end = Offset(centerX, lowY),
            strokeWidth = 2f,
            cap = StrokeCap.Round
          )

          val openY = yForPrice(bar.open)
          val closeY = yForPrice(bar.close)
          val topY = min(openY, closeY)
          val rectH = max(2f, abs(closeY - openY))
          drawRect(
            color = color,
            topLeft = Offset(centerX - bodyWidth / 2f, topY),
            size = Size(bodyWidth, rectH)
          )

          val vH = (bar.volume / maxVol).toFloat() * volHeight
          drawRect(
            color = color.copy(alpha = 0.35f),
            topLeft = Offset(centerX - bodyWidth / 2f, size.height - vH),
            size = Size(bodyWidth, vH)
          )
        }

        // EMA9 & EMA21 lines
        val ema9Path = Path()
        val ema21Path = Path()
        visible.indices.forEach { idx ->
          val x = idx * stepX + stepX / 2f
          val y9 = yForPrice(ema9[idx])
          val y21 = yForPrice(ema21[idx])
          if (idx == 0) {
            ema9Path.moveTo(x, y9)
            ema21Path.moveTo(x, y21)
          } else {
            ema9Path.lineTo(x, y9)
            ema21Path.lineTo(x, y21)
          }
        }
        drawPath(ema9Path, color = ElectricBlue, style = Stroke(width = 2.4f))
        drawPath(ema21Path, color = ElectricPurple, style = Stroke(width = 2.4f))

        // Active crosshair line
        selectedIdx?.let { idx ->
          val cx = idx * stepX + stepX / 2f
          val cy = yForPrice(visible[idx].close)
          drawLine(
            color = TextPrimary.copy(alpha = 0.55f),
            start = Offset(cx, 0f),
            end = Offset(cx, chartHeight),
            strokeWidth = 1.2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
          )
          drawCircle(color = ElectricBlue, radius = 5f, center = Offset(cx, cy))
        }
      }

      // Right-hand price scale column
      Column(
        modifier = Modifier
          .align(Alignment.CenterEnd)
          .width(52.dp)
          .height(180.dp)
          .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End
      ) {
        Text(formatCompactChartPrice(maxHigh), style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
        Text(formatCompactChartPrice(midPrice), style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
        Text(formatCompactChartPrice(visible.last().close), style = MaterialTheme.typography.labelSmall, color = CyanGlow, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(formatCompactChartPrice(minLow), style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
      }
    }
  }
}

@Composable
fun EquitySparkline(
  points: List<Double>,
  modifier: Modifier = Modifier
) {
  val data = if (points.size >= 2) points else listOf(0.0, 0.0)
  Canvas(
    modifier = modifier
      .fillMaxWidth()
      .height(92.dp)
      .clip(RoundedCornerShape(14.dp))
      .background(DeepBlack)
      .padding(10.dp)
  ) {
    val minV = data.minOrNull() ?: 0.0
    val maxV = data.maxOrNull() ?: 1.0
    val span = max(maxV - minV, 1.0)
    val stepX = size.width / max(1, data.size - 1)
    val linePath = Path()
    val fillPath = Path()

    data.forEachIndexed { idx, value ->
      val x = idx * stepX
      val y = size.height - (((value - minV) / span).toFloat() * (size.height * 0.8f) + size.height * 0.1f)
      if (idx == 0) {
        linePath.moveTo(x, y)
        fillPath.moveTo(x, size.height)
        fillPath.lineTo(x, y)
      } else {
        linePath.lineTo(x, y)
        fillPath.lineTo(x, y)
      }
    }
    fillPath.lineTo(size.width, size.height)
    fillPath.close()

    drawPath(
      path = fillPath,
      brush = Brush.verticalGradient(
        listOf(ElectricPurple.copy(alpha = 0.38f), Color.Transparent)
      )
    )
    drawPath(
      path = linePath,
      brush = Brush.horizontalGradient(listOf(ElectricPurple, CyanGlow)),
      style = Stroke(width = 3.5f, cap = StrokeCap.Round)
    )
  }
}
