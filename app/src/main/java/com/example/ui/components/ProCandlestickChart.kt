package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCompactChartPrice
import com.example.domain.formatLiveClock
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.VwapAmber
import com.example.ui.theme.OnAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class ChartSubPane(val label: String) {
  VOL("VOL"),
  RSI("RSI"),
  MACD("MACD")
}

@Composable
fun ProCandlestickChart(
  symbol: String,
  selectedInterval: String,
  candles: List<CandleBar>,
  snapshot: IndicatorSnapshot?,
  onSelectInterval: (String) -> Unit,
  onCreateAlertAtPrice: ((Double) -> Unit)? = null,
  chartHeight: Dp = 250.dp,
  allowFullscreen: Boolean = true
) {
  var isLineMode by remember { mutableStateOf(false) }
  var showEma by remember { mutableStateOf(true) }
  var showSma by remember { mutableStateOf(false) }
  var showBoll by remember { mutableStateOf(false) }
  var showVwap by remember { mutableStateOf(false) }
  var showFib by remember { mutableStateOf(false) }
  var showSr by remember { mutableStateOf(true) }
  var subPane by remember { mutableStateOf(ChartSubPane.VOL) }
  var fullscreenOpen by remember { mutableStateOf(false) }

  ProChartBody(
    symbol = symbol,
    selectedInterval = selectedInterval,
    candles = candles,
    snapshot = snapshot,
    onSelectInterval = onSelectInterval,
    onCreateAlertAtPrice = onCreateAlertAtPrice,
    chartHeight = chartHeight,
    isLineMode = isLineMode,
    onToggleLineMode = { isLineMode = !isLineMode },
    showEma = showEma,
    onToggleEma = { showEma = !showEma },
    showSma = showSma,
    onToggleSma = { showSma = !showSma },
    showBoll = showBoll,
    onToggleBoll = { showBoll = !showBoll },
    showVwap = showVwap,
    onToggleVwap = { showVwap = !showVwap },
    showFib = showFib,
    onToggleFib = { showFib = !showFib },
    showSr = showSr,
    onToggleSr = { showSr = !showSr },
    subPane = subPane,
    onSelectSubPane = { subPane = it },
    onOpenFullscreen = if (allowFullscreen) ({ fullscreenOpen = true }) else null
  )

  if (fullscreenOpen) {
    Dialog(
      onDismissRequest = { fullscreenOpen = false },
      properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .background(DeepBlack)
          .safeDrawingPadding()
          .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text("$symbol • TradingView Pro Chart", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Text(
              snapshot?.let { "RSI ${"%.1f".format(it.rsi14)} • ATR ${"%.2f".format(it.atrPct)}% • ${it.trendBias}" } ?: "Live Binance USD-M Futures",
              style = MaterialTheme.typography.labelSmall,
              color = ElectricBlue
            )
          }
          IconButton(onClick = { fullscreenOpen = false }) {
            Icon(Icons.Default.Close, contentDescription = "Close Fullscreen Chart", tint = TextPrimary)
          }
        }
        ProChartBody(
          symbol = symbol,
          selectedInterval = selectedInterval,
          candles = candles,
          snapshot = snapshot,
          onSelectInterval = onSelectInterval,
          onCreateAlertAtPrice = onCreateAlertAtPrice,
          chartHeight = 420.dp,
          isLineMode = isLineMode,
          onToggleLineMode = { isLineMode = !isLineMode },
          showEma = showEma,
          onToggleEma = { showEma = !showEma },
          showSma = showSma,
          onToggleSma = { showSma = !showSma },
          showBoll = showBoll,
          onToggleBoll = { showBoll = !showBoll },
          showVwap = showVwap,
          onToggleVwap = { showVwap = !showVwap },
          showFib = showFib,
          onToggleFib = { showFib = !showFib },
          showSr = showSr,
          onToggleSr = { showSr = !showSr },
          subPane = subPane,
          onSelectSubPane = { subPane = it },
          onOpenFullscreen = null
        )
      }
    }
  }
}

