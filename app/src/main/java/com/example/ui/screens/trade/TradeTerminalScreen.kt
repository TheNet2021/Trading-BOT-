[Earlier content for app/src/main/java/com/example/ui/screens/trade/TradeTerminalScreen.kt (19552 chars, already written to disk). The module surface below may not show every signature you need — re-read with read_file before editing this file again, OR before importing/calling anything from it in another file. Do not recreate it from scratch and do not guess a function's parameters from memory.
Module surface:
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.fastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.OrderSide
import com.example.data.model.TradeRecord
import com.example.domain.formatCryptoPrice
import com.example.ui.components.GlassCard
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumSwitch
import com.example.ui.components.PremiumTextField
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.StatusPill
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassGradient
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassSurfaceStrong
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.LocalNemotradeAccents
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun TradeScreen(
  onPairSelected: (String) -> Unit,
  onMarketSelected: (String) -> Unit,
  onOrderPlaced: (String, String, String, Double, Double, Boolean) -> Unit,
  onAiSuggested: () -> Unit,
  onOrderExecuted: (TradeRecord) -> Unit,
  strings: com.example.data.local.AppStrings
) {
  val accents = LocalNemotradeAccents.current
  val pair by remember { mutableStateOf("BTCUSDT") }
  val market by remember { mutableStateOf("FUTURES") }
  val side by remember { mutableStateOf(OrderSide.BUY) }
  val orderType by remember { mutableStateOf("MARKET") }
  val quantity by remember { mutableStateOf("0.001") }
  val price by remember { mutableStateOf("") }
  val sl by remember { mutableStateOf("") }
  val tp by remember { mutableStateOf("") }
  val reduceOnly by remember { mutableStateOf(false) }
  val postOnly by remember { mutableStateOf(false) }
  val showConfirm by remember { mutableStateOf(false) }

  Column(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    Box(
      modifier = Modifier.fillMaxWidth().height(72.dp),
      contentAlignment = Alignment.CenterStart
    ) {
      Text(
        text = "TRADE TERMINAL",
        style = MaterialTheme.typography.displaySmall,
        color = TextPrimary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp)
      )
    }

    GlassCard(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      border = true,
      glowColor = ElectricPurple.copy(alpha = 0.3f)
    ) { inner ->
      Column(modifier = inner.padding(16.dp)) {
        SectionHeaderRow(title = "ORDER PARAMETERS", subtitle = "Configure your trade execution")

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          PremiumOutlinedButton(
            text = pair,
            onClick = { onPairSelected(pair) },
            leadingIcon = Icons.Default.Search,
            modifier = Modifier.weight(1f)
          )
          PremiumOutlinedButton(
            text = market,
            onClick = { onMarketSelected(market) },
            leadingIcon = Icons.Default.AccountBalanceWallet,
            modifier = Modifier.weight(1f)
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          PremiumOutlinedButton(
            text = side.name,
            onClick = { side = if (side == OrderSide.BUY) OrderSide.SELL else OrderSide.BUY },
            leadingIcon = if (side == OrderSide.BUY) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
            modifier = Modifier.weight(1f)
          )
          PremiumOutlinedButton(
            text = orderType,
            onClick = { /* order type picker handled by nav */ },
            leadingIcon = Icons.Default.Tune,
            modifier = Modifier.weight(1f)
          )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          PremiumTextField(
            label = "QUANTITY",
            value = quantity,
            onValueChange = { quantity = it },
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.foundation.text.KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
          PremiumTextField(
            label = "PRICE",
            value = price,
            onValueChange = { price = it },
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.foundation.text.KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          PremiumTextField(
            label = "STOP LOSS",
            value = sl,
            onValueChange = { sl = it },
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.foundation.text.KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
          PremiumTextField(
            label = "TAKE PROFIT",
            value = tp,
            onValueChange = { tp = it },
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.foundation.text.KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          PremiumSwitch(
            checked = reduceOnly,
            onCheckedChange = { reduceOnly = it },
            label = "REDUCE ONLY"
          )
          Spacer(modifier = Modifier.width(24.dp))
          PremiumSwitch(
            checked = postOnly,
            onCheckedChange = { postOnly = it },
            label = "POST ONLY"
          )
        }
      }
    }

    GlassCard(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      border = true,
      glowColor = ElectricBlue.copy(alpha = 0.3f)
    ) { inner ->
      Column(modifier = inner.padding(16.dp)) {
        SectionHeaderRow(title = "EXECUTION", subtitle = "Review and place your order")

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("ESTIMATED NOTIONAL", style = MaterialTheme.typography.bodySmall, color = TextMuted)
          Text(
            text = "≈ ${formatCryptoPrice((quantity.toDoubleOrNull() ?: 0.0) * (price.toDoubleOrNull() ?: 0.0))}",
            style = MaterialTheme.typography.bodyLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Medium
          )
        }

        Spacer(modifier = Modifier.height(16.dp))

        PremiumButton(
          text = "PLACE ${side.name} ORDER",
          onClick = {
            val qty = quantity.toDoubleOrNull() ?: 0.0
            val px = price.toDoubleOrNull() ?: 0.0
            val slVal = sl.toDoubleOrNullOrNull() ?: 0.0
            val tpVal = tp.toDoubleOrNull() ?: 0.0
            onOrderPlaced(pair, market, side.name, qty, px, reduceOnly)
            showConfirm = true
          },
          modifier = Modifier.fillMaxWidth(),
          isLoading = false,
          accentColor = if (side == OrderSide.BUY) ProfitEmerald else LossCrimson
        )

        Spacer(modifier = Modifier.height(12.dp))

        PremiumOutlinedButton(
          text = "AI SUGGEST SETUP",
          onClick = onAiSuggested,
          leadingIcon = Icons.Default.AutoAwesome,
          modifier = Modifier.fillMaxWidth(),
          accentColor = ElectricPurple
        )
      }
    }

    Spacer(modifier = Modifier.height(24.dp))
  }
}

private fun Double?.toDoubleOrNullOrNull(): Double = this ?: 0.0