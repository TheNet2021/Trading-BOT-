package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.SymbolEligibilityDto
import com.example.domain.formatCryptoPrice
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun OrderEligibilityPanel(
  report: EligibilityReportDto?,
  isBusy: Boolean,
  onRefreshEligibility: () -> Unit,
  compact: Boolean = false,
  modifier: Modifier = Modifier
) {
  var expanded by remember(compact) { mutableStateOf(!compact) }

  val borderColor = when {
    report == null -> CardBorderNavy
    report.eligibleCount == 0 -> LossCrimson.copy(alpha = 0.55f)
    else -> ProfitEmerald.copy(alpha = 0.45f)
  }

  TerminalCard(
    modifier = modifier.testTag("eligibility_panel_card"),
    borderColor = borderColor
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Minimum Order Eligibility Checker",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary
        )
        Text(
          text = if (report != null) {
            val levTxt = if (report.noLeverageMode) "1x (No Leverage)" else "${report.configuredLeverage}x"
            "$levTxt • Risk ${"%.1f".format(report.maxRiskPerTradePct)}% • Exp ${report.maxExposurePct.toInt()}% • 0.10% Fee Guard"
          } else {
            "Checks MIN_NOTIONAL, margin+fees, risk % & liquidation safety"
          },
          style = MaterialTheme.typography.labelSmall,
          color = ElectricBlue
        )
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        if (report != null) {
          StatusPill(
            text = "${report.eligibleCount}/${report.totalChecked} ELIGIBLE",
            color = if (report.eligibleCount > 0) ProfitEmerald else LossCrimson
          )
        }
        IconButton(
          onClick = onRefreshEligibility,
          enabled = !isBusy,
          modifier = Modifier.size(48.dp).testTag("check_eligibility_button")
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Recheck Order Eligibility",
            tint = ElectricBlue
          )
        }
      }
    }

    if (report == null) {
      Text(
        text = "Sync balances or scan Futures markets to inspect minimum required capital per pair.",
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted
      )
      OutlinedButton(
        onClick = onRefreshEligibility,
        enabled = !isBusy,
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("run_eligibility_check_button")
      ) {
        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Check Minimum Order Capital")
      }
      return@TerminalCard
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ObsidianSurface)
        .padding(10.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("Available Capital", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
          text = "$${"%.2f".format(report.availableUsdt)} USDT",
          style = MaterialTheme.typography.titleMedium,
          color = if (report.availableUsdt > 0.0) ProfitEmerald else LossCrimson
        )
      }
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = if (report.cheapestEligibleSymbol != null) "Lowest Eligible Req" else "Lowest Pair Req",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
        Text(
          text = if (report.lowestMinRequiredCapitalUsdt > 0.0) {
            "$${"%.2f".format(report.lowestMinRequiredCapitalUsdt)} (${report.cheapestEligibleSymbol ?: report.cheapestOverallSymbol ?: ""})"
          } else "--",
          style = MaterialTheme.typography.titleMedium,
          color = if (report.eligibleCount > 0) ElectricBlue else WarningAmber
        )
      }
    }

    val bannerBg = if (report.eligibleCount == 0) LossCrimson.copy(alpha = 0.14f) else ProfitEmerald.copy(alpha = 0.10f)
    val bannerTint = if (report.eligibleCount == 0) LossCrimson else ProfitEmerald
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(bannerBg)
        .border(1.dp, bannerTint.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
        .padding(10.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Top
    ) {
      Icon(
        imageVector = if (report.eligibleCount > 0) Icons.Default.CheckCircle else Icons.Default.Warning,
        contentDescription = null,
        tint = bannerTint,
        modifier = Modifier.size(18.dp).padding(top = 2.dp)
      )
      Text(
        text = report.summaryReason,
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
        modifier = Modifier.weight(1f)
      )
    }

    val sortedResults = remember(report.results) {
      report.results.sortedWith(
        compareByDescending<SymbolEligibilityDto> { it.eligible }
          .thenBy { it.minRequiredCapitalUsdt }
      )
    }
    val visibleResults = if (expanded) sortedResults else sortedResults.take(4)

    visibleResults.forEach { item ->
      EligibilitySymbolCard(item)
    }

    if (sortedResults.size > 4) {
      TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().height(48.dp)
      ) {
        Text(
          text = if (expanded) "Show Fewer Markets" else "Show All ${sortedResults.size} Checked Markets (${report.rejectedCount} Rejected)",
          color = ElectricBlue
        )
      }
    }
  }
}

@Composable
private fun EligibilitySymbolCard(item: SymbolEligibilityDto) {
  val statusColor = when {
    item.eligible -> ProfitEmerald
    item.rejectionCode == "ALREADY_OPEN" -> ElectricBlue
    item.rejectionCode == "LIQUIDATION_SAFETY" -> WarningAmber
    else -> LossCrimson
  }
  val codeLabel = when (item.rejectionCode) {
    "ELIGIBLE" -> "ELIGIBLE"
    "MARGIN_AND_FEES" -> "MARGIN+FEE"
    "RISK_LIMIT" -> "RISK LIMIT"
    "EXPOSURE_LIMIT" -> "EXPOSURE"
    "LIQUIDATION_SAFETY" -> "LIQ SAFETY"
    "ZERO_BALANCE" -> "$0 BALANCE"
    "ALREADY_OPEN" -> "OPEN POS"
    else -> item.rejectionCode
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedNavySurface)
      .border(1.dp, statusColor.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
      .padding(10.dp)
      .testTag("eligibility_symbol_row_${item.symbol}"),
    verticalArrangement = Arrangement.spacedBy(5.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(item.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
        if (item.lastPrice > 0.0) {
          Text(formatCryptoPrice(item.lastPrice), style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
      }
      StatusPill(text = codeLabel, color = statusColor)
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(
        text = "Min Order: $${"%.2f".format(item.effectiveMinNotionalUsdt)}",
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary
      )
      Text(
        text = "Min Capital Req: $${"%.2f".format(item.minRequiredCapitalUsdt)} USDT",
        style = MaterialTheme.typography.labelSmall,
        color = if (item.eligible) ProfitEmerald else WarningAmber,
        fontWeight = FontWeight.SemiBold
      )
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(
        text = "Margin+Fee: $${"%.2f".format(item.minMarginPlusFeesUsdt)} (${item.effectiveLeverage}x)",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted
      )
      Text(
        text = "Exp: $${"%.2f".format(item.minCapitalForExposureUsdt)} • Risk: $${"%.2f".format(item.minCapitalForRiskUsdt)} • Liq: ${if (item.liquidationSafe) "SAFE" else "UNSAFE"}",
        style = MaterialTheme.typography.labelSmall,
        color = if (item.liquidationSafe) TextMuted else LossCrimson
      )
    }

    if (!item.eligible && item.affordableMinLeverage != null) {
      Text(
        text = "Hint: Minimum exchange order fits available margin+fees at >= ${item.affordableMinLeverage}x leverage (current leverage unchanged).",
        style = MaterialTheme.typography.labelSmall,
        color = ElectricBlue
      )
    }

    Text(
      text = item.rejectionReason,
      style = MaterialTheme.typography.labelSmall,
      color = if (item.eligible) ProfitEmerald else TextSecondary
    )
  }
}