@Composable
private fun ProChartBody(
  symbol: String,
  selectedInterval: String,
  candles: List<CandleBar>,
  snapshot: IndicatorSnapshot?,
  onSelectInterval: (String) -> Unit,
  onCreateAlertAtPrice: ((Double) -> Unit)?,
  chartHeight: Dp,
  isLineMode: Boolean,
  onToggleLineMode: () -> Unit,
  showEma: Boolean,
  onToggleEma: () -> Unit,
  showSma: Boolean,
  onToggleSma: () -> Unit,
  showBoll: Boolean,
  onToggleBoll: () -> Unit,
  showVwap: Boolean,
  onToggleVwap: () -> Unit,
  showFib: Boolean,
  onToggleFib: () -> Unit,
  showSr: Boolean,
  onToggleSr: () -> Unit,
  subPane: ChartSubPane,
  onSelectSubPane: (ChartSubPane) -> Unit,
  onOpenFullscreen: (() -> Unit)?
) {
  var visibleBars by remember { mutableIntStateOf(64) }
  var panOffset by remember { mutableIntStateOf(0) }
  var inspectedGlobalIdx by remember(symbol, selectedInterval) { mutableIntStateOf(-1) }

  val total = candles.size
  val clampedVisible = visibleBars.coerceIn(20, max(20, total))
  val maxOffset = max(0, total - clampedVisible)
  val safeOffset = panOffset.coerceIn(0, maxOffset)
  val startIdx = max(0, total - clampedVisible - safeOffset)
  val endIdx = min(total, startIdx + clampedVisible)
  val slice = if (total > 0) candles.subList(startIdx, endIdx) else emptyList()

  val allCloses = remember(candles) { candles.map { it.close } }
  val ema9All = remember(allCloses) { TechnicalIndicators.computeEma(allCloses, 9) }
  val ema21All = remember(allCloses) { TechnicalIndicators.computeEma(allCloses, 21) }
  val ema50All = remember(allCloses) { TechnicalIndicators.computeEma(allCloses, 50) }
  val sma20All = remember(allCloses) { TechnicalIndicators.computeSma(allCloses, 20) }
  val bollAll = remember(allCloses) { TechnicalIndicators.computeBollingerSeries(allCloses, 20, 2.0) }
  val vwapAll = remember(candles) { TechnicalIndicators.computeVwap(candles) }
  val rsiAll = remember(allCloses) { TechnicalIndicators.computeRsiSeries(allCloses, 14) }
  val macdAll = remember(allCloses) { TechnicalIndicators.computeMacdSeries(allCloses) }

  val activeIdx = if (inspectedGlobalIdx in startIdx until endIdx) inspectedGlobalIdx else (endIdx - 1)
  val activeBar = candles.getOrNull(activeIdx)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(18.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(18.dp))
      .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    // Top Timeframe + Style + Fullscreen bar
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(
        modifier = Modifier
          .weight(1f)
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
      ) {
        listOf("1m", "5m", "15m", "1h", "4h", "1d").forEach { tf ->
          val active = tf == selectedInterval
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (active) ElectricPurple else DarkNavySurface,
            border = BorderStroke(1.dp, if (active) ElectricPurple else CardBorderNavy),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .clickable { onSelectInterval(tf) }
              .testTag("chart_tf_$tf")
          ) {
            Box(contentAlignment = Alignment.Center) {
              Text(
                text = tf,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (active) OnAccent else TextSecondary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
              )
            }
          }
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onToggleLineMode, modifier = Modifier.size(48.dp)) {
          Icon(
            imageVector = if (isLineMode) Icons.Default.CandlestickChart else Icons.AutoMirrored.Filled.ShowChart,
            contentDescription = "Toggle Line/Candles",
            tint = ElectricBlue,
            modifier = Modifier.size(20.dp)
          )
        }
        if (onOpenFullscreen != null) {
          IconButton(onClick = onOpenFullscreen, modifier = Modifier.size(48.dp)) {
            Icon(
              imageVector = Icons.Default.Fullscreen,
              contentDescription = "Fullscreen Chart",
              tint = TextSecondary,
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }
    }

    // OHLCV Crosshair HUD
    if (activeBar != null) {
      val barBull = activeBar.close >= activeBar.open
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "O ${formatCompactChartPrice(activeBar.open)}  H ${formatCompactChartPrice(activeBar.high)}  L ${formatCompactChartPrice(activeBar.low)}  C ${formatCompactChartPrice(activeBar.close)}",
            style = MaterialTheme.typography.labelSmall,
            color = if (barBull) ProfitEmerald else LossCrimson,
            maxLines = 1
          )
          Text(
            text = "${formatLiveClock(activeBar.openTime)} • Vol ${"%.1f".format(activeBar.volume)}" +
              (snapshot?.let { " • RSI ${"%.1f".format(it.rsi14)}" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            maxLines = 1
          )
        }
        if (onCreateAlertAtPrice != null) {
          Surface(
            shape = RoundedCornerShape(8.dp),
            color = ElectricBlue.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, ElectricBlue.copy(alpha = 0.45f)),
            modifier = Modifier.clickable { onCreateAlertAtPrice(activeBar.close) }
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
              Icon(Icons.Default.AddAlert, contentDescription = "Alert at Price", tint = ElectricBlue, modifier = Modifier.size(13.dp))
              Text("Alert", style = MaterialTheme.typography.labelSmall, color = ElectricBlue)
            }
          }
        }
      }
    }

    // Main Price + Sub-Pane Interactive Canvas
    if (slice.isEmpty()) {
      Box(modifier = Modifier.fillMaxWidth().height(chartHeight), contentAlignment = Alignment.Center) {
        Text("Streaming live Binance USD-M Futures candles...", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
      }
    } else {
      val sliceMax = slice.maxOf { it.high }
      val sliceMin = slice.minOf { it.low }
      val padRange = max((sliceMax - sliceMin) * 0.08, sliceMax * 0.001)
      val priceMax = sliceMax + padRange
      val priceMin = max(0.0, sliceMin - padRange)
      val priceRange = max(priceMax - priceMin, 1e-9)

      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(chartHeight)
      ) {
        Canvas(
          modifier = Modifier
            .fillMaxSize()
            .pointerInput(total, safeOffset, clampedVisible) {
              detectTransformGestures { _, pan, zoom, _ ->
                if (abs(zoom - 1f) > 0.02f) {
                  visibleBars = (visibleBars / zoom).roundToInt().coerceIn(20, max(20, total))
                }
                if (abs(pan.x) > 1f) {
                  val barsPerPx = clampedVisible.toFloat() / max(size.width.toFloat(), 1f)
                  val deltaBars = (pan.x * barsPerPx).roundToInt()
                  if (deltaBars != 0) {
                    panOffset = (panOffset + deltaBars).coerceIn(0, max(0, total - visibleBars))
                  }
                }
              }
            }
            .pointerInput(startIdx, endIdx) {
              detectTapGestures(
                onTap = { tap ->
                  val count = (endIdx - startIdx).coerceAtLeast(1)
                  val chartW = size.width * 0.84f
                  val ratio = (tap.x / max(chartW, 1f)).coerceIn(0f, 0.999f)
                  val idx = startIdx + (ratio * count).toInt()
                  inspectedGlobalIdx = if (inspectedGlobalIdx == idx) -1 else idx
                }
              )
            }
        ) {
          val chartWidth = size.width * 0.85f
          val mainBottom = size.height * 0.72f
          val subTop = size.height * 0.77f
          val subHeight = size.height - subTop

          fun priceToY(p: Double): Float {
            val norm = ((p - priceMin) / priceRange).toFloat().coerceIn(0f, 1f)
            return mainBottom - (norm * (mainBottom - 10f))
          }

          // Subtle horizontal grid
          val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
          for (step in 0..3) {
            val y = 10f + ((mainBottom - 10f) * step / 3f)
            drawLine(CardBorderNavy.copy(alpha = 0.55f), Offset(0f, y), Offset(chartWidth, y), strokeWidth = 1f)
          }

          // Support / Resistance dashed zones
          if (showSr && snapshot != null && snapshot.recentSupport > 0.0) {
            val supY = priceToY(snapshot.recentSupport)
            val resY = priceToY(snapshot.recentResistance)
            drawLine(ProfitEmerald.copy(alpha = 0.55f), Offset(0f, supY), Offset(chartWidth, supY), strokeWidth = 1.5f, pathEffect = dash)
            drawLine(LossCrimson.copy(alpha = 0.55f), Offset(0f, resY), Offset(chartWidth, resY), strokeWidth = 1.5f, pathEffect = dash)
          }

          // Auto Fibonacci Retracement lines across visible slice swing high/low
          if (showFib && sliceMax > sliceMin) {
            listOf(0.236, 0.382, 0.5, 0.618, 0.786).forEach { fib ->
              val fibPrice = sliceMax - (sliceMax - sliceMin) * fib
              val fy = priceToY(fibPrice)
              drawLine(WarningAmber.copy(alpha = 0.42f), Offset(0f, fy), Offset(chartWidth, fy), strokeWidth = 1.2f, pathEffect = dash)
            }
          }

          val stepX = chartWidth / slice.size.coerceAtLeast(1)
          val bodyW = (stepX * 0.62f).coerceIn(2f, 16f)

          if (isLineMode) {
            val path = Path()
            val fillPath = Path()
            slice.forEachIndexed { idx, bar ->
              val x = idx * stepX + stepX / 2f
              val y = priceToY(bar.close)
              if (idx == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, mainBottom)
                fillPath.lineTo(x, y)
              } else {
                path.lineTo(x, y)
                fillPath.lineTo(x, y)
              }
              if (idx == slice.lastIndex) {
                fillPath.lineTo(x, mainBottom)
                fillPath.close()
              }
            }
            drawPath(
              path = fillPath,
              brush = Brush.verticalGradient(listOf(ElectricBlue.copy(alpha = 0.32f), Color.Transparent), 0f, mainBottom)
            )
            drawPath(path = path, color = ElectricBlue, style = Stroke(width = 3f))
          } else {
            slice.forEachIndexed { idx, bar ->
              val cx = idx * stepX + stepX / 2f
              val bull = bar.close >= bar.open
              val cColor = if (bull) ProfitEmerald else LossCrimson
              drawLine(cColor, Offset(cx, priceToY(bar.high)), Offset(cx, priceToY(bar.low)), strokeWidth = 2f)
              val top = min(priceToY(bar.open), priceToY(bar.close))
              val bot = max(priceToY(bar.open), priceToY(bar.close))
              drawRect(cColor, Offset(cx - bodyW / 2f, top), Size(bodyW, max(2.5f, bot - top)))
            }
          }

          fun drawLineSeries(series: List<Double>, color: Color, stroke: Float = 2.2f) {
            if (series.size < endIdx) return
            val path = Path()
            for (i in startIdx until endIdx) {
              val x = (i - startIdx) * stepX + stepX / 2f
              val y = priceToY(series[i])
              if (i == startIdx) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = stroke))
          }

          if (showEma) {
            drawLineSeries(ema9All, WarningAmber, 2.2f)
            drawLineSeries(ema21All, ElectricBlue, 2.2f)
            drawLineSeries(ema50All, ElectricPurple, 2.2f)
          }
          if (showSma) {
            drawLineSeries(sma20All, CyanGlow, 2.0f)
          }
          if (showVwap) {
            drawLineSeries(vwapAll, VwapAmber, 2.2f)
          }
          if (showBoll && bollAll.size >= endIdx) {
            drawLineSeries(bollAll.map { it.upper }, ElectricBlue.copy(alpha = 0.55f), 1.6f)
            drawLineSeries(bollAll.map { it.lower }, ElectricBlue.copy(alpha = 0.55f), 1.6f)
          }

          // Crosshair vertical line
          if (inspectedGlobalIdx in startIdx until endIdx) {
            val ix = (inspectedGlobalIdx - startIdx) * stepX + stepX / 2f
            drawLine(TextSecondary.copy(alpha = 0.65f), Offset(ix, 0f), Offset(ix, size.height), strokeWidth = 1.4f, pathEffect = dash)
          }

          // Sub-pane divider & chart
          drawLine(CardBorderNavy, Offset(0f, subTop - 6f), Offset(chartWidth, subTop - 6f), strokeWidth = 1f)
          when (subPane) {
            ChartSubPane.VOL -> {
              val maxVol = slice.maxOfOrNull { it.volume }?.takeIf { it > 0.0 } ?: 1.0
              slice.forEachIndexed { idx, bar ->
                val cx = idx * stepX + stepX / 2f
                val h = ((bar.volume / maxVol).toFloat() * subHeight).coerceAtLeast(2f)
                val vCol = if (bar.close >= bar.open) ProfitEmerald.copy(alpha = 0.6f) else LossCrimson.copy(alpha = 0.6f)
                drawRect(vCol, Offset(cx - bodyW / 2f, size.height - h), Size(bodyW, h))
              }
            }
            ChartSubPane.RSI -> {
              val r70 = subTop + subHeight * 0.3f
              val r30 = subTop + subHeight * 0.7f
              drawLine(LossCrimson.copy(alpha = 0.35f), Offset(0f, r70), Offset(chartWidth, r70), strokeWidth = 1f, pathEffect = dash)
              drawLine(ProfitEmerald.copy(alpha = 0.35f), Offset(0f, r30), Offset(chartWidth, r30), strokeWidth = 1f, pathEffect = dash)
              if (rsiAll.size >= endIdx) {
                val path = Path()
                for (i in startIdx until endIdx) {
                  val x = (i - startIdx) * stepX + stepX / 2f
                  val y = subTop + subHeight * (1f - (rsiAll[i].toFloat() / 100f).coerceIn(0f, 1f))
                  if (i == startIdx) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, ElectricPurple, style = Stroke(width = 2.4f))
              }
            }
            ChartSubPane.MACD -> {
              if (macdAll.size >= endIdx) {
                val sliceMacd = macdAll.subList(startIdx, endIdx)
                val maxAbs = sliceMacd.maxOf { max(abs(it.line), abs(it.histogram)) }.takeIf { it > 1e-12 } ?: 1.0
                val midY = subTop + subHeight / 2f
                sliceMacd.forEachIndexed { idx, pt ->
                  val cx = idx * stepX + stepX / 2f
                  val h = ((pt.histogram / maxAbs).toFloat() * (subHeight * 0.45f))
                  val col = if (pt.histogram >= 0) ProfitEmerald.copy(alpha = 0.7f) else LossCrimson.copy(alpha = 0.7f)
                  drawRect(col, Offset(cx - bodyW / 2f, if (h >= 0) midY - h else midY), Size(bodyW, max(1.5f, abs(h))))
                }
                val lPath = Path()
                val sPath = Path()
                sliceMacd.forEachIndexed { idx, pt ->
                  val cx = idx * stepX + stepX / 2f
                  val ly = midY - (pt.line / maxAbs).toFloat() * (subHeight * 0.45f)
                  val sy = midY - (pt.signal / maxAbs).toFloat() * (subHeight * 0.45f)
                  if (idx == 0) { lPath.moveTo(cx, ly); sPath.moveTo(cx, sy) } else { lPath.lineTo(cx, ly); sPath.lineTo(cx, sy) }
                }
                drawPath(lPath, ElectricBlue, style = Stroke(width = 2f))
                drawPath(sPath, WarningAmber, style = Stroke(width = 2f))
              }
            }
          }
        }

        // Right Price Scale Column
        Column(
          modifier = Modifier
            .align(Alignment.TopEnd)
            .height(chartHeight * 0.72f)
            .padding(end = 2.dp),
          verticalArrangement = Arrangement.SpaceBetween,
          horizontalAlignment = Alignment.End
        ) {
          Text(formatCompactChartPrice(priceMax), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Text(formatCompactChartPrice((priceMax + priceMin) / 2.0), style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text(formatCompactChartPrice(priceMin), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
      }
    }

    // Indicator Overlay & Sub-Pane Bar
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      ChartSubPane.entries.forEach { pane ->
        FilterChip(
          selected = subPane == pane,
          onClick = { onSelectSubPane(pane) },
          label = { Text(pane.label, style = MaterialTheme.typography.labelSmall) }
        )
      }
      FilterChip(selected = showEma, onClick = onToggleEma, label = { Text("EMA", style = MaterialTheme.typography.labelSmall) })
      FilterChip(selected = showSma, onClick = onToggleSma, label = { Text("SMA20", style = MaterialTheme.typography.labelSmall) })
      FilterChip(selected = showBoll, onClick = onToggleBoll, label = { Text("BOLL", style = MaterialTheme.typography.labelSmall) })
      FilterChip(selected = showVwap, onClick = onToggleVwap, label = { Text("VWAP", style = MaterialTheme.typography.labelSmall) })
      FilterChip(selected = showFib, onClick = onToggleFib, label = { Text("FIB", style = MaterialTheme.typography.labelSmall) })
      FilterChip(selected = showSr, onClick = onToggleSr, label = { Text("S/R", style = MaterialTheme.typography.labelSmall) })
    }
  }
}
